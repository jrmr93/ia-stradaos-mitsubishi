package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Motor completo de control de parqueo integrado en StradaOS (lógica
 * equivalente a ia-parkia):
 * saldo/monedero, tarifa por bloques de tiempo, deuda en negativo, agotamiento
 * estimado,
 * historial de recargas (crear/editar/eliminar) e historial de sesiones
 * (reanudar/eliminar/resetear).
 */
final class ParkiaStore {
    private ParkiaStore() {
    }

    private static final String PREF = "parkia";
    private static final String K_ACTIVE = "active";
    private static final String K_START = "start_ts";
    private static final String K_BALANCE = "balance";
    private static final String K_INIT_BAL = "session_init_bal";
    private static final String K_RATE_AMT = "rate_amount";
    private static final String K_RATE_MIN = "rate_minutes";
    private static final String K_HISTORY = "history";
    private static final String K_RECHARGES = "recharges";
    private static final int MAX_RECORDS = 300;

    static final double DEFAULT_RATE_AMOUNT = 0.10;
    static final int DEFAULT_RATE_MINUTES = 30;

    static final class Record {
        final long id;
        final long startTimestamp;
        final long endTimestamp;
        final long durationSeconds;
        final double costCharged;
        final String reasonEnded;
        final double initialBalance;


        Record(long id, long startTimestamp, long endTimestamp, long durationSeconds,
                double costCharged, String reasonEnded, double initialBalance) {
            this.id = id;
            this.startTimestamp = startTimestamp;
            this.endTimestamp = endTimestamp;
            this.durationSeconds = durationSeconds;
            this.costCharged = costCharged;
            this.reasonEnded = reasonEnded != null && reasonEnded.length() > 0 ? reasonEnded : "Finalizado por usuario";
            this.initialBalance = initialBalance;
        }
    }

    static final class Recharge {
        final long id;
        final double amount;
        final long timestamp;
        final String note;

