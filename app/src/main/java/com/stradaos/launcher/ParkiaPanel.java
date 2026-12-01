package com.stradaos.launcher;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Panel nativo completo de Parkia dentro de StradaOS (equivalente funcional de
 * ia-parkia: Monedero Digital,
 * recargas con historial editable, tarifas por bloque, Bahía de Estacionamiento
 * con deuda y agotamiento estimado,
 * totales y Registro de Sesiones), más su botón/píldora flotante {@link Pill}
 * visible sobre cualquier tema.
 */
class ParkiaPanel extends FrameLayout {

    interface Host {
        void openSettings();

        void onChanged();
    }

    static final int BLUE = 0xFF2563EB;
    static final int BLUE_SOFT_DARK = 0x2E2563EB;
    static final int BLUE_SOFT_LIGHT = 0x1A2563EB;
    static final int GREEN = 0xFF10B981;
    static final int GREEN_SOFT = 0x2410B981;
    static final int AMBER = 0xFFF59E0B;
    static final int AMBER_SOFT = 0x24F59E0B;
    static final int DANGER = 0xFFEF4444;
    static final int DANGER_SOFT = 0x24EF4444;

    private final float k;
    private final Host host;
    private final boolean narrow;
    private final View dim;
    private final LinearLayout sheet;
    private final LinearLayout bodyHost;
    private final TextView subTitleTv;
    private final float sheetW;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat fullFmt = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault());
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault());
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    private boolean open;
    private TextView timerTv;
    private TextView costTv;
    private TextView walletBalTv;
    private TextView walletEqTv;
    private TextView activeRowDurTv;
    private TextView activeRowCostTv;
    private TextView totalSpentTv;
    private TextView totalTimeTv;
    private long historicalSeconds;
    private double historicalSpent;
    private double lastDisplayedCost = -1;

    private final Runnable tick=new Runnable(){public void run(){if(!open)return;updateLiveTexts();if(ParkiaStore.isActive(getContext()))handler.postDelayed(this,1000L);}};

    ParkiaPanel(Context c, float scale, float boardW, float boardH, Host host) {
        super(c);
        this.k = scale > 0 ? scale : 1f;
        this.host = host;
        this.narrow = boardW < boardH;
        setVisibility(GONE);
        setClickable(true);
        if (Build.VERSION.SDK_INT >= 21)
            setElevation(32f * k);

        dim = new View(c);
        dim.setBackgroundColor(Main.LIGHT ? 0x66000000 : 0x88000000);
        addView(dim, new LayoutParams(-1, -1));
        dim.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                close();
            }
        });

        sheetW = (narrow ? 0.95f : 0.88f) * boardW;
        sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(px(18), px(14), px(18), px(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((Main.CARD & 0x00FFFFFF) | (Main.LIGHT ? 0xF5000000 : 0xF2000000));
        bg.setCornerRadius(px(24));
        bg.setStroke(Math.max(1, px(1)), Main.LIGHT ? 0x1A000000 : 0x24FFFFFF);
        sheet.setBackground(bg);
        sheet.setClickable(true);

        LayoutParams slp = new LayoutParams(px(sheetW), -1);
        slp.gravity = Gravity.RIGHT;
        slp.topMargin = slp.bottomMargin = px(12);
        slp.rightMargin = px(12);
        addView(sheet, slp);

        sheet.setOnTouchListener(new OnTouchListener() {
            float x0;
            boolean drag;

            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    x0 = e.getRawX();
                    drag = false;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float dx = e.getRawX() - x0;
                    if (dx > px(28))
                        drag = true;
                    if (drag)
                        sheet.setTranslationX(Math.max(0, dx));
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                        || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    if (drag && sheet.getTranslationX() > px(90))
                        close();
                    else
                        sheet.animate().translationX(0).setDuration(160).start();
                }
                return drag;
            }
        });

        // ── Encabezado ──
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv("Parkia · Control de parqueo", 20, Main.TEXT, true));
        subTitleTv = tv("", 12, Main.MUTED, false);
        subTitleTv.setSingleLine(true);
        subTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subTitleTv);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        final TextView syncBtn = pill("Sinc.", 13, BLUE_SOFT_DARK, BLUE, 0);
        syncBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                syncBtn.setEnabled(false);
                syncBtn.setText("Sinc...");
                ParkiaSync.syncAsync(getContext(), true, new ParkiaSync.Listener() {
                    public void onResult(boolean ok, boolean changed, String message) {
                        syncBtn.setEnabled(true);
                        syncBtn.setText("Sinc.");
                        if (changed) {
                            rebuildBody();
                            startTicker();
                            if (ParkiaPanel.this.host != null)
                                ParkiaPanel.this.host.onChanged();
                        } else if (ok && open) {
                            rebuildBody();
                        }
                        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        LinearLayout.LayoutParams syLp = new LinearLayout.LayoutParams(-2, px(38));
        syLp.leftMargin = px(8);
        head.addView(syncBtn, syLp);

        TextView tariffBtn = pill("Tarifa", 13, Main.BTN, Main.TEXT, 0);
        tariffBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                showTariffDialog();
            }
        });
        LinearLayout.LayoutParams tfLp = new LinearLayout.LayoutParams(-2, px(38));
        tfLp.leftMargin = px(8);
        head.addView(tariffBtn, tfLp);

        TextView setBtn = pill("Ajustes", 13, Main.BTN, Main.TEXT, 0);
        setBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                closeNow();
                if (ParkiaPanel.this.host != null)
                    ParkiaPanel.this.host.openSettings();
            }
        });
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(-2, px(38));
        setLp.leftMargin = px(8);
        head.addView(setBtn, setLp);

        TextView closeBtn = pill("✕", 16, Main.BTN, Main.TEXT, 0);
        closeBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                close();
            }
        });
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(px(44), px(38));
        xLp.leftMargin = px(8);
        head.addView(closeBtn, xLp);
        sheet.addView(head);

        bodyHost = new LinearLayout(c);
        bodyHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bhp = new LinearLayout.LayoutParams(-1, 0, 1);
        bhp.topMargin = px(10);
        sheet.addView(bodyHost, bhp);
    }

    boolean isOpen() {
        return open;
    }

    void open() {
        rebuildBody();
        if (open) {
            startTicker();
            return;
        }
        open = true;
        setVisibility(VISIBLE);
        bringToFront();
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        sheet.setTranslationX(px(sheetW + 30));
        sheet.animate().translationX(0).setDuration(240).setInterpolator(new DecelerateInterpolator()).start();
        startTicker();
        ParkiaSync.syncAsync(getContext(), false, new ParkiaSync.Listener() {
            public void onResult(boolean ok, boolean changed, String message) {
                if (changed && open) {
                    rebuildBody();
                    startTicker();
                } else if (ok && open) {
                    updateSubTitle(getContext(), ParkiaStore.isActive(getContext()),
                            ParkiaStore.startTimestamp(getContext()),
                            ParkiaStore.rateAmount(getContext()),
                            ParkiaStore.rateMinutes(getContext()));
                }
                if (changed && ParkiaPanel.this.host != null)
                    ParkiaPanel.this.host.onChanged();
            }
        });
    }

    void refreshFromSync() {
        if (open) {
            rebuildBody();
            startTicker();
        }
    }

    void close() {
        if (!open)
            return;
        open = false;
        handler.removeCallbacks(tick);
        dim.animate().alpha(0f).setDuration(180).start();
        sheet.animate().translationX(px(sheetW + 30)).setDuration(200).withEndAction(new Runnable() {
            public void run() {
                if (!open)
                    setVisibility(GONE);
            }
        }).start();
    }

    void closeNow() {
        open = false;
        handler.removeCallbacks(tick);
        setVisibility(GONE);
    }

    void onHostResume() {
        if (open) {
            rebuildBody();
            startTicker();
        }
    }

    void onHostPause() {
        handler.removeCallbacks(tick);
    }

    private void startTicker() {
        handler.removeCallbacks(tick);
        if (open && ParkiaStore.isActive(getContext())) {
            updateLiveTexts();
            handler.postDelayed(tick, 1000L);
        }
    }

    private void updateLiveTexts() {
        Context c = getContext();
        boolean active = ParkiaStore.isActive(c);
        long elapsed = ParkiaStore.elapsedSeconds(c);
        double cost = ParkiaStore.accumulatedCost(c);
        double bal = ParkiaStore.balance(c);
        double rateAmt = ParkiaStore.rateAmount(c);
        int rateMin = ParkiaStore.rateMinutes(c);

        // Si cambió de bloque (subió el costo o entró en deuda), reconstruimos para
        // actualizar colores/insignias
        if (active && lastDisplayedCost >= 0 && Math.abs(cost - lastDisplayedCost) > 0.0001) {
            rebuildBody();
            if (host != null)
                host.onChanged();
            return;
        }

        String clock = ParkiaStore.formatClock(elapsed);
        if (timerTv != null)
            timerTv.setText(clock);
        if (costTv != null)
            costTv.setText("$" + ParkiaStore.money(cost) + " USD");
        if (walletBalTv != null)
            walletBalTv.setText(ParkiaStore.signedMoney(bal));
        if (walletEqTv != null) {
            walletEqTv.setText(ParkiaStore.isDebt(bal)
                    ? "Debe pagar $" + ParkiaStore.money(-bal) + " USD al salir"
                    : ParkiaStore.availableTimeFormatted(bal, rateAmt, rateMin));
        }
        if (activeRowDurTv != null)
            activeRowDurTv.setText("Duración en curso: " + clock);
        if (activeRowCostTv != null)
            activeRowCostTv.setText("$" + ParkiaStore.money(cost) + " USD");
        if (totalSpentTv != null)
            totalSpentTv.setText("$" + ParkiaStore.money(historicalSpent + (active ? cost : 0.0)));
        if (totalTimeTv != null)
            totalTimeTv.setText(ParkiaStore.formatHuman(historicalSeconds + (active ? elapsed : 0L)));
    }

    private void notifyChanged() {
        rebuildBody();
        startTicker();
        if (host != null)
            host.onChanged();
    }

    private void updateSubTitle(Context c, boolean active, long startTs, double rateAmt, int rateMin) {
        String sync = ParkiaSync.statusShort(c);
        subTitleTv.setText("Tarifa: $" + ParkiaStore.money(rateAmt) + " USD / " + rateMin + " min  ·  "
                + (active ? "Sesión activa desde " + timeFmt.format(new Date(startTs)) : "Bahía libre")
                + (sync.length() > 0 ? "  ·  " + sync : ""));
    }

    private void rebuildBody() {
        Context c = getContext();
        bodyHost.removeAllViews();
        timerTv = costTv = walletBalTv = walletEqTv = activeRowDurTv = activeRowCostTv = totalSpentTv = totalTimeTv = null;

        final boolean active = ParkiaStore.isActive(c);
        final long startTs = ParkiaStore.startTimestamp(c);
        final long elapsed = ParkiaStore.elapsedSeconds(c);
        final double rateAmt = ParkiaStore.rateAmount(c);
        final int rateMin = ParkiaStore.rateMinutes(c);
        final double bal = ParkiaStore.balance(c);
        final double initBal = ParkiaStore.sessionInitialBalance(c);
        final double cost = ParkiaStore.accumulatedCost(c);
        lastDisplayedCost = active ? cost : -1;

        final List<ParkiaStore.Record> history = ParkiaStore.loadHistory(c);
        final List<ParkiaStore.Recharge> recharges = ParkiaStore.loadRecharges(c);
        historicalSeconds = 0L;
        historicalSpent = 0.0;
        for (ParkiaStore.Record r : history) {
            historicalSeconds += r.durationSeconds;
            historicalSpent += r.costCharged;
        }

        int edge = Main.LIGHT ? 0x1C000000 : 0x22FFFFFF;
        updateSubTitle(c, active, startTs, rateAmt, rateMin);

        View walletCard = buildWalletCard(bal, rateAmt, rateMin, active, recharges.size(), edge);
        View bayCard = buildBayCard(active, startTs, initBal, elapsed, cost, rateAmt, rateMin, edge);
        View historyCard = buildHistoryCard(active, startTs, initBal, elapsed, cost, history, edge);

        if (!narrow) {
            LinearLayout cols = new LinearLayout(c);
            cols.setOrientation(LinearLayout.HORIZONTAL);

            ScrollView leftSv = new ScrollView(c);
            leftSv.setFillViewport(true);
            LinearLayout leftCol = new LinearLayout(c);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(walletCard, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
            bLp.topMargin = px(10);
            leftCol.addView(bayCard, bLp);
            leftSv.addView(leftCol, new ViewGroup.LayoutParams(-1, -2));

            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, -1, 0.50f);
            lLp.rightMargin = px(12);
            cols.addView(leftSv, lLp);

            cols.addView(historyCard, new LinearLayout.LayoutParams(0, -1, 0.50f));
            bodyHost.addView(cols, new LinearLayout.LayoutParams(-1, -1));
        } else {
            ScrollView sv = new ScrollView(c);
            LinearLayout stack = new LinearLayout(c);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(walletCard, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
            bLp.topMargin = px(10);
            stack.addView(bayCard, bLp);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.topMargin = px(10);
            stack.addView(historyCard, hlp);
            sv.addView(stack, new ViewGroup.LayoutParams(-1, -2));
            bodyHost.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        }
    }

    // ───────────────────────── Card 1: Monedero Digital ─────────────────────────

    private View buildWalletCard(double bal, double rateAmt, int rateMin, boolean active, int rechargeCount, int edge) {
        Context c = getContext();
        boolean debt = ParkiaStore.isDebt(bal);
        boolean exhausted = ParkiaStore.isExhausted(bal);
        boolean low = ParkiaStore.isLowBalance(bal, rateAmt, rateMin);

        int borderCol = exhausted ? DANGER : low ? AMBER : edge;
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(boxBg(Main.INNER, borderCol, 16));
        card.setPadding(px(14), px(12), px(14), px(12));

        // Encabezado + Reiniciar saldo
        LinearLayout hdr = new LinearLayout(c);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(tv("Monedero Digital", 15, Main.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView rstBtn = pill("Reiniciar", 11, DANGER_SOFT, DANGER, DANGER);
        rstBtn.setPadding(px(10), px(4), px(10), px(4));
        rstBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                confirmResetBalance();
            }
        });
        hdr.addView(rstBtn);
        card.addView(hdr);

        // Saldo + insignia de estado
        LinearLayout balRow = new LinearLayout(c);
        balRow.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(-1, -2);
        brLp.topMargin = px(8);

        LinearLayout balCol = new LinearLayout(c);
        balCol.setOrientation(LinearLayout.VERTICAL);
        balCol.addView(tv(debt ? "DEUDA PENDIENTE" : "SALDO DISPONIBLE", 10, debt ? DANGER : Main.MUTED, true));
        walletBalTv = mono(ParkiaStore.signedMoney(bal), 28, exhausted ? DANGER : Main.TEXT, true);
        balCol.addView(walletBalTv);
        balRow.addView(balCol, new LinearLayout.LayoutParams(0, -2, 1));

        String statusTxt = debt ? "En deuda" : exhausted ? "Saldo agotado" : low ? "Saldo bajo" : "Saldo óptimo";
        int stCol = exhausted ? DANGER : low ? AMBER : GREEN;
        int stSoft = exhausted ? DANGER_SOFT : low ? AMBER_SOFT : GREEN_SOFT;
        TextView stBadge = pill(statusTxt, 11, stSoft, stCol, stCol);
        stBadge.setPadding(px(10), px(4), px(10), px(4));
        balRow.addView(stBadge);
        card.addView(balRow, brLp);

        // Equivalencia de tiempo continuo
        LinearLayout eqBox = new LinearLayout(c);
        eqBox.setOrientation(LinearLayout.VERTICAL);
        eqBox.setBackground(boxBg(Main.CARD, edge, 10));
        eqBox.setPadding(px(10), px(7), px(10), px(7));
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(-1, -2);
        eqLp.topMargin = px(8);
        eqBox.addView(tv(debt ? "Deuda acumulada por pagar:" : "Equivalencia para parqueo continuo:", 10,
                debt ? DANGER : Main.MUTED, false));
        walletEqTv = tv(debt ? "Debe pagar $" + ParkiaStore.money(-bal) + " USD al salir"
                : ParkiaStore.availableTimeFormatted(bal, rateAmt, rateMin),
                13, exhausted ? DANGER : Main.TEXT, true);
        eqBox.addView(walletEqTv);
        card.addView(eqBox, eqLp);

        // Agotamiento estimado cuando hay sesión activa
        String exhaustTxt = ParkiaStore.estimatedExhaustionText(c);
        if (active && exhaustTxt != null) {
            LinearLayout exBox = new LinearLayout(c);
            exBox.setOrientation(LinearLayout.VERTICAL);
            exBox.setBackground(boxBg(debt ? DANGER_SOFT : AMBER_SOFT, debt ? DANGER : AMBER, 10));
            exBox.setPadding(px(10), px(7), px(10), px(7));
            LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(-1, -2);
            exLp.topMargin = px(6);
            exBox.addView(tv(debt ? "Estado de fondos de la sesión:" : "Agotamiento estimado:", 10,
                    debt ? DANGER : AMBER, true));
            exBox.addView(tv(exhaustTxt, 12, debt ? DANGER : Main.TEXT, true));
            card.addView(exBox, exLp);
        }

        // Botones Recargar Saldo + Historial de Recargas
        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(-1, -2);
        btLp.topMargin = px(10);

        TextView recBtn = pill("Recargar Saldo", 13, BLUE, Color.WHITE, 0);
        recBtn.setPadding(px(12), px(10), px(12), px(10));
        recBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                showRechargeDialog();
            }
        });
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(0, -2, 1.15f);
        r1Lp.rightMargin = px(8);
        btns.addView(recBtn, r1Lp);

        TextView histBtn = pill(rechargeCount > 0 ? "Recargas (" + rechargeCount + ")" : "Recargas",
                13, Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK, BLUE, BLUE);
        histBtn.setPadding(px(10), px(10), px(10), px(10));
        histBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                showRechargeHistoryDialog();
            }
        });
        btns.addView(histBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(btns, btLp);

        return card;
    }

    // ───────────────────────── Card 2: Bahía de Estacionamiento
    // ─────────────────────────

    private View buildBayCard(final boolean active, final long startTs, double initBal, long elapsed,
                              double cost, double rateAmt, int rateMin, int edge) {
        Context c = getContext();
        boolean debt = active && (cost > initBal);
        int statusColor = active ? (debt ? DANGER : BLUE) : GREEN;
        int statusSoft = active ? (debt ? DANGER_SOFT : (Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK)) : GREEN_SOFT;

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(boxBg(Main.INNER, active ? statusColor : edge, 16));
        card.setPadding(px(14), px(12), px(14), px(12));

        LinearLayout hdr = new LinearLayout(c);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(tv("Bahía de Estacionamiento", 15, Main.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView badge = pill(active ? (debt ? "EN DEUDA" : "EN SESIÓN") : "LIBRE", 11, statusSoft, statusColor, statusColor);
        badge.setPadding(px(10), px(4), px(10), px(4));
        hdr.addView(badge);
        card.addView(hdr);

        // Cronómetro + Costo de bloque(s)
        LinearLayout metrics = new LinearLayout(c);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setBackground(boxBg(Main.CARD, active ? statusColor : edge, 12));
        metrics.setPadding(px(12), px(12), px(12), px(12));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(-1, -2);
        mLp.topMargin = px(8);

        LinearLayout tCol = new LinearLayout(c);
        tCol.setOrientation(LinearLayout.VERTICAL);
        tCol.setGravity(Gravity.CENTER_HORIZONTAL);
        tCol.addView(tv("TIEMPO TRANSCURRIDO", 10, Main.MUTED, true));
        timerTv = mono(ParkiaStore.formatClock(elapsed), 24, Main.TEXT, true);
        timerTv.setPadding(0, px(3), 0, 0);
        tCol.addView(timerTv);
        metrics.addView(tCol, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout cCol = new LinearLayout(c);
        cCol.setOrientation(LinearLayout.VERTICAL);
        cCol.setGravity(Gravity.CENTER_HORIZONTAL);
        cCol.addView(tv(debt ? "COSTO (EN DEUDA)" : "COSTO DE BLOQUE(S)", 10, debt ? DANGER : Main.MUTED, true));
        costTv = mono("$" + ParkiaStore.money(cost) + " USD", 22, debt ? DANGER : active ? BLUE : Main.TEXT, true);
        costTv.setPadding(0, px(4), 0, 0);
        cCol.addView(costTv);
        metrics.addView(cCol, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(metrics, mLp);

        if (active) {
            LinearLayout entryRow = new LinearLayout(c);
            entryRow.setOrientation(LinearLayout.HORIZONTAL);
            entryRow.setGravity(Gravity.CENTER_VERTICAL);
            entryRow.setBackground(boxBg(debt ? DANGER_SOFT : Main.CARD, debt ? DANGER : edge, 10));
            entryRow.setPadding(px(10), px(7), px(8), px(7));
            LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(-1, -2);
            erLp.topMargin = px(8);

            LinearLayout infoCol = new LinearLayout(c);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.addView(mono("Entrada: " + fullFmt.format(new Date(startTs)), 11.5f, Main.TEXT, true));
            String balLine = debt
                    ? "Saldo inicial: $" + ParkiaStore.money(initBal) + " · Deuda: -$" + ParkiaStore.money(cost - initBal)
                    : "Saldo inicial: $" + ParkiaStore.money(initBal) + " USD";
            infoCol.addView(tv(balLine, 10.5f, debt ? DANGER : Main.MUTED, debt));
            entryRow.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1));

            TextView editBtn = pill("Modificar", 11, Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK, BLUE, BLUE);
            editBtn.setPadding(px(10), px(6), px(10), px(6));
            editBtn.setOnClickListener(new OnClickListener() { public void onClick(View v) { showEditActiveSessionDialog(true); } });
            entryRow.addView(editBtn);
            card.addView(entryRow, erLp);
        }

        // Botones de acción
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, -2);
        aLp.topMargin = px(10);

        if (!active) {
            TextView startBtn = pill("Iniciar Sesión", 14, BLUE, Color.WHITE, 0);
            startBtn.setPadding(px(12), px(11), px(12), px(11));
            startBtn.setOnClickListener(new OnClickListener() {

    public void onClick(View v) {
        requestStartSession();
    }});

    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, -2, 1.25f);sLp.rightMargin=

    px(8);
            actions.addView(startBtn, sLp);

            TextView customBtn = pill("Personalizado", 13, Main.BTN, Main.TEXT, edge);
            customBtn.setPadding(px(10), px(11), px(10), px(11));
            customBtn.setOnClickListener(new OnClickListener() { public void onClick(View v) { showEditActiveSessionDialog(false); } });
            actions.addView(customBtn, new LinearLayout.LayoutParams(0, -2, 0.9f));
        }else

    {
            TextView stopBtn = pill("Finalizar y Cobrar", 15, DANGER, Color.WHITE, 0);
            stopBtn.setPadding(px(14), px(11), px(14), px(11));
            stopBtn.setOnClickListener(new OnClickListener() { public void onClick(View v) { confirmStopSession(); } });
            actions.addView(stopBtn, new LinearLayout.LayoutParams(-1, -2));
        }
        card.addView(actions, aLp);

        return card;
    }

    // ───────────────────────── Card 3: Registro de Sesiones y Totales
    // ─────────────────────────

    private View buildHistoryCard(boolean active, long startTs, double initBal, long elapsed,
                                  double cost, List<ParkiaStore.Record> history, int edge) {
        Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(boxBg(Main.INNER, edge, 16));
        card.setPadding(px(14), px(12), px(14), px(12));

        LinearLayout hdr = new LinearLayout(c);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(tv("Registro de Sesiones", 15, Main.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView resetBtn = pill("Resetear todo", 11, DANGER_SOFT, DANGER, DANGER);
        resetBtn.setPadding(px(10), px(4), px(10), px(4));
        resetBtn.setOnClickListener(new OnClickListener() {

    public void onClick(View v) {
        confirmResetAll();
    }});hdr.addView(resetBtn);card.addView(hdr);

        // Métricas totales: Total gastado + Sesiones + Tiempo total
        LinearLayout stats = new LinearLayout(c);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
        stLp.topMargin = px(8);
        stLp.bottomMargin = px(8);

        double grandSpent = historicalSpent + (active ? cost : 0.0);
        LinearLayout m1 = metricBox("TOTAL GASTADO", "$" + ParkiaStore.money(grandSpent), edge);
        totalSpentTv = (TextView) m1.getChildAt(1);
        LinearLayout.LayoutParams m1Lp = new LinearLayout.LayoutParams(0, -2, 1);
        m1Lp.rightMargin = px(6);
        stats.addView(m1, m1Lp);

        int count = history.size() + (active ? 1 : 0);
        LinearLayout m2 = metricBox("SESIONES", String.valueOf(count), edge);
        LinearLayout.LayoutParams m2Lp = new LinearLayout.LayoutParams(0, -2, 0.72f);
        m2Lp.rightMargin = px(6);
        stats.addView(m2, m2Lp);

        LinearLayout m3 = metricBox("TIEMPO TOTAL", ParkiaStore.formatHuman(historicalSeconds + (active ? elapsed : 0L)), edge);
        totalTimeTv = (TextView) m3.getChildAt(1);
        stats.addView(m3, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(stats, stLp);

        ScrollView listSv = new ScrollView(c);
        LinearLayout listCol = new LinearLayout(c);
        listCol.setOrientation(LinearLayout.VERTICAL);

        if (active) listCol.addView(buildActiveHistoryRow(startTs, initBal, elapsed, cost));

        if (history.isEmpty() && !active) {
            LinearLayout empty = new LinearLayout(c);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setBackground(boxBg(Main.CARD, edge, 12));
            empty.setPadding(px(14), px(20), px(14), px(20));
            TextView e1 = tv("Aún no hay sesiones registradas", 14, Main.TEXT, true);
            e1.setGravity(Gravity.CENTER);
            empty.addView(e1);
            TextView e2 = tv("Las sesiones finalizadas se guardarán aquí automáticamente.", 11.5f, Main.MUTED, false);
            e2.setGravity(Gravity.CENTER);
            e2.setPadding(0, px(4), 0, 0);
            empty.addView(e2);
            listCol.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (ParkiaStore.Record item : history) {
                View row = buildHistoryRow(item, edge);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = px(8);
                listCol.addView(row, rlp);
            }
        }

        listSv.addView(listCol, new ViewGroup.LayoutParams(-1, -2));
        card.addView(listSv, new LinearLayout.LayoutParams(-1, narrow ? px(240) : 0, narrow ? 0 : 1));
        return card;
    }

    private LinearLayout metricBox(String label, String value, int edge) {
        LinearLayout b = new LinearLayout(getContext());
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(boxBg(Main.CARD, edge, 10));
        b.setPadding(px(9), px(7), px(9), px(7));
        b.addView(tv(label, 9.5f, Main.MUTED, true));
        TextView v = mono(value, 13, Main.TEXT, true);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setPadding(0, px(2), 0, 0);
        b.addView(v);
        return b;
    }


    private View buildActiveHistoryRow(long startTs, double initBal, long elapsed, double cost) {
        boolean debt = cost > initBal;
        int col = debt ? DANGER : BLUE;
        int bg = debt ? DANGER_SOFT : (Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK);
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(boxBg(bg, col, 12));
        row.setPadding(px(12), px(10), px(12), px(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(8);
        row.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(tv(dateFmt.format(new Date(startTs)), 11, col, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView tag = pill(debt ? "SESIÓN EN DEUDA" : "SESIÓN EN CURSO", 10, bg, col, col);
        tag.setPadding(px(8), px(2), px(8), px(2));
        top.addView(tag);
        row.addView(top);

        LinearLayout mid = new LinearLayout(getContext());
        mid.setGravity(Gravity.CENTER_VERTICAL);
        mid.setPadding(0, px(5), 0, px(3));
        mid.addView(mono("Entrada: " + timeFmt.format(new Date(startTs)), 13, Main.TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        activeRowCostTv = mono("$" + ParkiaStore.money(cost) + " USD", 14, col, true);
        mid.addView(activeRowCostTv);
        row.addView(mid);

        LinearLayout bot = new LinearLayout(getContext());
        bot.setGravity(Gravity.CENTER_VERTICAL);
        activeRowDurTv = tv("Duración en curso: " + ParkiaStore.formatClock(elapsed), 11, Main.SOFT, false);
        bot.addView(activeRowDurTv, new LinearLayout.LayoutParams(0, -2, 1));
        String balTxt = debt ? "Deuda: -$" + ParkiaStore.money(cost - initBal)
                : "Inicial: $" + ParkiaStore.money(initBal);
        bot.addView(tv(balTxt, 11, debt ? DANGER : Main.MUTED, debt));
        row.addView(bot);
        return row;
    }

    private View buildHistoryRow(final ParkiaStore.Record item, int edge) {
        boolean exhausted = item.reasonEnded.toLowerCase(Locale.US).contains("agotado");
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(boxBg(Main.CARD, exhausted ? DANGER : edge, 12));
        row.setPadding(px(12), px(9), px(12), px(9));

        LinearLayout top = new LinearLayout(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(tv(dateFmt.format(new Date(item.startTimestamp)), 11, Main.MUTED, true),
                new LinearLayout.LayoutParams(0, -2, 1));

        TextView resBtn = pill("Reanudar", 10.5f, Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK, BLUE, BLUE);
        resBtn.setPadding(px(8), px(3), px(8), px(3));
        resBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                confirmResumeRecord(item);
            }
        });
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(-2, -2);
        resLp.rightMargin = px(6);
        top.addView(resBtn, resLp);

        TextView delBtn = pill("Eliminar", 10.5f, DANGER_SOFT, DANGER, DANGER);
        delBtn.setPadding(px(8), px(3), px(8), px(3));
        delBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                confirmDeleteRecord(item);
            }
        });
        top.addView(delBtn);
        row.addView(top);

        LinearLayout mid = new LinearLayout(getContext());
        mid.setGravity(Gravity.CENTER_VERTICAL);
        mid.setPadding(0, px(5), 0, px(3));
        String times = timeFmt.format(new Date(item.startTimestamp)) + "  →  "
                + timeFmt.format(new Date(item.endTimestamp));
        mid.addView(mono(times, 13, Main.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        mid.addView(mono("$" + ParkiaStore.money(item.costCharged) + " USD", 13.5f, exhausted ? DANGER : BLUE, true));
        row.addView(mid);

        LinearLayout bot = new LinearLayout(getContext());
        bot.setGravity(Gravity.CENTER_VERTICAL);
        String durText = "Duración: " + ParkiaStore.formatHuman(item.durationSeconds)
                + " (" + ParkiaStore.formatClock(item.durationSeconds) + ")";
        bot.addView(tv(durText, 11, Main.MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        bot.addView(tv(item.reasonEnded, 10, exhausted ? DANGER : Main.MUTED, false));
        row.addView(bot);
        return row;
    }

    // ───────────────────────── diálogos de monedero, tarifa y sesiones
    // ─────────────────────────

    private int dlgTheme() {
        return Main.LIGHT ? android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Dialog_Alert;
    }

    private void toast(String msg) {
        Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
    }


    private EditText input(String hint, String value, int inputType) {
        EditText et = new EditText(getContext());
        et.setHint(hint);
        et.setText(value != null ? value : "");
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setTextColor(Main.TEXT);
        et.setHintTextColor(Main.MUTED);
        et.setBackground(boxBg(Main.INNER, Main.LIGHT ? 0x26000000 : 0x33FFFFFF, 12));
        et.setPadding(px(14), px(10), px(14), px(10));
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * k * Main.FONT);
        return et;
    }

    void requestStartSession() {
        Context c = getContext();
        double bal = ParkiaStore.balance(c);
        double rate = ParkiaStore.rateAmount(c);
        int min = ParkiaStore.rateMinutes(c);
        if (bal < rate || rate <= 0.0) {
            new TB(c, dlgTheme())
                .setTitle("Saldo insuficiente")
                .setMessage("Necesitas al menos $" + ParkiaStore.money(rate) + " USD (1 bloque de " + min
                        + " min) para iniciar una sesión.\n\nSaldo actual: " + ParkiaStore.signedMoney(bal) + " USD.")
                .setPositiveButton("Recargar saldo", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { showRechargeDialog(); }
                })
                .setNegativeButton("Cancelar", null)
                .show();
            return;
        }
        new TB(c, dlgTheme())
            .setTitle("¿Iniciar sesión de parqueo?")
            .setMessage("Se descontará el primer bloque de $" + ParkiaStore.money(rate) + " USD (" + min
                    + " min).\nSaldo disponible: $" + ParkiaStore.money(bal) + " USD.")
            .setPositiveButton("Iniciar ahora", new DialogInterface.OnClickListener() {

    public void onClick(DialogInterface d, int w) {
        if (ParkiaStore.startSession(getContext())) {
            toast("Sesión de parqueo iniciada");
            notifyChanged();
        }
    }

    }).setNegativeButton("Cancelar",null).show();}

    void confirmStopSession() {
        Context c = getContext();
        long elapsed = ParkiaStore.elapsedSeconds(c);
        double cost = ParkiaStore.accumulatedCost(c);
        double initBal = ParkiaStore.sessionInitialBalance(c);
        double rem = initBal - cost;
        String msg = "Tiempo transcurrido: " + ParkiaStore.formatHuman(elapsed) + " (" + ParkiaStore.formatClock(elapsed) + ")"
                + "\nCosto total: $" + ParkiaStore.money(cost) + " USD"
                + "\n" + (ParkiaStore.isDebt(rem)
                    ? "Deuda pendiente: -$" + ParkiaStore.money(-rem) + " USD"
                    : "Saldo restante: $" + ParkiaStore.money(rem) + " USD");
        new TB(c, dlgTheme())
            .setTitle("¿Finalizar y cobrar?")
            .setMessage(msg)
            .setPositiveButton("Finalizar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    ParkiaStore.stopSession(getContext(), "Finalizado por usuario");
                    toast("Sesión finalizada y guardada");
                    notifyChanged();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }


    void showRechargeDialog() {
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = px(18);
        box.setPadding(pad, px(6), pad, px(4));

        final EditText amtEt = input("Monto en USD (ej. 5.00)", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(amtEt, new LinearLayout.LayoutParams(-1, -2));

        // Botones rápidos de recarga
        LinearLayout chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(-1, -2);
        chLp.topMargin = px(10);
        final String[] presets = {"1.00", "2.00", "5.00", "10.00"};
        for (int i = 0; i < presets.length; i++) {
            final String val = presets[i];
            TextView ch = pill("+$" + val, 12, Main.BTN, Main.TEXT, 0);
            ch.setPadding(px(8), px(7), px(8), px(7));
            ch.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    amtEt.setText(val);
                    amtEt.setSelection(val.length());
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = px(6);
            chips.addView(ch, lp);
        }
        box.addView(chips, chLp);

        final EditText noteEt = input("Nota o referencia (opcional)", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(-1, -2);
        nLp.topMargin = px(10);
        box.addView(noteEt, nLp);

        new TB(c, dlgTheme())
            .setTitle("Recargar Saldo")
            .setView(box)
            .setPositiveButton("Confirmar recarga", new DialogInterface.OnClickListener() {

    public void onClick(DialogInterface d, int w) {
        double v = parseMoney(amtEt.getText().toString());
        if (v <= 0.0) {
            toast("Ingresa un monto válido mayor a 0");
            return;
        }
        ParkiaStore.addRecharge(getContext(), v, noteEt.getText().toString());
        toast("Recarga de $" + ParkiaStore.money(v) + " USD aplicada");
        notifyChanged();
    }

    }).setNegativeButton("Cancelar",null).show();}

    void showRechargeHistoryDialog() {
        Context c = getContext();
        final List<ParkiaStore.Recharge> list = ParkiaStore.loadRecharges(c);
        double total = ParkiaStore.totalRecharged(list);
        if (list.isEmpty()) {
            new TB(c, dlgTheme())
                .setTitle("Historial de Recargas")
                .setMessage("Aún no has registrado recargas.")
                .setPositiveButton("Nueva recarga", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { showRechargeDialog(); }
                })
                .setNegativeButton("Cerrar", null)
                .show();
            return;
        }
        String[] rows = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            ParkiaStore.Recharge r = list.get(i);
            String note = r.note.length() > 0 ? " · " + r.note : "";
            rows[i] = "+$" + ParkiaStore.money(r.amount) + " USD  ·  " + fullFmt.format(new Date(r.timestamp)) + note;
        }
        new TB(c, dlgTheme())
            .setTitle("Recargas (" + list.size() + ") · Total $" + ParkiaStore.money(total))
            .setItems(rows, new DialogInterface.OnClickListener() {

    public void onClick(DialogInterface d, int which) {
                    showRechargeItemActions(list.get(which));
                }
            })
            .setPositiveButton("Nueva recarga", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { showRechargeDialog(); }
            })
            .setNegativeButton("Cerrar", null)
            .show();
    }

    private void showRechargeItemActions(final ParkiaStore.Recharge item) {
        new TB(getContext(), dlgTheme())
            .setTitle("+$" + ParkiaStore.money(item.amount) + " USD")
            .setMessage(fullFmt.format(new Date(item.timestamp)) + (item.note.length() > 0 ? "\n" + item.note : ""))
            .setItems(new String[]{"Editar recarga", "Eliminar recarga"}, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) showEditRechargeDialog(item);
                    else confirmDeleteRecharge(item);
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void showEditRechargeDialog(final ParkiaStore.Recharge item) {
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = px(18);
        box.setPadding(pad, px(6), pad, px(4));

        final EditText amtEt = input("Monto en USD", ParkiaStore.money(item.amount),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(amtEt, new LinearLayout.LayoutParams(-1, -2));

        final EditText noteEt = input("Nota", item.note,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(-1, -2);
        nLp.topMargin = px(10);
        box.addView(noteEt, nLp);

        new TB(c, dlgTheme())
                .setTitle("Editar recarga")
                .setView(box)
                .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        double v = parseMoney(amtEt.getText().toString());
                        if (v <= 0.0) {
                            toast("Ingresa un monto válido mayor a 0");
                            return;
                        }
                        ParkiaStore.updateRecharge(getContext(), item.id, v, noteEt.getText().toString());
                        toast("Recarga actualizada");
                        notifyChanged();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmDeleteRecharge(final ParkiaStore.Recharge item) {
        new TB(getContext(), dlgTheme())
                .setTitle("¿Eliminar recarga?")
                .setMessage("Se descontará $" + ParkiaStore.money(item.amount) + " USD de tu saldo actual.")
                .setPositiveButton("Eliminar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ParkiaStore.deleteRecharge(getContext(), item.id);
                        toast("Recarga eliminada");
                        notifyChanged();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    void showTariffDialog() {
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = px(18);
        box.setPadding(pad, px(6), pad, px(4));

        box.addView(tv("Tarifa por bloque (USD):", 12, Main.MUTED, true));
        final EditText amtEt = input("Ej. 0.10", ParkiaStore.money(ParkiaStore.rateAmount(c)),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, -2);
        aLp.topMargin = px(4);
        box.addView(amtEt, aLp);

        TextView mLbl = tv("Minutos por bloque:", 12, Main.MUTED, true);
        mLbl.setPadding(0, px(12), 0, 0);
        box.addView(mLbl);
        final EditText minEt = input("Ej. 30", String.valueOf(ParkiaStore.rateMinutes(c)), InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(-1, -2);
        mLp.topMargin = px(4);
        box.addView(minEt, mLp);

        new TB(c, dlgTheme())
                .setTitle("Ajustar Tarifa")
                .setView(box)
                .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        double amt = parseMoney(amtEt.getText().toString());
                        int mins = 0;
                        try {
                            mins = Integer.parseInt(minEt.getText().toString().trim());
                        } catch (Throwable ignored) {
                        }
                        if (amt <= 0.0 || mins <= 0) {
                            toast("Ingresa una tarifa y minutos válidos mayores a 0");
                            return;
                        }
                        ParkiaStore.updateTariff(getContext(), amt, mins);
                        toast("Tarifa guardada: $" + ParkiaStore.money(amt) + " / " + mins + " min");
                        notifyChanged();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void showEditActiveSessionDialog(final boolean editingActive) {
        final Context c = getContext();
        final long[] targetTs = {editingActive ? ParkiaStore.startTimestamp(c) : System.currentTimeMillis()};
        double defBal = editingActive ? ParkiaStore.sessionInitialBalance(c) : Math.max(0.0, ParkiaStore.balance(c));
        final boolean is24h = DateFormat.is24HourFormat(c);
        final SimpleDateFormat pickTimeFmt = new SimpleDateFormat(is24h ? "HH:mm" : "hh:mm a", Locale.getDefault());
        final double rateAmt = ParkiaStore.rateAmount(c);
        final int rateMin = ParkiaStore.rateMinutes(c);

        ScrollView sv = new ScrollView(c);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = px(18);
        box.setPadding(pad, px(8), pad, px(6));
        sv.addView(box, new FrameLayout.LayoutParams(-1, -2));

        box.addView(tv("Fecha y hora de entrada (toca para elegir):", 12, Main.MUTED, true));

        // Controles gráficos rápidos de Fecha y Hora (DatePickerDialog / TimePickerDialog)
        LinearLayout pickRow = new LinearLayout(c);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pickRowLp = new LinearLayout.LayoutParams(-1, -2);
        pickRowLp.topMargin = px(8);

        LinearLayout dateCard = new LinearLayout(c);
        dateCard.setOrientation(LinearLayout.VERTICAL);
        dateCard.setGravity(Gravity.CENTER_HORIZONTAL);
        dateCard.setPadding(px(12), px(10), px(12), px(10));
        dateCard.setBackground(boxBg(Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK, BLUE, 14));
        dateCard.addView(tv("FECHA", 10, BLUE, true));
        final TextView dateValTv = mono("", 16, Main.TEXT, true);
        dateValTv.setPadding(0, px(3), 0, px(2));
        dateCard.addView(dateValTv);
        dateCard.addView(tv("Elegir fecha", 10.5f, Main.MUTED, false));
        pickRow.addView(dateCard, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout timeCard = new LinearLayout(c);
        timeCard.setOrientation(LinearLayout.VERTICAL);
        timeCard.setGravity(Gravity.CENTER_HORIZONTAL);
        timeCard.setPadding(px(12), px(10), px(12), px(10));
        timeCard.setBackground(boxBg(Main.LIGHT ? BLUE_SOFT_LIGHT : BLUE_SOFT_DARK, BLUE, 14));
        timeCard.addView(tv("HORA", 10, BLUE, true));
        final TextView timeValTv = mono("", 16, Main.TEXT, true);
        timeValTv.setPadding(0, px(3), 0, px(2));
        timeCard.addView(timeValTv);
        timeCard.addView(tv("Elegir hora", 10.5f, Main.MUTED, false));
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, -2, 1);
        tcLp.leftMargin = px(10);
        pickRow.addView(timeCard, tcLp);
        box.addView(pickRow, pickRowLp);

        final TextView previewTv = tv("", 11.5f, Main.SOFT, true);
        previewTv.setPadding(0, px(8), 0, px(8));
        box.addView(previewTv);

        final Runnable updateLabels = new Runnable() {
            public void run() {
                Date d = new Date(targetTs[0]);
                dateValTv.setText(dateFmt.format(d));
                timeValTv.setText(pickTimeFmt.format(d));
                long elSec = Math.max(0L, (System.currentTimeMillis() - targetTs[0]) / 1000L);
                long blocks = ParkiaStore.calculateBlocks(elSec, rateMin);
                double estCost = blocks * rateAmt;
                previewTv.setText("Transcurrido: " + ParkiaStore.formatClock(elSec)
                    + "  ·  Costo estimado: $" + ParkiaStore.money(estCost));
            }
        };
        updateLabels.run();

        dateCard.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                final Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(targetTs[0]);
                DatePickerDialog dpd = new DatePickerDialog(c, dlgTheme(),
                    new DatePickerDialog.OnDateSetListener() {
                        public void onDateSet(DatePicker view, int year, int month, int dayOfMonth) {
                            Calendar chosen = Calendar.getInstance();
                            chosen.setTimeInMillis(targetTs[0]);
                            chosen.set(Calendar.YEAR, year);
                            chosen.set(Calendar.MONTH, month);
                            chosen.set(Calendar.DAY_OF_MONTH, dayOfMonth);
                            long now = System.currentTimeMillis();
                            long ts = chosen.getTimeInMillis();
                            if (ts > now) {
                                ts = now;
                                toast("Ajustado a la hora actual");
                            }
                            targetTs[0] = Math.max(1000L, ts);
                            updateLabels.run();
                        }
                    },
                    cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH));
                try { dpd.getDatePicker().setMaxDate(System.currentTimeMillis()); } catch (Throwable ignored) { }
                dpd.show();
            }
        });

        timeCard.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                final Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(targetTs[0]);
                TimePickerDialog tpd = new TimePickerDialog(c, dlgTheme(),
                    new TimePickerDialog.OnTimeSetListener() {
                        public void onTimeSet(TimePicker view, int hourOfDay, int minute) {
                            Calendar chosen = Calendar.getInstance();
                            chosen.setTimeInMillis(targetTs[0]);
                            chosen.set(Calendar.HOUR_OF_DAY, hourOfDay);
                            chosen.set(Calendar.MINUTE, minute);
                            chosen.set(Calendar.SECOND, 0);
                            chosen.set(Calendar.MILLISECOND, 0);
                            long now = System.currentTimeMillis();
                            long ts = chosen.getTimeInMillis();
                            if (ts > now) {
                                ts = now;
                                toast("No puede ser mayor a la hora actual");
                            }
                            targetTs[0] = Math.max(1000L, ts);
                            updateLabels.run();
                        }
                    },
                    cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), is24h);
                tpd.show();
            }
        });

        TextView fastLbl = tv("Ajuste rápido:", 11, Main.MUTED, true);
        fastLbl.setPadding(0, px(2), 0, px(5));
        box.addView(fastLbl);

        LinearLayout adjRow1 = new LinearLayout(c);
        adjRow1.setOrientation(LinearLayout.HORIZONTAL);
        final String[] labels1 = {"−1 h", "−30 m", "−15 m", "−5 m"};
        final long[] deltas1 = {-60 * 60000L, -30 * 60000L, -15 * 60000L, -5 * 60000L};
        for (int i = 0; i < labels1.length; i++) {
            final long dl = deltas1[i];
            TextView b = pill(labels1[i], 12, Main.BTN, Main.TEXT, 0);
            b.setPadding(px(6), px(7), px(6), px(7));
            b.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    targetTs[0] = Math.max(1000L, targetTs[0] + dl);
                    updateLabels.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = px(6);
            adjRow1.addView(b, lp);
        }
        box.addView(adjRow1, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout adjRow2 = new LinearLayout(c);
        adjRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(-1, -2);
        r2Lp.topMargin = px(6);
        final String[] labels2 = {"+5 m", "+15 m", "Ahora"};
        final long[] deltas2 = {5 * 60000L, 15 * 60000L, 0L};
        for (int i = 0; i < labels2.length; i++) {
            final int idx = i;
            TextView b = pill(labels2[i], 12, Main.BTN, Main.TEXT, 0);
            b.setPadding(px(6), px(7), px(6), px(7));
            b.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    long now = System.currentTimeMillis();
                    targetTs[0] = idx == 2 ? now : Math.min(now, targetTs[0] + deltas2[idx]);
                    updateLabels.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = px(6);
            adjRow2.addView(b, lp);
        }
        box.addView(adjRow2, r2Lp);

        TextView bLbl = tv("Saldo inicial de la sesión (USD):", 12, Main.MUTED, true);
        bLbl.setPadding(0, px(12), 0, 0);
        box.addView(bLbl);
        final EditText balEt = input("Ej. 5.00", ParkiaStore.money(defBal),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.topMargin = px(4);
        box.addView(balEt, bLp);

        new TB(c, dlgTheme())
            .setTitle(editingActive ? "Modificar sesión activa" : "Iniciar sesión personalizada")
            .setView(sv)
            .setPositiveButton(editingActive ? "Guardar cambios" : "Iniciar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    double initB = parseMoney(balEt.getText().toString());
                    if (editingActive) {
                        if (initB < 0.0) { toast("Ingresa un saldo válido"); return; }
                        ParkiaStore.updateActiveSession(getContext(), targetTs[0], initB);
                        toast("Sesión actualizada");
                        notifyChanged();
                    } else {
                        if (!ParkiaStore.startCustomSession(getContext(), initB, targetTs[0])) {
                            toast("El saldo inicial debe cubrir al menos 1 bloque ($" + ParkiaStore.money(ParkiaStore.rateAmount(getContext())) + ")");
                            return;
                        }
                        toast("Sesión personalizada iniciada");
                        notifyChanged();
                    }
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    void confirmResetBalance() {
        new TB(getContext(), dlgTheme())
                .setTitle("¿Reiniciar saldo a $0.00?")
                .setMessage(
                        "Tu monedero quedará en $0.00 USD. Si hay una sesión activa, se detendrá y guardará en el historial.")
                .setPositiveButton("Sí, reiniciar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ParkiaStore.resetBalance(getContext());
                        toast("Saldo reiniciado a $0.00");
                        notifyChanged();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmResumeRecord(final ParkiaStore.Record item) {
        String msg = "Se reanudará la sesión desde su entrada original ("
                + fullFmt.format(new Date(item.startTimestamp)) + ").";
        if (ParkiaStore.isActive(getContext()))
            msg += "\n\nLa sesión activa actual se guardará primero.";
        new TB(getContext(), dlgTheme())
                .setTitle("¿Reanudar sesión?")
                .setMessage(msg)
                .setPositiveButton("Reanudar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ParkiaStore.resumeFromRecord(getContext(), item);
                        toast("Sesión reanudada");
                        notifyChanged();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmDeleteRecord(final ParkiaStore.Record item) {
        new TB(getContext(), dlgTheme())
            .setTitle("¿Eliminar registro?")
            .setMessage("Ingreso: " + fullFmt.format(new Date(item.startTimestamp))
                    + "\nSalida: " + fullFmt.format(new Date(item.endTimestamp))
                    + "\nCobro registrado: $" + ParkiaStore.money(item.costCharged) + " USD")
            .setPositiveButton("Eliminar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    ParkiaStore.deleteRecord(getContext(), item.id);
                    toast("Registro eliminado");
                    notifyChanged();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }


    void confirmResetAll() {
        new TB(getContext(), dlgTheme())
            .setTitle("¿Resetear todo?")
            .setMessage("Se borrarán todas las sesiones, todo el historial de recargas y el saldo volverá a $0.00 USD.")
            .setPositiveButton("Sí, resetear todo", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    ParkiaStore.clearAll(getContext());
                    toast("Todo reiniciado");
                    notifyChanged();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private static double parseMoney(String raw) {
        if (raw == null)
            return -1.0;
        try {
            return Double.parseDouble(raw.trim().replace(',', '.'));
        } catch (Throwable e) {
            return -1.0;
        }
    }

    private int px(float v) {
        return Math.round(v * k);
    }

    private GradientDrawable boxBg(int fill, int stroke, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(px(r));
        if (stroke != 0)
            d.setStroke(Math.max(1, px(1.2f)), stroke);
        return d;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k * Main.FONT);
        t.setTextColor(color);
        if (bold)
            t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView mono(String s, float size, int color, boolean bold) {
        TextView t = tv(s, size, color, bold);
        t.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    private TextView pill(String s, float size, int bg, int fg, int stroke) {
        TextView t = tv(s, size, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(6), px(12), px(6));
        t.setBackground(boxBg(bg, stroke, 12));
        return t;
    }

    /**
     * Botón/píldora flotante encima de cualquier tema:
     * - Activo: muestra cronómetro en vivo, costo actual y saldo restante (o
     * deuda).
     * - Libre: muestra saldo disponible y tiempo equivalente de parqueo.
     */
    static final class Pill extends LinearLayout {
        interface OnMoved {
            void onMoved(float xFrac, float yFrac);
        }

        private final float k;
        private final boolean onlyWhenActive;
        private final TextView badgeTv, mainTv, subTv;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable onTap;
        private final OnMoved onMoved;
        private final int touchSlop;
        private final long longPressMs;

        private boolean dragging;
        private boolean movedBeforeLong;
        private float downRawX, downRawY, lastRawX, lastRawY;
        private float dragStartRawX, dragStartRawY;
        private int startLeft, startTop;

        private final Runnable tick=new Runnable(){public void run(){refresh();if(ParkiaStore.isActive(getContext())&&isAttached())handler.postDelayed(this,1000L);}};

        private final Runnable longPressRun = new Runnable() {
            public void run() {
                startDrag();
            }
        };

        Pill(Context c, float scale, boolean onlyWhenActive, final Runnable onTap, final OnMoved onMoved) {
            super(c);
            this.k = scale > 0 ? scale : 1f;
            this.onlyWhenActive = onlyWhenActive;
            this.onTap = onTap;
            this.onMoved = onMoved;
            ViewConfiguration vc = ViewConfiguration.get(c);
            this.touchSlop = Math.max(px(10), vc.getScaledTouchSlop());
            this.longPressMs = Math.min(500L, Math.max(350L, ViewConfiguration.getLongPressTimeout()));

            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(px(10), px(7), px(14), px(7));
            setClickable(true);
            if (Build.VERSION.SDK_INT >= 21)
                setElevation(18f * k);

            badgeTv = new TextView(c);
            badgeTv.setText("P");
            badgeTv.setTextColor(Color.WHITE);
            badgeTv.setTypeface(Typeface.DEFAULT_BOLD);
            badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * k * Main.FONT);
            badgeTv.setGravity(Gravity.CENTER);
            addView(badgeTv, new LayoutParams(px(28), px(28)));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            col.setPadding(px(9), 0, 0, 0);

            mainTv = new TextView(c);
            mainTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13.5f * k * Main.FONT);
            mainTv.setSingleLine(true);
            col.addView(mainTv);

            subTv = new TextView(c);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 10.5f * k * Main.FONT);
            subTv.setSingleLine(true);
            col.addView(subTv);
            addView(col);

            refresh();
        }

        private int edgePad() {
            return Math.max(4, px(6));
        }

        private void startDrag() {
            ViewGroup parent = getParent() instanceof ViewGroup ? (ViewGroup) getParent() : null;
            if (parent == null || !(getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
            dragging = true;
            dragStartRawX = lastRawX;
            dragStartRawY = lastRawY;
            startLeft = getLeft();
            startTop = getTop();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.leftMargin = startLeft;
            lp.topMargin = startTop;
            lp.rightMargin = 0;
            lp.bottomMargin = 0;
            setLayoutParams(lp);
            parent.requestDisallowInterceptTouchEvent(true);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            animate().scaleX(1.06f).scaleY(1.06f).alpha(0.92f).setDuration(100L).start();
            applyBackground(true);
        }

        private void finishDrag(boolean save) {
            dragging = false;
            ViewGroup parent = getParent() instanceof ViewGroup ? (ViewGroup) getParent() : null;
            if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
            animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120L).start();
            refresh();
            if (save && onMoved != null && parent != null && getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
                int pad = edgePad();
                int availW = Math.max(0, parent.getWidth() - getWidth() - 2 * pad);
                int availH = Math.max(0, parent.getHeight() - getHeight() - 2 * pad);
                float xf = availW > 0 ? Math.max(0f, Math.min(1f, (lp.leftMargin - pad) / (float) availW)) : 0f;
                float yf = availH > 0 ? Math.max(0f, Math.min(1f, (lp.topMargin - pad) / (float) availH)) : 0f;
                onMoved.onMoved(xf, yf);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                downRawX = lastRawX = ev.getRawX();
                downRawY = lastRawY = ev.getRawY();
                dragging = false;
                movedBeforeLong = false;
                handler.removeCallbacks(longPressRun);
                handler.postDelayed(longPressRun, longPressMs);
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE) {
                lastRawX = ev.getRawX();
                lastRawY = ev.getRawY();
                if (!dragging) {
                    float dx = lastRawX - downRawX, dy = lastRawY - downRawY;
                    if (dx * dx + dy * dy > touchSlop * touchSlop) {
                        movedBeforeLong = true;
                        handler.removeCallbacks(longPressRun);
                    }
                } else {
                    ViewGroup parent = getParent() instanceof ViewGroup ? (ViewGroup) getParent() : null;
                    if (parent != null && getLayoutParams() instanceof FrameLayout.LayoutParams) {
                        int pad = edgePad();
                        int maxL = Math.max(pad, parent.getWidth() - getWidth() - pad);
                        int maxT = Math.max(pad, parent.getHeight() - getHeight() - pad);
                        int nl = Math.max(pad, Math.min(maxL, startLeft + Math.round(lastRawX - dragStartRawX)));
                        int nt = Math.max(pad, Math.min(maxT, startTop + Math.round(lastRawY - dragStartRawY)));
                        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
                        if (lp.leftMargin != nl || lp.topMargin != nt) {
                            lp.gravity = Gravity.TOP | Gravity.LEFT;
                            lp.leftMargin = nl;
                            lp.topMargin = nt;
                            lp.rightMargin = 0;
                            lp.bottomMargin = 0;
                            setLayoutParams(lp);
                        }
                    }
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressRun);
                if (dragging) {
                    finishDrag(true);
                } else if (act == MotionEvent.ACTION_UP && !movedBeforeLong) {
                    float x = ev.getX(), y = ev.getY();
                    if (x >= 0 && x <= getWidth() && y >= 0 && y <= getHeight() && onTap != null) {
                        playSoundEffect(SoundEffectConstants.CLICK);
                        onTap.run();
                    }
                }
                return true;
            }
            return super.onTouchEvent(ev);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (dragging || w <= 0 || h <= 0) return;
            if (!(getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
            final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
            if (lp.gravity != (Gravity.TOP | Gravity.LEFT)) return;
            final ViewGroup parent = getParent() instanceof ViewGroup ? (ViewGroup) getParent() : null;
            if (parent == null || parent.getWidth() <= 0 || parent.getHeight() <= 0) return;
            int pad = edgePad();
            int maxL = Math.max(pad, parent.getWidth() - w - pad);
            int maxT = Math.max(pad, parent.getHeight() - h - pad);
            final int cl = Math.max(pad, Math.min(maxL, lp.leftMargin));
            final int ct = Math.max(pad, Math.min(maxT, lp.topMargin));
            if (cl != lp.leftMargin || ct != lp.topMargin) {
                post(new Runnable() {
                    public void run() {
                        if (dragging || !(getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
                        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) getLayoutParams();
                        p.leftMargin = cl;
                        p.topMargin = ct;
                        setLayoutParams(p);
                    }
                });
            }
        }

        private int px(float v) {
            return Math.round(v * k);
        }

        private boolean isAttached() {
            return Build.VERSION.SDK_INT >= 19 ? isAttachedToWindow() : getWindowToken() != null;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            refresh();
            startTicker();
        }

        @Override
        protected void onDetachedFromWindow() {
            handler.removeCallbacks(tick);
            handler.removeCallbacks(longPressRun);
            dragging = false;
            super.onDetachedFromWindow();
        }

        void startTicker() {
            handler.removeCallbacks(tick);
            if (ParkiaStore.isActive(getContext()))
                handler.postDelayed(tick, 1000L);
        }

        void stopTicker() {
            handler.removeCallbacks(tick);
        }

        private void applyBackground(boolean moving) {
            Context c = getContext();
            boolean active = ParkiaStore.isActive(c);
            double bal = ParkiaStore.balance(c);
            double rateAmt = ParkiaStore.rateAmount(c);
            int rateMin = ParkiaStore.rateMinutes(c);
            boolean debt = ParkiaStore.isDebt(bal);
            boolean exhausted = ParkiaStore.isExhausted(bal);
            boolean low = ParkiaStore.isLowBalance(bal, rateAmt, rateMin);
            int accent = active ? (debt ? DANGER : BLUE) : (exhausted ? DANGER : low ? AMBER : GREEN);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor((Main.CARD & 0x00FFFFFF) | (Main.LIGHT ? 0xEB000000 : 0xE6000000));
            bg.setCornerRadius(px(22));
            bg.setStroke(Math.max(1, px(moving ? 2.5f : 1.5f)),
                moving ? Main.RED : (active || debt ? accent : (Main.LIGHT ? 0x26000000 : 0x30FFFFFF)));
            setBackground(bg);
        }

        void refresh() {
            Context c = getContext();
            boolean active = ParkiaStore.isActive(c);
            if (onlyWhenActive && !active) {
                setVisibility(GONE);
                return;
            }
            setVisibility(VISIBLE);

            double bal = ParkiaStore.balance(c);
            double rateAmt = ParkiaStore.rateAmount(c);
            int rateMin = ParkiaStore.rateMinutes(c);
            boolean debt = ParkiaStore.isDebt(bal);
            boolean exhausted = ParkiaStore.isExhausted(bal);
            boolean low = ParkiaStore.isLowBalance(bal, rateAmt, rateMin);

            int accent = active ? (debt ? DANGER : BLUE) : (exhausted ? DANGER : low ? AMBER : GREEN);

            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(accent);
            badgeTv.setBackground(circle);

            applyBackground(dragging);

            if (active) {
                long elapsed = ParkiaStore.elapsedSeconds(c);
                double cost = ParkiaStore.accumulatedCost(c);
                mainTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                mainTv.setTextColor(Main.TEXT);
                mainTv.setText(ParkiaStore.formatClock(elapsed) + " · $" + ParkiaStore.money(cost));
                subTv.setTextColor(debt ? DANGER : BLUE);
                subTv.setText(debt ? "Deuda -$" + ParkiaStore.money(-bal) : "Saldo $" + ParkiaStore.money(bal));
            } else {
                mainTv.setTypeface(Typeface.DEFAULT_BOLD);
                mainTv.setTextColor(exhausted ? DANGER : Main.TEXT);
                mainTv.setText("Parqueo · " + ParkiaStore.signedMoney(bal));
                subTv.setTextColor(exhausted ? DANGER : low ? AMBER : Main.MUTED);
                subTv.setText(ParkiaStore.availableTimeShort(bal, rateAmt, rateMin));
            }
        }
    }
}