        Recharge(long id, double amount, long timestamp, String note) {
            this.id = id;
            this.amount = amount;
            this.timestamp = timestamp;
            this.note = note != null ? note : "";
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static double getDouble(SharedPreferences p, String key, double def) {
        if (!p.contains(key))
            return def;
        try {
            return Double.longBitsToDouble(p.getLong(key, Double.doubleToRawLongBits(def)));
        } catch (Throwable e) {
            return def;
        }
    }

    private static void putDouble(SharedPreferences.Editor e, String key, double val) {
        e.putLong(key, Double.doubleToRawLongBits(val));
    }

    // ───────────────────────── configuración y tarifa ─────────────────────────

    static double rateAmount(Context c) {
        double v = getDouble(prefs(c), K_RATE_AMT, DEFAULT_RATE_AMOUNT);
        return v > 0.0 ? v : DEFAULT_RATE_AMOUNT;
    }

    static int rateMinutes(Context c) {
        return Math.max(1, prefs(c).getInt(K_RATE_MIN, DEFAULT_RATE_MINUTES));
    }

    static void updateTariff(Context c, double amount, int minutes) {
        if (amount <= 0.0)
            return;
        SharedPreferences.Editor e = prefs(c).edit();
        putDouble(e, K_RATE_AMT, amount);
        e.putInt(K_RATE_MIN, Math.max(1, minutes));
        e.apply();
    }

    // ───────────────────────── cálculos de bloques, saldo y tiempo
    // ─────────────────────────

    /** Bloques consumidos: mínimo 1 bloque completo desde que inicia la sesión. */
    static long calculateBlocks(long elapsedSeconds, int rateMinutes) {
        long blockSec = Math.max(60L, rateMinutes * 60L);
        if (elapsedSeconds <= 0L)
            return 1L;
        return (elapsedSeconds + blockSec - 1L) / blockSec;
    }

    static boolean isActive(Context c) {
        SharedPreferences p = prefs(c);
        return p.getBoolean(K_ACTIVE, false) && p.getLong(K_START, 0L) > 0L;
    }

    static long startTimestamp(Context c) {
        return prefs(c).getLong(K_START, 0L);
    }

    static double sessionInitialBalance(Context c) {
        return getDouble(prefs(c), K_INIT_BAL, 0.0);
    }

    static long elapsedSeconds(Context c) {
        if (!isActive(c))
            return 0L;
        return Math.max(0L, (System.currentTimeMillis() - startTimestamp(c)) / 1000L);
    }


    static double accumulatedCost(Context c) {
        if (!isActive(c))
            return 0.0;
        long blocks = calculateBlocks(elapsedSeconds(c), rateMinutes(c));
        return blocks * rateAmount(c);
    }

    /**
     * Saldo actual en tiempo real (descuenta bloques en vivo si hay sesión activa;
     * puede ir a negativo = deuda).
     */
    static double balance(Context c) {
        if (isActive(c))
            return sessionInitialBalance(c) - accumulatedCost(c);
        return getDouble(prefs(c), K_BALANCE, 0.0);
    }

    static boolean isDebt(double balance) {
        return balance < -0.0001;
    }

    static boolean isExhausted(double balance) {
        return balance <= 0.0001;
    }

    static boolean isLowBalance(double balance, double rateAmt, int rateMin) {
        if (balance < rateAmt || rateAmt <= 0.0)
            return true;
        long fullBlocks = (long) Math.floor(balance / rateAmt + 0.0001);
        long totalSec = fullBlocks * rateMin * 60L;
        return totalSec < 30L * 60L;
    }

    static String availableTimeFormatted(double balance, double rateAmt, int rateMin) {
        if (isDebt(balance))
            return "0m (Deuda: $" + money(-balance) + " USD)";
        if (balance < rateAmt || rateAmt <= 0.0)
            return "0m (Sin saldo para 1 bloque)";
        long fullBlocks = (long) Math.floor(balance / rateAmt + 0.0001);
        long totalSec = fullBlocks * rateMin * 60L;
        long d = totalSec / 86400L;
        long h = (totalSec % 86400L) / 3600L;
        long m = (totalSec % 3600L) / 60L;
        StringBuilder sb = new StringBuilder();
        if (d > 0)
            sb.append(d).append("d ");
        if (h > 0 || d > 0)
            sb.append(h).append("h ");
        sb.append(m).append("m");
        return sb.toString().trim();
    }

    static String availableTimeShort(double balance, double rateAmt, int rateMin) {
        if (isDebt(balance))
            return "Deuda -$" + money(-balance);
        if (balance < rateAmt || rateAmt <= 0.0)
            return "Sin saldo";
        long fullBlocks = (long) Math.floor(balance / rateAmt + 0.0001);
        long totalSec = fullBlocks * rateMin * 60L;
        long d = totalSec / 86400L;
        long h = (totalSec % 86400L) / 3600L;
        long m = (totalSec % 3600L) / 60L;
        StringBuilder sb = new StringBuilder();
        if (d > 0)
            sb.append(d).append("d ");
        if (h > 0 || d > 0)
            sb.append(h).append("h ");
        sb.append(m).append("m");
        return sb.toString().trim();
    }

    /**
     * Fecha/hora estimada de agotamiento de fondos (solo durante sesión activa).
     */
    static Long estimatedExhaustionMs(Context c) {
        if (!isActive(c))
            return null;
        double initBal = sessionInitialBalance(c);
        double rate = rateAmount(c);
        if (initBal <= 0.0 || rate <= 0.0)
            return null;
        long blocks = (long) Math.floor(initBal / rate + 0.0001);
        if (blocks <= 0L)
            return null;
        return startTimestamp(c) + (blocks * rateMinutes(c) * 60L * 1000L);
    }

    static String estimatedExhaustionText(Context c) {
        if (!isActive(c))
            return null;
        Long ms = estimatedExhaustionMs(c);
        SimpleDateFormat fmt = new SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault());
        if (ms != null) {
            if (System.currentTimeMillis() >= ms)
                return "Saldo agotado (" + fmt.format(new Date(ms)) + ") · En deuda";
            return fmt.format(new Date(ms));
        }
        return isDebt(balance(c)) ? "En deuda · Saldo agotado" : null;
    }

    // ───────────────────────── sesiones de parqueo ─────────────────────────

    /**
     * Inicia sesión tradicional: requiere saldo para al menos 1 bloque y cobra el
     * primer bloque al instante.
     */
    static boolean startSession(Context c) {
        double bal = balance(c);
        double rate = rateAmount(c);
        if (bal < rate || rate <= 0.0)
            return false;
        long now = System.currentTimeMillis();
        SharedPreferences.Editor e = prefs(c).edit();
        e.putBoolean(K_ACTIVE, true);
        e.putLong(K_START, now);
        putDouble(e, K_INIT_BAL, bal);
        putDouble(e, K_BALANCE, bal - rate);
        e.apply();
        return true;
    }


    /**
     * Inicia sesión con saldo inicial y hora de entrada personalizados (como en
     * ia-parkia).
     */
    static boolean startCustomSession(Context c, double initialBalance, long startTs) {
        double rate = rateAmount(c);
        if (initialBalance < rate || rate <= 0.0)
            return false;
        long now = System.currentTimeMillis();
        long validStart = Math.max(1000L, Math.min(startTs > 0L ? startTs : now, now));
        long elapsed = Math.max(0L, (now - validStart) / 1000L);
        double cost = calculateBlocks(elapsed, rateMinutes(c)) * rate;
        SharedPreferences.Editor e = prefs(c).edit();
        e.putBoolean(K_ACTIVE, true);
        e.putLong(K_START, validStart);
        putDouble(e, K_INIT_BAL, initialBalance);
        putDouble(e, K_BALANCE, initialBalance - cost);
        e.apply();
        return true;
    }

    /**
     * Modifica hora de entrada y saldo inicial de la sesión activa recalculando
     * costos y saldo sin detenerla.
     */
    static void updateActiveSession(Context c, long newStartTs, double newInitialBalance) {
        if (!isActive(c))
            return;
        long now = System.currentTimeMillis();
        long validStart = Math.max(1000L, Math.min(newStartTs, now));
        double validInit = Math.max(0.0, newInitialBalance);
        long elapsed = Math.max(0L, (now - validStart) / 1000L);
        double cost = calculateBlocks(elapsed, rateMinutes(c)) * rateAmount(c);
        SharedPreferences.Editor e = prefs(c).edit();
        e.putLong(K_START, validStart);
        putDouble(e, K_INIT_BAL, validInit);
        putDouble(e, K_BALANCE, validInit - cost);
        e.apply();
    }


    static Record stopSession(Context c, String reason) {
        if (!isActive(c))
            return null;
        long start = startTimestamp(c);
        long end = System.currentTimeMillis();
        long elapsed = Math.max(1L, (end - start) / 1000L);
        double initBal = sessionInitialBalance(c);
        double cost = calculateBlocks(elapsed, rateMinutes(c)) * rateAmount(c);
        double remaining = initBal - cost;

        Record rec = new Record(end, start, end, elapsed, cost,
                reason != null && reason.length() > 0 ? reason : "Finalizado por usuario", initBal);
        List<Record> list = loadHistory(c);
        list.add(0, rec);
        while (list.size() > MAX_RECORDS)
            list.remove(list.size() - 1);
        saveHistory(c, list);

        SharedPreferences.Editor e = prefs(c).edit();
        e.putBoolean(K_ACTIVE, false);
        e.putLong(K_START, 0L);
        putDouble(e, K_INIT_BAL, 0.0);
        putDouble(e, K_BALANCE, remaining);
        e.apply();
        return rec;
    }

    static void resumeFromRecord(Context c, Record item) {
        if (item == null)
            return;
        if (isActive(c))
            stopSession(c, "Finalizado para reanudar sesión anterior");
        deleteRecord(c, item.id);
        double rate = rateAmount(c);
        double effInit = item.initialBalance > 0.0 ? item.initialBalance : Math.max(item.costCharged, rate);
        long now = System.currentTimeMillis();
        long start = Math.max(1000L, Math.min(item.startTimestamp, now));
        long elapsed = Math.max(0L, (now - start) / 1000L);
        double cost = calculateBlocks(elapsed, rateMinutes(c)) * rate;

        SharedPreferences.Editor e = prefs(c).edit();
        e.putBoolean(K_ACTIVE, true);
        e.putLong(K_START, start);
        putDouble(e, K_INIT_BAL, effInit);
        putDouble(e, K_BALANCE, effInit - cost);
        e.apply();
    }

    // ───────────────────────── monedero y recargas ─────────────────────────

    static void addRecharge(Context c, double amount, String note) {
        if (amount <= 0.0)
            return;
        long now = System.currentTimeMillis();
        String cleanNote = note != null && note.trim().length() > 0 ? note.trim() : "Recarga manual";
        List<Recharge> list = loadRecharges(c);
        list.add(0, new Recharge(now, amount, now, cleanNote));
        while (list.size() > MAX_RECORDS)
            list.remove(list.size() - 1);
        saveRecharges(c, list);

        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit();
        if (isActive(c)) {
            double newInit = sessionInitialBalance(c) + amount;
            putDouble(e, K_INIT_BAL, newInit);
            putDouble(e, K_BALANCE, newInit - accumulatedCost(c));
        } else {
            putDouble(e, K_BALANCE, getDouble(p, K_BALANCE, 0.0) + amount);
        }
        e.apply();
    }

    static void updateRecharge(Context c, long id, double newAmount, String newNote) {
        if (newAmount <= 0.0)
            return;
        List<Recharge> list = loadRecharges(c);
        double diff = 0.0;
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            Recharge r = list.get(i);
            if (r.id == id) {
                diff = newAmount - r.amount;
                list.set(i, new Recharge(r.id, newAmount, r.timestamp,
                        newNote != null && newNote.trim().length() > 0 ? newNote.trim() : "Recarga manual"));
                found = true;
                break;
            }
        }
        if (!found)
            return;
        saveRecharges(c, list);
        applyBalanceDelta(c, diff);
    }

    static void deleteRecharge(Context c, long id) {
        List<Recharge> list = loadRecharges(c);
        double removed = 0.0;
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) {
                removed = list.get(i).amount;
                list.remove(i);
                found = true;
                break;
            }
        }
        if (!found)
            return;
        saveRecharges(c, list);
        applyBalanceDelta(c, -removed);
    }

    private static void applyBalanceDelta(Context c, double delta) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit();
        if (isActive(c)) {
            double newInit = sessionInitialBalance(c) + delta;
            putDouble(e, K_INIT_BAL, newInit);
            putDouble(e, K_BALANCE, newInit - accumulatedCost(c));
        } else {
            putDouble(e, K_BALANCE, getDouble(p, K_BALANCE, 0.0) + delta);
        }
        e.apply();
    }

    static void resetBalance(Context c) {
        if (isActive(c))
            stopSession(c, "Reinicio de saldo");
        SharedPreferences.Editor e = prefs(c).edit();
        putDouble(e, K_BALANCE, 0.0);
        putDouble(e, K_INIT_BAL, 0.0);
        e.apply();
    }

    static void clearAll(Context c) {
        SharedPreferences.Editor e = prefs(c).edit();
        e.putBoolean(K_ACTIVE, false);
        e.putLong(K_START, 0L);
        putDouble(e, K_BALANCE, 0.0);
        putDouble(e, K_INIT_BAL, 0.0);
        e.putString(K_HISTORY, "[]");
        e.putString(K_RECHARGES, "[]");
        e.apply();
    }

    // ───────────────────────── historial de sesiones y recargas
    // ─────────────────────────

    static List<Record> loadHistory(Context c) {
        ArrayList<Record> out = new ArrayList<Record>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(K_HISTORY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null)
                    continue;
                long id = o.optLong("id", i + 1L);
                long st = o.optLong("s", 0L);
                long en = o.optLong("e", 0L);
                long d = o.optLong("d", Math.max(1L, (en - st) / 1000L));
                double cost = o.optDouble("c", 0.0);
                String reason = o.optString("r", "Finalizado por usuario");
                double init = o.optDouble("b", 0.0);
                if (st > 0L && en >= st)
                    out.add(new Record(id, st, en, Math.max(1L, d), cost, reason, init));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    static void deleteRecord(Context c, long id) {
        List<Record> list = loadHistory(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) {
                list.remove(i);
                break;
            }
        }
        saveHistory(c, list);
    }

    private static void saveHistory(Context c, List<Record> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Record r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("s", r.startTimestamp);
                o.put("e", r.endTimestamp);
                o.put("d", r.durationSeconds);
                o.put("c", r.costCharged);
                o.put("r", r.reasonEnded);
                o.put("b", r.initialBalance);
                arr.put(o);
            }
        } catch (Throwable ignored) {
        }
        prefs(c).edit().putString(K_HISTORY, arr.toString()).apply();
    }

    static List<Recharge> loadRecharges(Context c) {
        ArrayList<Recharge> out = new ArrayList<Recharge>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(K_RECHARGES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null)
                    continue;
                long id = o.optLong("id", i + 1L);
                double amt = o.optDouble("a", 0.0);
                long ts = o.optLong("t", 0L);
                String note = o.optString("n", "");
                if (amt > 0.0)
                    out.add(new Recharge(id, amt, ts > 0L ? ts : id, note));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void saveRecharges(Context c, List<Recharge> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Recharge r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("a", r.amount);
                o.put("t", r.timestamp);
                o.put("n", r.note);
                arr.put(o);
            }
        } catch (Throwable ignored) {
        }
        prefs(c).edit().putString(K_RECHARGES, arr.toString()).apply();
    }

    static double totalSpent(Context c, List<Record> history) {
        double sum = 0.0;
        if (history != null)
            for (Record r : history)
                sum += r.costCharged;
        if (isActive(c))
            sum += accumulatedCost(c);
        return sum;
    }

    static double totalRecharged(List<Recharge> recharges) {
        double sum = 0.0;
        if (recharges != null)
            for (Recharge r : recharges)
                sum += r.amount;
        return sum;
    }

    // ───────────────────────── formato ─────────────────────────

    static String money(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    static String signedMoney(double v) {
        return isDebt(v) ? "-$" + money(-v) : "$" + money(v);
    }

    static String formatClock(long totalSeconds) {
        long s = Math.max(0L, totalSeconds);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, sec);
    }

    static String formatHuman(long totalSeconds) {
        long s = Math.max(0L, totalSeconds);
        long d = s / 86400L;
        long h = (s % 86400L) / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        StringBuilder sb = new StringBuilder();
        if (d > 0)
            sb.append(d).append("d ");
        if (h > 0 || d > 0)
            sb.append(h).append("h ");
        if (m > 0 || h > 0 || d > 0)
            sb.append(m).append("m ");
        sb.append(sec).append("s");
        return sb.toString().trim();
    }
}
