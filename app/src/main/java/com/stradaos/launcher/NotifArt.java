package com.stradaos.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lee SOLO la notificación de Open Headunit (pista + carátula de Android Auto).
 * Hay que activarlo una vez en Ajustes → Accesibilidad → "Carátula de Android Auto".
 */
public class NotifArt extends AccessibilityService {

    public interface Listener { void onAaNotification(Bitmap art, List<String> texts); }

    static Listener listener;
    static Bitmap lastArt;
    static List<String> lastTexts = new ArrayList<String>();
    static long lastAt;
    static boolean running;
    private static volatile NotifArt instance;
    private static final AtomicBoolean CLEANING = new AtomicBoolean(false);
    private static final AtomicBoolean WIFI_CONNECTING = new AtomicBoolean(false);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public interface CleanCallback { void onFinished(boolean clearedAll, int cardsClosed); }
    public interface WifiConnectCallback { void onResult(boolean clicked, String detail); }

    static boolean isReady() { return running && instance != null; }

    /*
     * Pista leída de la notificación multimedia de Open Headunit: título, artista, «mm:ss / mm:ss» y el botón
     * del medio («Pausa» = sonando). Sirve cuando el celular de Android Auto NO está emparejado por Bluetooth:
     * ahí la notificación es la única fuente de la canción.
     */
    static String lastTitle, lastArtist;
    static long lastPosMs = -1, lastDurMs = -1;
    static Boolean lastPlaying;
    static volatile String lastPkg;
    static volatile String lastSourceHint;
    private static volatile android.app.PendingIntent lastPrevIntent, lastPlayPauseIntent, lastNextIntent;

    private static final String[] PREV_KW = {"prev", "previous", "anterior", "atrás", "atras", "back", "rew", "rewind", "上一"};
    private static final String[] NEXT_KW = {"next", "siguiente", "skip", "forward", "fwd", "adelante", "下一"};

    /** Envía el botón real (PendingIntent) de la notificación de Android Auto: -1 anterior, 0 play/pausa, 1 siguiente. */
    static boolean sendAction(int which) {
        android.app.PendingIntent pi = which < 0 ? lastPrevIntent : which > 0 ? lastNextIntent : lastPlayPauseIntent;
        if (pi == null) return false;
        try {
            pi.send();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasActions() {
        return lastPrevIntent != null || lastPlayPauseIntent != null || lastNextIntent != null;
    }

    static void clearProjection(String pkg) {
        if (pkg == null || pkg.equals(lastPkg)) {
            lastPrevIntent = null;
            lastPlayPauseIntent = null;
            lastNextIntent = null;
        }
    }

    private static final java.util.regex.Pattern PROGRESS =
            java.util.regex.Pattern.compile("^(\\d{1,3}):(\\d{2})(?:\\s*/\\s*(\\d{1,3}):(\\d{2}))?$");
    private static final java.util.regex.Pattern PROGRESS_FULL =
            java.util.regex.Pattern.compile("^\\d{1,3}:\\d{2}\\s*/\\s*\\d{1,3}:\\d{2}$");
    // Textos del botón del medio en los idiomas de Open Headunit.
    private static final String[] PAUSE = {"pause", "pausa", "pausar", "pauze", "pauza", "pauză", "пауза", "pozastavit",
            "szünet", "jeda", "duraklat", "tạm dừng", "暫停", "暂停", "一時停止", "일시중지", "إيقاف مؤقت", "रोकें",
            "หยุดชั่วคราว", "პაუზა"};
    private static final String[] PLAY = {"play", "reproducir", "wiedergabe", "lecture", "riproduci", "afspelen",
            "odtwórz", "reproduzir", "redare", "воспроизвести", "відтворити", "přehrát", "lejátszás", "putar", "oynat",
            "phát", "播放", "再生", "재생", "تشغيل", "चलाएं", "เล่น", "დაკვრა"};

    /** Lo que se saca de los textos de la notificación. */
    private static class Parsed {
        String title, sub;
        final List<String> others = new ArrayList<String>();
        final List<String> buttons = new ArrayList<String>();
    }

    @Override
    protected void onServiceConnected() {
        running = true;
        instance = this;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        running = false;
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        running = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            if (e.getEventType() != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;
            String pkg = e.getPackageName() != null ? e.getPackageName().toString() : "";
            Parcelable p = e.getParcelableData();
            if (!(p instanceof Notification)) return;
            Notification n = (Notification) p;
            boolean isProj = Projection.isProjection(pkg);
            boolean hasMediaSess = false;
            try {
                if (Build.VERSION.SDK_INT >= 21 && n.extras != null) {
                    hasMediaSess = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION);
                }
            } catch (Throwable ignored) { }
            if (!isProj && !hasMediaSess) return;
            List<String> eventTexts = new ArrayList<String>();
            for (CharSequence cs : e.getText()) if (cs != null && cs.length() > 0) eventTexts.add(cs.toString());
            ingestNotification(this, pkg, n, eventTexts);
        } catch (Throwable ignored) { }
    }

    /** Procesa una notificación multimedia de cualquier app de proyección o con MediaSession. */
    static void ingestNotification(android.content.Context ctx, String pkg, Notification n) {
        ingestNotification(ctx, pkg, n, null);
    }

    static boolean looksLikeMediaNotification(Notification n) {
        if (n == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                if (n.extras != null && n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true;
                if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
            }
            String[] acts = actionTitles(n);
            int hits = 0;
            for (String a : acts) {
                if (a == null) continue;
                String low = a.trim().toLowerCase(Locale.ROOT);
                if (labelState(low) != 0 || matchesAny(low, PREV_KW) || matchesAny(low, NEXT_KW)) hits++;
            }
            return hits >= 2;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isGenericStatusTitle(String s) {
        if (s == null) return true;
        String x = s.trim().toLowerCase(Locale.ROOT);
        if (x.length() < 2) return true;
        String[] bad = {
            "android auto", "carplay", "apple carplay", "zlink", "tlink", "carlink", "autokit",
            "speedplay", "open headunit", "headunit", "conectado", "connected", "conectando",
            "connecting", "esperando", "waiting", "desconectado", "disconnected", "usb",
            "en ejecución", "running", "servicio", "service", "modo coche", "car mode"
        };
        for (String b : bad) {
            if (x.equals(b) || x.startsWith(b + " ") || x.endsWith(" " + b)) return true;
        }
        return false;
    }

    static void ingestNotification(android.content.Context ctx, String pkg, Notification n, List<String> eventTexts) {
        if (ctx == null || n == null || pkg == null || pkg.length() == 0) return;
        boolean isProj = Projection.isProjection(pkg);
        boolean hasMediaSess = false;
        try {
            if (Build.VERSION.SDK_INT >= 21 && n.extras != null) {
                hasMediaSess = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION);
            }
        } catch (Throwable ignored) { }
        boolean looksMedia = hasMediaSess || looksLikeMediaNotification(n);
        if (!isProj && !looksMedia) return;
        try {
            List<String> texts = new ArrayList<String>();
            Parsed pr = new Parsed();
            if (eventTexts != null) texts.addAll(eventTexts);
            collectStatic(ctx, pkg, n.contentView, texts, pr);
            try { collectStatic(ctx, pkg, n.bigContentView, texts, pr); } catch (Throwable ignored) { }
            if (n.tickerText != null) texts.add(n.tickerText.toString());
            readExtras(n, pr);
            Bitmap art = extractArt(ctx, pkg, n);
            String[] act = actionTitles(n);

            boolean progress = false;
            for (String t : texts) if (PROGRESS_FULL.matcher(t.trim()).matches()) progress = true;
            if (pr.sub != null && PROGRESS.matcher(pr.sub.trim()).matches()) progress = true;

            String candTitle = pr.title;
            boolean hasMediaButtons = hasMediaActionButtons(act) || hasMediaActionButtons(pr.buttons.toArray(new String[pr.buttons.size()]));
            boolean hasRealSong = candTitle != null && !isGenericStatusTitle(candTitle)
                    && (art != null || !pr.others.isEmpty() || looksMedia || progress || hasMediaButtons);

            // Ignorar notificaciones genéricas de servicio de Open Headunit ("Open Headunit", "Conectado"...)
            // para NO sobreescribir la canción real, la carátula ni los PendingIntents de los botones.
            if (candTitle != null && isGenericStatusTitle(candTitle) && !hasMediaButtons && !progress && art == null) return;
            // Descartar avisos que no son de música salvo que traigan canción real, carátula, sesión o controles multimedia
            if (art == null && !progress && !looksMedia && !hasMediaButtons && !hasRealSong) return;

            String prevTitle = lastTitle;
            if (!parseAndStore(pr, texts, act, art != null || looksMedia || hasMediaButtons)) return;
            if (looksMedia || hasMediaButtons) {
                extractActions(n);
            }
            if (art != null) {
                boolean sameSong = prevTitle != null && lastTitle != null && prevTitle.equalsIgnoreCase(lastTitle);
                if (!sameSong || lastArt == null || lastArt.isRecycled()
                        || (long) art.getWidth() * art.getHeight() >= (long) lastArt.getWidth() * lastArt.getHeight()) {
                    lastArt = art;
                }
            }
            lastTexts = texts;
            lastPkg = pkg;
            StringBuilder hintBuf = new StringBuilder(pkg);
            for (String s : texts) if (s != null) hintBuf.append(' ').append(s);
            lastSourceHint = hintBuf.toString();
            if (isProj) {
                Projection.activePkg = pkg;
                Projection.sourceLabel(pkg, lastSourceHint);
            }
            lastAt = android.os.SystemClock.elapsedRealtime();
            if (listener != null) listener.onAaNotification(art != null ? art : lastArt, texts);
        } catch (Throwable ignored) { }
    }

    private static Bitmap pickLargerArt(Bitmap cur, Bitmap cand) {
        if (cand == null || cand.isRecycled()) return cur;
        if (cur == null || cur.isRecycled()) return cand;
        return (long) cand.getWidth() * cand.getHeight() > (long) cur.getWidth() * cur.getHeight() ? cand : cur;
    }

    private static Bitmap extractArt(android.content.Context ctx, String pkg, Notification n) {
        if (n == null) return null;
        Bitmap best = null;
        // Buscar primero las fuentes de MAYOR resolución (EXTRA_LARGE_ICON_BIG / EXTRA_PICTURE) y quedarse con la más grande
        try {
            android.os.Bundle ex = Build.VERSION.SDK_INT >= 19 ? n.extras : null;
            if (ex != null) {
                for (String key : new String[]{
                        Notification.EXTRA_LARGE_ICON_BIG,
                        Notification.EXTRA_PICTURE,
                        Notification.EXTRA_LARGE_ICON
                }) {
                    Object o = ex.get(key);
                    if (o instanceof Bitmap && !((Bitmap) o).isRecycled()) best = pickLargerArt(best, (Bitmap) o);
                    else if (Build.VERSION.SDK_INT >= 23 && o instanceof android.graphics.drawable.Icon) {
                        best = pickLargerArt(best, drawableToBitmap(((android.graphics.drawable.Icon) o).loadDrawable(ctx)));
                    }
                }
            }
        } catch (Throwable ignored) { }
        try {
            if (Build.VERSION.SDK_INT >= 23 && n.getLargeIcon() != null) {
                best = pickLargerArt(best, drawableToBitmap(n.getLargeIcon().loadDrawable(ctx)));
            }
        } catch (Throwable ignored) { }
        try {
            if (n.largeIcon != null && !n.largeIcon.isRecycled()) best = pickLargerArt(best, n.largeIcon);
        } catch (Throwable ignored) { }
        // Respaldo: muchas apps de Android Auto / CarPlay ponen la carátula en un ImageView dentro de RemoteViews
        if (best == null || (best.getWidth() < 200 && best.getHeight() < 200)) {
            best = pickLargerArt(best, extractRemoteArt(ctx, pkg, n.bigContentView));
            best = pickLargerArt(best, extractRemoteArt(ctx, pkg, n.contentView));
        }
        return best;
    }

    private static android.content.Context pkgCtx(android.content.Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.equals(ctx.getPackageName())) return ctx;
        try {
            return ctx.createPackageContext(pkg, android.content.Context.CONTEXT_IGNORE_SECURITY);
        } catch (Throwable ignored) {
            return ctx;
        }
    }

    private static Bitmap extractRemoteArt(android.content.Context ctx, String pkg, RemoteViews rv) {
        if (ctx == null || rv == null) return null;
        try {
            android.content.Context use = pkgCtx(ctx, pkg);
            FrameLayout parent = new FrameLayout(use);
            View v = rv.apply(use, parent);
            Bitmap[] best = new Bitmap[1];
            int[] bestArea = new int[1];
            findLargestImage(v, best, bestArea);
            return best[0];
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void findLargestImage(View v, Bitmap[] best, int[] bestArea) {
        if (v instanceof android.widget.ImageView) {
            if (v instanceof android.widget.ImageButton) return;
            try {
                android.graphics.drawable.Drawable d = ((android.widget.ImageView) v).getDrawable();
                Bitmap b = drawableToBitmap(d);
                if (b != null && !b.isRecycled()) {
                    int w = b.getWidth(), h = b.getHeight();
                    int area = w * h;
                    // Descartar íconos pequeños de botones (<= 48px) y elegir la carátula más grande
                    if (w >= 48 && h >= 48 && area > bestArea[0]) {
                        bestArea[0] = area;
                        best[0] = b;
                    }
                }
            } catch (Throwable ignored) { }
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) findLargestImage(g.getChildAt(i), best, bestArea);
        }
    }

    private static Bitmap drawableToBitmap(android.graphics.drawable.Drawable d) {
        if (d == null) return null;
        if (d instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap b = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) return b;
        }
        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
        if (w <= 0 || h <= 0) { w = 192; h = 192; }
        w = Math.min(w, 512); h = Math.min(h, 512);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(cv);
        return bmp;
    }

    private static boolean matchesAny(String s, String[] kws) {
        for (String kw : kws) if (s.contains(kw)) return true;
        return false;
    }

    /** Extrae títulos y PendingIntents de los botones de la notificación (Anterior / Pausa-Play / Siguiente). */
    private static String[] extractActions(Notification n) {
        try {
            java.lang.reflect.Field f = Notification.class.getDeclaredField("actions");
            f.setAccessible(true);
            Object[] a = (Object[]) f.get(n);
            if (a == null || a.length == 0) return new String[0];
            String[] out = new String[a.length];
            android.app.PendingIntent[] intents = new android.app.PendingIntent[a.length];
            android.app.PendingIntent pPrev = null, pPlay = null, pNext = null;
            for (int i = 0; i < a.length; i++) {
                if (a[i] == null) continue;
                try {
                    java.lang.reflect.Field tf = a[i].getClass().getDeclaredField("title");
                    tf.setAccessible(true);
                    Object t = tf.get(a[i]);
                    out[i] = t != null ? t.toString() : null;
                } catch (Throwable ignored) { }
                try {
                    java.lang.reflect.Field pf = a[i].getClass().getDeclaredField("actionIntent");
                    pf.setAccessible(true);
                    Object pi = pf.get(a[i]);
                    if (pi instanceof android.app.PendingIntent) intents[i] = (android.app.PendingIntent) pi;
                } catch (Throwable ignored) { }
                String low = out[i] != null ? out[i].trim().toLowerCase(Locale.ROOT) : "";
                if (intents[i] != null && low.length() > 0) {
                    if (pPrev == null && matchesAny(low, PREV_KW)) pPrev = intents[i];
                    else if (pNext == null && matchesAny(low, NEXT_KW)) pNext = intents[i];
                    else if (pPlay == null && labelState(low) != 0) pPlay = intents[i];
                }
            }
            // Disposición estándar multimedia (3+ botones: Anterior, Play/Pausa, Siguiente)
            if (a.length >= 3) {
                if (pPrev == null) pPrev = intents[0];
                if (pPlay == null) pPlay = intents[1];
                if (pNext == null) pNext = intents[2];
            } else if (a.length == 2) {
                if (pPlay == null) pPlay = intents[0];
                if (pNext == null) pNext = intents[1];
            } else if (a.length == 1 && pPlay == null) {
                pPlay = intents[0];
            }
            if (pPrev != null) lastPrevIntent = pPrev;
            if (pPlay != null) lastPlayPauseIntent = pPlay;
            if (pNext != null) lastNextIntent = pNext;
            return out;
        } catch (Throwable e) {
            return new String[0];
        }
    }

    private static void collectStatic(android.content.Context ctx, String pkg, RemoteViews rv, List<String> out, Parsed pr) {
        if (rv == null || ctx == null) return;
        try {
            android.content.Context use = pkgCtx(ctx, pkg);
            FrameLayout parent = new FrameLayout(use);
            View v = rv.apply(use, parent);
            walkStatic(v, out, pr);
        } catch (Throwable ignored) { }
    }

    private static void walkStatic(View v, List<String> out, Parsed pr) {
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                String s = t.toString();
                out.add(s);
                int id = v.getId();
                if (v instanceof android.widget.Button) pr.buttons.add(s);
                else if (id == android.R.id.title) { if (pr.title == null) pr.title = s; }
                else if (id != 0 && id == sysId("time")) { /* hora del sistema */ }
                else if (v.getClass().getName().contains("DateTimeView") || v instanceof android.widget.Chronometer) { }
                else pr.others.add(s);
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walkStatic(g.getChildAt(i), out, pr);
        }
    }

    private void collect(RemoteViews rv, List<String> out, Parsed pr) {
        if (rv == null) return;
        try {
            FrameLayout parent = new FrameLayout(this);
            View v = rv.apply(this, parent);
            walk(v, out, pr);
        } catch (Throwable ignored) { }
    }

    private static int sysId(String name) {
        try { return android.content.res.Resources.getSystem().getIdentifier(name, "id", "android"); }
        catch (Throwable e) { return 0; }
    }

    private void walk(View v, List<String> out, Parsed pr) {
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                String s = t.toString();
                out.add(s);
                int id = v.getId();
                if (v instanceof android.widget.Button) pr.buttons.add(s);
                else if (id == android.R.id.title) { if (pr.title == null) pr.title = s; }
                else if (id != 0 && id == sysId("time")) { /* hora del sistema */ }
                else if (v.getClass().getName().contains("DateTimeView") || v instanceof android.widget.Chronometer) { }
                else pr.others.add(s);
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), out, pr);
        }
    }

    /** Android 4.4+: título, texto y subtexto vienen ordenados en los extras. */
    private static void readExtras(Notification n, Parsed pr) {
        try {
            android.os.Bundle b = null;
            if (android.os.Build.VERSION.SDK_INT >= 19) b = n.extras;
            else {
                java.lang.reflect.Field f = Notification.class.getDeclaredField("extras");
                f.setAccessible(true);
                b = (android.os.Bundle) f.get(n);
            }
            if (b == null) return;
            CharSequence ti = b.getCharSequence("android.title"), tx = b.getCharSequence("android.text"),
                    su = b.getCharSequence("android.subText");
            if (ti != null && ti.length() > 0) pr.title = ti.toString();
            if (tx != null && tx.length() > 0) pr.others.add(0, tx.toString());
            if (su != null && su.length() > 0) pr.sub = su.toString();
        } catch (Throwable ignored) { }
    }

    /** Títulos de los botones de la notificación (en Android 4.1–4.3 el campo existe pero está oculto). */
    private static String[] actionTitles(Notification n) {
        try {
            java.lang.reflect.Field f = Notification.class.getDeclaredField("actions");
            f.setAccessible(true);
            Object[] a = (Object[]) f.get(n);
            if (a == null) return new String[0];
            String[] out = new String[a.length];
            for (int i = 0; i < a.length; i++) {
                java.lang.reflect.Field tf = a[i].getClass().getDeclaredField("title");
                tf.setAccessible(true);
                Object t = tf.get(a[i]);
                out[i] = t != null ? t.toString() : null;
            }
            return out;
        } catch (Throwable e) {
            return new String[0];
        }
    }

    private static boolean isClock(String s) {
        String x = s.trim().toLowerCase(java.util.Locale.ROOT);
        return x.matches("^\\d{1,2}:\\d{2}(\\s*(a|p)\\.?\\s*m\\.?)?$");
    }

    private static int labelState(String s) {
        if (s == null) return 0;
        String x = s.trim().toLowerCase(java.util.Locale.ROOT);
        for (String p : PAUSE) if (x.equals(p)) return 1;
        for (String p : PLAY) if (x.equals(p)) return 2;
        return 0;
    }

    private static boolean hasMediaActionButtons(String[] acts) {
        if (acts == null) return false;
        for (String a : acts) {
            if (a == null) continue;
            String low = a.trim().toLowerCase(Locale.ROOT);
            if (labelState(low) != 0 || matchesAny(low, PREV_KW) || matchesAny(low, NEXT_KW)) return true;
        }
        return false;
    }

    private static boolean parseAndStore(Parsed pr, List<String> texts, String[] act, boolean allowGenericWithMedia) {
        String title = pr.title;
        String prog = null;
        if (pr.sub != null && PROGRESS.matcher(pr.sub.trim()).matches()) prog = pr.sub.trim();
        if (prog == null) for (String t : texts) if (PROGRESS_FULL.matcher(t.trim()).matches()) { prog = t.trim(); break; }
        if (prog == null) for (String t : pr.others) if (PROGRESS.matcher(t.trim()).matches() && !isClock(t)) { prog = t.trim(); break; }
        java.util.Set<String> labels = new java.util.HashSet<String>(pr.buttons);
        for (String a : act) if (a != null) labels.add(a);
        String artist = null;
        for (String t : pr.others) {
            String x = t.trim();
            if (x.length() == 0 || labels.contains(t) || x.equals(prog) || PROGRESS.matcher(x).matches()) continue;
            if (title == null) { title = x; continue; }
            if (x.equalsIgnoreCase(title.trim())) continue;
            artist = x;
            break;
        }
        // Nunca sobreescribir una canción real con una notificación de estado genérica ("Open Headunit" / "Conectado")
        if (title != null && isGenericStatusTitle(title) && (!allowGenericWithMedia || (artist == null && prog == null))) {
            return false;
        }
        long pos = -1, dur = -1;
        if (prog != null) {
            java.util.regex.Matcher m = PROGRESS.matcher(prog);
            if (m.matches()) {
                pos = (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000;
                if (m.group(3) != null) dur = (Long.parseLong(m.group(3)) * 60 + Long.parseLong(m.group(4))) * 1000;
            }
        }
        // El botón del medio (anterior · pausa/reproducir · siguiente).
        int st = 0;
        if (act.length >= 3) st = labelState(act[1]);
        if (st == 0) for (String a : act) if ((st = labelState(a)) != 0) break;
        if (st == 0) for (String b : pr.buttons) if ((st = labelState(b)) != 0) break;
        lastTitle = title;
        lastArtist = artist;
        lastPosMs = pos;
        lastDurMs = dur;
        lastPlaying = st == 1 ? Boolean.TRUE : st == 2 ? Boolean.FALSE : null;
        return true;
    }

    @Override
    public void onInterrupt() { }

    // ───────────────────────── Limpieza real de ventanas en Apps Recientes ─────────────────────────

    public interface DiagCallback { void onDiag(String report); }

    /**
     * Obtiene las raíces de las ventanas REALES de Apps Recientes (ignorando StradaOS y barras delgadas
     * como com.reglink.apps.systembar o la barra de estado, para no abortar antes de que abra Recientes).
     */
    private static List<AccessibilityNodeInfo> collectRecentsRoots(NotifArt svc, boolean includeSmallBars) {
        ArrayList<AccessibilityNodeInfo> appWins = new ArrayList<AccessibilityNodeInfo>();
        ArrayList<AccessibilityNodeInfo> otherWins = new ArrayList<AccessibilityNodeInfo>();
        String myPkg = svc.getPackageName();
        android.util.DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        int minW = dm != null ? (int) (dm.widthPixels * 0.40f) : 260;
        int minH = dm != null ? (int) (dm.heightPixels * 0.40f) : 200;

        if (Build.VERSION.SDK_INT >= 21) {
            try {
                List<AccessibilityWindowInfo> wins = svc.getWindows();
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        Rect wb = new Rect();
                        try { w.getBoundsInScreen(wb); } catch (Throwable ignored) { }
                        boolean isLarge = wb.width() >= minW && wb.height() >= minH;
                        if (!includeSmallBars && !isLarge) continue;
                        AccessibilityNodeInfo r = null;
                        try { r = w.getRoot(); } catch (Throwable ignored) { }
                        if (r == null) continue;
                        CharSequence p = r.getPackageName();
                        String ps = p != null ? p.toString() : "";
                        if (ps.length() > 0 && !myPkg.equals(ps)) {
                            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) appWins.add(r);
                            else otherWins.add(r);
                        } else {
                            try { r.recycle(); } catch (Throwable ignored) { }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        try {
            AccessibilityNodeInfo act = svc.getRootInActiveWindow();
            if (act != null) {
                CharSequence p = act.getPackageName();
                String ps = p != null ? p.toString() : "";
                Rect ab = new Rect();
                try { act.getBoundsInScreen(ab); } catch (Throwable ignored) { }
                boolean isLarge = (ab.width() == 0 && ab.height() == 0) || (ab.width() >= minW && ab.height() >= minH);
                if (ps.length() > 0 && !myPkg.equals(ps) && (includeSmallBars || isLarge)) {
                    appWins.add(act);
                } else {
                    try { act.recycle(); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) { }

        appWins.addAll(otherWins);
        return appWins;
    }

    private static void recycleAll(List<AccessibilityNodeInfo> list) {
        for (AccessibilityNodeInfo n : list) {
            try { if (n != null) n.recycle(); } catch (Throwable ignored) { }
        }
        list.clear();
    }

    /**
     * Abre brevemente la vista de Apps Recientes del sistema, espera a que aparezca la ventana real de Recientes
     * (ignorando barras fijas como com.reglink.apps.systembar), pulsa «Borrar todo / Limpiar» o cierra cada tarjeta
     * (con ✕, ACTION_DISMISS o gesto inteligente según orientación vertical/horizontal) y regresa al inicio.
     */
    static boolean clearRecentsAsync(final CleanCallback cb) {
        final NotifArt svc = instance;
        if (!running || svc == null) return false;
        if (!CLEANING.compareAndSet(false, true)) return true;

        UI.post(new Runnable() {
            public void run() {
                try {
                    if (Build.VERSION.SDK_INT < 16 || !svc.performGlobalAction(GLOBAL_ACTION_RECENTS)) {
                        finishClean(svc, false, 0, cb);
                        return;
                    }
                    final int[] step = {0};
                    final int[] waitEmpty = {0};
                    final int[] closed = {0};
                    final int[] swipes = {0};
                    final boolean[] scrolledUp = {false};

                    final Runnable worker = new Runnable() {
                        public void run() {
                            if (!running || instance != svc || step[0]++ >= 18) {
                                finishClean(svc, closed[0] > 0 || swipes[0] > 0, closed[0] + swipes[0], cb);
                                return;
                            }
                            List<AccessibilityNodeInfo> roots = collectRecentsRoots(svc, false);
                            if (roots.isEmpty()) {
                                // Esperar hasta ~1.2 s a que termine la animación de apertura de Recientes
                                if (waitEmpty[0]++ < 6 && closed[0] == 0 && swipes[0] == 0) {
                                    UI.postDelayed(this, 200L);
                                } else {
                                    finishClean(svc, closed[0] > 0 || swipes[0] > 0, closed[0] + swipes[0], cb);
                                }
                                return;
                            }

                            try {
                                // 1. Buscar botón de «Borrar todo / Limpiar / Basura / Escoba» visible
                                for (AccessibilityNodeInfo r : roots) {
                                    AccessibilityNodeInfo clearAll = findClearAllButton(r);
                                    if (clearAll != null) {
                                        boolean ok = clickSelfOrParent(clearAll);
                                        clearAll.recycle();
                                        if (ok) {
                                            UI.postDelayed(new Runnable() {
                                                public void run() {
                                                    finishClean(svc, true, Math.max(1, closed[0] + swipes[0]), cb);
                                                }
                                            }, 360L);
                                            return;
                                        }
                                    }
                                }

                                // 2. Buscar botón ✕ de cierre individual o tarjeta descartable (ACTION_DISMISS)
                                for (AccessibilityNodeInfo r : roots) {
                                    AccessibilityNodeInfo dismissBtn = findDismissNode(r);
                                    if (dismissBtn != null) {
                                        boolean ok = false;
                                        if ((dismissBtn.getActions() & AccessibilityNodeInfo.ACTION_DISMISS) != 0) {
                                            ok = dismissBtn.performAction(AccessibilityNodeInfo.ACTION_DISMISS);
                                        }
                                        if (!ok) ok = clickSelfOrParent(dismissBtn);
                                        dismissBtn.recycle();
                                        if (ok) {
                                            closed[0]++;
                                            UI.postDelayed(this, 220L);
                                            return;
                                        }
                                    }
                                }

                                // 3. En Android 8.1 AOSP «BORRAR TODO» suele estar arriba de la pila: subir 1 vez antes de deslizar
                                if (!scrolledUp[0]) {
                                    scrolledUp[0] = true;
                                    for (AccessibilityNodeInfo r : roots) {
                                        AccessibilityNodeInfo scroller = findScrollable(r);
                                        if (scroller != null) {
                                            boolean moved = scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                                            scroller.recycle();
                                            if (moved) {
                                                UI.postDelayed(this, 280L);
                                                return;
                                            }
                                        }
                                    }
                                }

                                // 4. Si es una tarjeta de Recientes sin botón ✕, deslizarla con gesto (derecha en pila vertical AOSP 8.1, arriba en carrusel horizontal)
                                if (Build.VERSION.SDK_INT >= 24 && swipes[0] < 8) {
                                    Rect cardRect = null;
                                    boolean verticalStack = true;
                                    for (AccessibilityNodeInfo r : roots) {
                                        cardRect = findSwipeableTaskCard(r);
                                        if (cardRect != null) {
                                            verticalStack = isVerticalRecentsStack(r);
                                            break;
                                        }
                                    }
                                    if (cardRect != null) {
                                        swipes[0]++;
                                        final Runnable self = this;
                                        if (swipeCardDismiss(svc, cardRect, verticalStack, new Runnable() {
                                            public void run() { UI.postDelayed(self, 260L); }
                                        })) {
                                            return;
                                        }
                                    }
                                }

                                finishClean(svc, closed[0] > 0 || swipes[0] > 0, closed[0] + swipes[0], cb);
                            } finally {
                                recycleAll(roots);
                            }
                        }
                    };
                    UI.postDelayed(worker, 450L);
                } catch (Throwable ignored) {
                    finishClean(svc, false, 0, cb);
                }
            }
        });
        return true;
    }

    /** Diagnóstico: abre Recientes 750 ms, lista las ventanas y botones visibles y regresa a StradaOS. */
    static boolean diagnoseRecentsAsync(final DiagCallback cb) {
        final NotifArt svc = instance;
        if (!running || svc == null) return false;
        if (!CLEANING.compareAndSet(false, true)) return true;

        UI.post(new Runnable() {
            public void run() {
                try {
                    if (Build.VERSION.SDK_INT < 16 || !svc.performGlobalAction(GLOBAL_ACTION_RECENTS)) {
                        CLEANING.set(false);
                        if (cb != null) cb.onDiag("No se pudo abrir Apps Recientes (GLOBAL_ACTION_RECENTS).");
                        return;
                    }
                    UI.postDelayed(new Runnable() {
                        public void run() {
                            StringBuilder sb = new StringBuilder();
                            List<AccessibilityNodeInfo> roots = collectRecentsRoots(svc, true);
                            sb.append("Ventanas detectadas fuera de StradaOS: ").append(roots.size()).append('\n');
                            for (int i = 0; i < roots.size(); i++) {
                                AccessibilityNodeInfo r = roots.get(i);
                                Rect rb = new Rect();
                                try { r.getBoundsInScreen(rb); } catch (Throwable ignored) { }
                                sb.append("\n[Ventana ").append(i + 1).append("] pkg=").append(r.getPackageName())
                                        .append(" (").append(rb.width()).append('x').append(rb.height()).append(")\n");
                                int[] count = {0};
                                dumpNodes(r, sb, count, 0);
                            }
                            recycleAll(roots);
                            try { svc.performGlobalAction(GLOBAL_ACTION_HOME); } catch (Throwable ignored) { }
                            CLEANING.set(false);
                            final String out = sb.toString();
                            if (cb != null) {
                                UI.postDelayed(new Runnable() {
                                    public void run() { cb.onDiag(out); }
                                }, 180L);
                            }
                        }
                    }, 750L);
                } catch (Throwable e) {
                    CLEANING.set(false);
                    if (cb != null) cb.onDiag("Error diagnóstico: " + e.getMessage());
                }
            }
        });
        return true;
    }

    private static void dumpNodes(AccessibilityNodeInfo n, StringBuilder sb, int[] count, int depth) {
        if (n == null || count[0] >= 45 || depth > 12) return;
        String id = Build.VERSION.SDK_INT >= 18 ? lower(n.getViewIdResourceName()) : "";
        String txt = n.getText() != null ? n.getText().toString().trim() : "";
        String desc = n.getContentDescription() != null ? n.getContentDescription().toString().trim() : "";
        boolean interesting = n.isClickable() || txt.length() > 0 || desc.length() > 0 || id.length() > 0
                || (n.getActions() & AccessibilityNodeInfo.ACTION_DISMISS) != 0;
        if (interesting) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            String cls = n.getClassName() != null ? n.getClassName().toString() : "";
            int dot = cls.lastIndexOf('.');
            if (dot >= 0) cls = cls.substring(dot + 1);
            sb.append("· ").append(cls);
            if (n.isClickable()) sb.append("[CLICK]");
            if ((n.getActions() & AccessibilityNodeInfo.ACTION_DISMISS) != 0) sb.append("[DISMISS]");
            if (id.length() > 0) sb.append(" id=").append(id);
            if (txt.length() > 0) sb.append(" txt=\"").append(txt).append('"');
            if (desc.length() > 0) sb.append(" desc=\"").append(desc).append('"');
            sb.append(" (").append(b.left).append(',').append(b.top).append('-').append(b.right).append(',').append(b.bottom).append(")\n");
            count[0]++;
        }
        int c = n.getChildCount();
        for (int i = 0; i < c && count[0] < 45; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            dumpNodes(ch, sb, count, depth + 1);
            ch.recycle();
        }
    }

    private static boolean swipeCardDismiss(NotifArt svc, Rect r, boolean verticalStack, final Runnable onDone) {
        if (Build.VERSION.SDK_INT < 24) return false;
        try {
            Path path = new Path();
            if (verticalStack) {
                // Pila vertical (AOSP Android 8.1 TaskStackView): deslizar tarjeta a la derecha para descartarla
                float cy = r.exactCenterY();
                float x0 = r.left + r.width() * 0.22f;
                float x1 = Math.max(r.right + 120f, r.left + r.width() * 1.15f);
                path.moveTo(x0, cy);
                path.lineTo(x1, cy);
            } else {
                // Carrusel horizontal: deslizar tarjeta hacia arriba para cerrarla
                float cx = r.exactCenterX();
                float y0 = r.top + r.height() * 0.65f;
                float y1 = Math.max(8f, r.top - r.height() * 0.55f);
                path.moveTo(cx, y0);
                path.lineTo(cx, y1);
            }
            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0L, 190L);
            GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
            return svc.dispatchGesture(gd, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) { if (onDone != null) onDone.run(); }
                @Override public void onCancelled(GestureDescription gestureDescription) { if (onDone != null) onDone.run(); }
            }, null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isVerticalRecentsStack(AccessibilityNodeInfo n) {
        if (n == null) return true;
        String cls = lower(n.getClassName());
        if (cls.contains("horizontalscrollview") || cls.contains("viewpager")) return false;
        if (cls.contains("taskstackview")) return true;
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            boolean v = isVerticalRecentsStack(ch);
            ch.recycle();
            if (!v) return false;
        }
        return true;
    }

    private static Rect findSwipeableTaskCard(AccessibilityNodeInfo root) {
        if (root == null) return null;
        String pkg = lower(root.getPackageName());
        if (!pkg.contains("systemui") && !pkg.contains("reglink") && !pkg.contains("launcher") && !pkg.contains("recents")) {
            return null;
        }
        return findCardRec(root, 0);
    }

    private static Rect findCardRec(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 10) return null;
        String id = Build.VERSION.SDK_INT >= 18 ? lower(n.getViewIdResourceName()) : "";
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        boolean plausibleSize = b.width() >= 180 && b.height() >= 140 && b.top >= 40;
        if (plausibleSize && (id.contains("task_view") || id.contains("task_thumbnail") || id.contains("recents_view_item")
                || id.contains("recent_item") || id.contains("app_thumbnail"))) {
            return b;
        }
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            Rect res = findCardRec(ch, depth + 1);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static void finishClean(final NotifArt svc, final boolean clearedAll, final int cardsClosed, final CleanCallback cb) {
        try {
            if (Build.VERSION.SDK_INT >= 16 && svc != null) {
                svc.performGlobalAction(GLOBAL_ACTION_HOME);
            }
        } catch (Throwable ignored) { }
        CLEANING.set(false);
        if (cb != null) {
            UI.postDelayed(new Runnable() {
                public void run() {
                    cb.onFinished(clearedAll, cardsClosed);
                }
            }, 160L);
        }
    }

    private static boolean clickSelfOrParent(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        int depth = 0;
        while (cur != null && depth++ < 4) {
            if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if (cur != n) cur.recycle();
                return true;
            }
            AccessibilityNodeInfo parent = cur.getParent();
            if (cur != n) cur.recycle();
            cur = parent;
        }
        if (cur != null && cur != n) cur.recycle();
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private static AccessibilityNodeInfo findClearAllButton(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (isClearAllNode(node)) return AccessibilityNodeInfo.obtain(node);
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findClearAllButton(ch);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static boolean isClearAllNode(AccessibilityNodeInfo n) {
        if (!n.isVisibleToUser()) return false;
        String txt = lower(n.getText());
        String desc = lower(n.getContentDescription());
        String id = Build.VERSION.SDK_INT >= 18 ? lower(n.getViewIdResourceName()) : "";

        String[] exactOrContains = {
            "borrar todo", "limpiar todo", "cerrar todo", "eliminar todo", "vaciar",
            "clear all", "close all", "delete all", "clean all", "dismiss all", "kill all",
            "清除全部", "全部清除", "一键清理", "清理", "清除"
        };
        for (String kw : exactOrContains) {
            if (txt.contains(kw) || desc.contains(kw)) return true;
        }
        if (txt.equals("limpiar") || txt.equals("borrar") || txt.equals("clear") || txt.equals("clean")) return true;
        if (id.contains("clear_all") || id.contains("clearall") || id.contains("clear_recents")
                || id.contains("recents_clear") || id.contains("dismiss_all") || id.contains("delete_all")
                || id.contains("clean_all") || id.contains("btn_clean") || id.contains("clear_btn")
                || id.contains("recents_clean") || id.contains("kill_all") || id.contains("trash")
                || id.contains("iv_clear") || id.contains("iv_clean") || id.contains("btn_clear")
                || id.contains("clear_memory") || id.contains("clean_btn") || id.contains("rubbish")
                || id.contains("broom") || id.contains("close_all") || id.contains("remove_all")
                || id.endsWith(":id/button")) {
            return true;
        }
        if (n.isClickable() && (desc.equals("clean") || desc.equals("clear") || desc.equals("limpiar") || desc.equals("borrar"))) return true;
        return false;
    }

    private static AccessibilityNodeInfo findDismissNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (isDismissTaskNode(node)) return AccessibilityNodeInfo.obtain(node);
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findDismissNode(ch);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static boolean isDismissTaskNode(AccessibilityNodeInfo n) {
        if (!n.isVisibleToUser()) return false;
        String id = Build.VERSION.SDK_INT >= 18 ? lower(n.getViewIdResourceName()) : "";
        String desc = lower(n.getContentDescription());
        if (id.contains("dismiss_task") || id.contains("task_view_close") || id.contains("btn_close")
                || id.contains("close_btn") || id.contains("delete_task") || id.contains("iv_close")
                || id.contains("iv_delete") || id.contains("close_app") || id.contains("recents_close")) {
            return true;
        }
        if (n.isClickable() && (desc.contains("descartar") || desc.contains("quitar")
                || desc.contains("dismiss") || desc.contains("remove ") || desc.startsWith("cerrar ")
                || desc.startsWith("close "))) {
            return true;
        }
        if ((n.getActions() & AccessibilityNodeInfo.ACTION_DISMISS) != 0) {
            return true;
        }
        return false;
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return AccessibilityNodeInfo.obtain(node);
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findScrollable(ch);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static String lower(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim().toLowerCase(Locale.US);
    }

    // ───────────────────────── Conexión Wi-Fi automática desde Ajustes Wi-Fi ─────────────────────────

    /**
     * Busca la red {@code ssid} dentro de Ajustes Wi-Fi del sistema (que el llamador acaba de abrir),
     * pulsa su fila — y el botón «Conectar» si aparece diálogo (rellenando la contraseña si se solicita) —
     * y vuelve automáticamente a StradaOS.
     */
    static boolean connectWifiInSettingsAsync(final String ssid, final String password, final WifiConnectCallback cb) {
        final NotifArt svc = instance;
        if (!running || svc == null || ssid == null || ssid.trim().length() == 0) return false;
        if (!WIFI_CONNECTING.compareAndSet(false, true)) return true;

        final String target = ssid.trim();
        final String pass = password != null ? password : "";

        UI.postDelayed(new Runnable() {
            int step = 0;
            int waitWin = 0;
            int waitScan = 0;
            int scrollsDown = 0;
            boolean scrolledBack = false;
            boolean rowClicked = false;
            boolean passFilled = false;
            int postClickTicks = 0;

            public void run() {
                if (!running || instance != svc || step++ >= 24) {
                    finishWifiConnect(svc, rowClicked, rowClicked ? "timeout_after_click" : "not_found", cb);
                    return;
                }
                List<AccessibilityNodeInfo> roots = collectWifiSettingsRoots(svc);
                if (roots.isEmpty()) {
                    if (waitWin++ < 7) {
                        UI.postDelayed(this, 350L);
                    } else {
                        finishWifiConnect(svc, false, "no_settings_window", cb);
                    }
                    return;
                }

                try {
                    if (!rowClicked) {
                        // Si ya hubiera un diálogo abierto con «Conectar», pulsarlo directo
                        AccessibilityNodeInfo preBtn = findWifiConnectButton(roots);
                        if (preBtn != null) {
                            boolean ok = clickSelfOrParent(preBtn);
                            preBtn.recycle();
                            if (ok) {
                                rowClicked = true;
                                UI.postDelayed(new Runnable() {
                                    public void run() { finishWifiConnect(svc, true, "dialog_pre", cb); }
                                }, 650L);
                                return;
                            }
                        }

                        // Buscar fila cuyo texto coincida exactamente con el SSID
                        AccessibilityNodeInfo ssidNode = findExactTextNode(roots, target);
                        if (ssidNode != null) {
                            if (hasRowConnectingState(ssidNode)) {
                                ssidNode.recycle();
                                finishWifiConnect(svc, true, "already_connecting", cb);
                                return;
                            }
                            boolean ok = clickSelfOrParent(ssidNode);
                            if (!ok && Build.VERSION.SDK_INT >= 24) {
                                ok = tapNodeCenter(svc, ssidNode);
                            }
                            ssidNode.recycle();
                            if (ok) {
                                rowClicked = true;
                                postClickTicks = 0;
                                UI.postDelayed(this, 550L);
                                return;
                            }
                        }

                        // Esperar un momento a que Ajustes termine el primer escaneo antes de desplazar la lista
                        if (waitScan++ < 3) {
                            UI.postDelayed(this, 450L);
                            return;
                        }

                        // Desplazar la lista de redes hacia abajo hasta 5 veces
                        if (scrollsDown < 5) {
                            boolean moved = false;
                            for (AccessibilityNodeInfo r : roots) {
                                AccessibilityNodeInfo sc = findScrollable(r);
                                if (sc != null) {
                                    moved = sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                                    sc.recycle();
                                    if (moved) break;
                                }
                            }
                            scrollsDown++;
                            if (moved) {
                                UI.postDelayed(this, 420L);
                                return;
                            }
                        }

                        // Volver arriba 1 vez por si el Hotspot apareció al principio tras refrescarse el escaneo
                        if (!scrolledBack) {
                            scrolledBack = true;
                            for (AccessibilityNodeInfo r : roots) {
                                AccessibilityNodeInfo sc = findScrollable(r);
                                if (sc != null) {
                                    for (int k = 0; k < 4; k++) {
                                        if (!sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) break;
                                    }
                                    sc.recycle();
                                    break;
                                }
                            }
                            UI.postDelayed(this, 500L);
                            return;
                        }

                        finishWifiConnect(svc, false, "not_found", cb);
                        return;
                    }

                    // Ya se tocó la fila del SSID: revisar si apareció diálogo de contraseña / «Conectar»
                    postClickTicks++;

                    // 1) Si apareció campo de contraseña y tenemos clave guardada, escribirla primero
                    if (!passFilled && pass.length() > 0 && Build.VERSION.SDK_INT >= 21) {
                        AccessibilityNodeInfo edit = findEditablePasswordField(roots);
                        if (edit != null) {
                            try {
                                android.os.Bundle args = new android.os.Bundle();
                                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, pass);
                                edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                                passFilled = true;
                            } catch (Throwable ignored) { }
                            edit.recycle();
                            if (passFilled) {
                                UI.postDelayed(this, 380L);
                                return;
                            }
                        }
                    }

                    // 2) Buscar botón «Conectar» / «Connect» habilitado en el diálogo
                    AccessibilityNodeInfo connBtn = findWifiConnectButton(roots);
                    if (connBtn != null) {
                        boolean ok = clickSelfOrParent(connBtn);
                        if (!ok && Build.VERSION.SDK_INT >= 24) {
                            ok = tapNodeCenter(svc, connBtn);
                        }
                        connBtn.recycle();
                        if (ok) {
                            UI.postDelayed(new Runnable() {
                                public void run() { finishWifiConnect(svc, true, "dialog", cb); }
                            }, 680L);
                            return;
                        }
                    }

                    // 3) Si no hubo diálogo, verificar si la fila ya muestra «Conectando… / Obteniendo IP… / Conectado»
                    AccessibilityNodeInfo ssidAgain = findExactTextNode(roots, target);
                    boolean activeState = false;
                    if (ssidAgain != null) {
                        activeState = hasRowConnectingState(ssidAgain);
                        ssidAgain.recycle();
                    }
                    if (activeState) {
                        UI.postDelayed(new Runnable() {
                            public void run() { finishWifiConnect(svc, true, "direct", cb); }
                        }, 450L);
                        return;
                    }

                    if (postClickTicks < 3) {
                        UI.postDelayed(this, 450L);
                        return;
                    }
                    finishWifiConnect(svc, true, "tapped", cb);
                } finally {
                    recycleAll(roots);
                }
            }
        }, 520L);
        return true;
    }

    private static List<AccessibilityNodeInfo> collectWifiSettingsRoots(NotifArt svc) {
        ArrayList<AccessibilityNodeInfo> out = new ArrayList<AccessibilityNodeInfo>();
        String myPkg = svc.getPackageName();
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                List<AccessibilityWindowInfo> wins = svc.getWindows();
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                        AccessibilityNodeInfo r = null;
                        try { r = w.getRoot(); } catch (Throwable ignored) { }
                        if (r == null) continue;
                        String ps = r.getPackageName() != null ? r.getPackageName().toString() : "";
                        if (ps.length() > 0 && !myPkg.equals(ps)
                                && !ps.contains("systembar") && !"com.android.systemui".equals(ps)) {
                            out.add(r);
                        } else {
                            try { r.recycle(); } catch (Throwable ignored) { }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        try {
            AccessibilityNodeInfo act = svc.getRootInActiveWindow();
            if (act != null) {
                String ps = act.getPackageName() != null ? act.getPackageName().toString() : "";
                if (ps.length() > 0 && !myPkg.equals(ps) && !ps.contains("systembar")) {
                    out.add(act);
                } else {
                    try { act.recycle(); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static AccessibilityNodeInfo findExactTextNode(List<AccessibilityNodeInfo> roots, String target) {
        for (AccessibilityNodeInfo r : roots) {
            AccessibilityNodeInfo hit = findExactTextNodeRec(r, target);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo findExactTextNodeRec(AccessibilityNodeInfo n, String target) {
        if (n == null) return null;
        if (n.isVisibleToUser()) {
            CharSequence t = n.getText();
            if (t != null && target.equalsIgnoreCase(t.toString().trim())) {
                // Evitar seleccionar campos editables (EditText) como fila de red
                String cls = n.getClassName() != null ? n.getClassName().toString() : "";
                if (!cls.contains("EditText")) {
                    return AccessibilityNodeInfo.obtain(n);
                }
            }
        }
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findExactTextNodeRec(ch, target);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static AccessibilityNodeInfo findWifiConnectButton(List<AccessibilityNodeInfo> roots) {
        for (AccessibilityNodeInfo r : roots) {
            AccessibilityNodeInfo hit = findWifiConnectButtonRec(r);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo findWifiConnectButtonRec(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isVisibleToUser() && n.isEnabled()) {
            String txt = lower(n.getText());
            String cls = n.getClassName() != null ? n.getClassName().toString() : "";
            boolean isBtn = cls.contains("Button") || n.isClickable();
            if (isBtn && (txt.equals("conectar") || txt.equals("connect")
                    || txt.equals("conectar ahora") || txt.equals("connect now")
                    || txt.equals("连接"))) {
                return AccessibilityNodeInfo.obtain(n);
            }
        }
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findWifiConnectButtonRec(ch);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static AccessibilityNodeInfo findEditablePasswordField(List<AccessibilityNodeInfo> roots) {
        for (AccessibilityNodeInfo r : roots) {
            AccessibilityNodeInfo hit = findEditablePasswordFieldRec(r);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo findEditablePasswordFieldRec(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isVisibleToUser() && n.isEnabled()) {
            String cls = n.getClassName() != null ? n.getClassName().toString() : "";
            if (cls.contains("EditText") || (Build.VERSION.SDK_INT >= 18 && n.isEditable())) {
                return AccessibilityNodeInfo.obtain(n);
            }
        }
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            AccessibilityNodeInfo res = findEditablePasswordFieldRec(ch);
            ch.recycle();
            if (res != null) return res;
        }
        return null;
    }

    private static boolean hasRowConnectingState(AccessibilityNodeInfo ssidNode) {
        AccessibilityNodeInfo parent = null;
        try {
            parent = ssidNode.getParent();
            if (parent == null) return false;
            return containsConnectingSummaryRec(parent, 0);
        } catch (Throwable ignored) {
            return false;
        } finally {
            try { if (parent != null) parent.recycle(); } catch (Throwable ignored) { }
        }
    }

    private static boolean containsConnectingSummaryRec(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 3) return false;
        String t = lower(n.getText());
        if (t.contains("conectando") || t.contains("connecting")
                || t.contains("obteniendo") || t.contains("obtaining")
                || t.contains("autenticando") || t.contains("authenticating")
                || t.startsWith("conectado") || t.startsWith("connected")
                || t.contains("comprobando") || t.contains("verificando")) {
            return true;
        }
        int c = n.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            if (ch == null) continue;
            boolean ok = containsConnectingSummaryRec(ch, depth + 1);
            ch.recycle();
            if (ok) return true;
        }
        return false;
    }

    private static boolean tapNodeCenter(NotifArt svc, AccessibilityNodeInfo n) {
        if (Build.VERSION.SDK_INT < 24 || svc == null || n == null) return false;
        try {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) return false;
            Path p = new Path();
            p.moveTo(r.centerX(), r.centerY());
            GestureDescription.StrokeDescription sd = new GestureDescription.StrokeDescription(p, 0L, 80L);
            return svc.dispatchGesture(new GestureDescription.Builder().addStroke(sd).build(), null, null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void finishWifiConnect(final NotifArt svc, final boolean clicked, final String detail, final WifiConnectCallback cb) {
        try {
            if (svc != null) {
                android.content.Intent back = new android.content.Intent(svc, Main.class);
                back.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                svc.startActivity(back);
            }
        } catch (Throwable ignored) {
            try {
                if (Build.VERSION.SDK_INT >= 16 && svc != null) svc.performGlobalAction(GLOBAL_ACTION_HOME);
            } catch (Throwable ignored2) { }
        }
        WIFI_CONNECTING.set(false);
        if (cb != null) {
            UI.postDelayed(new Runnable() {
                public void run() {
                    cb.onResult(clicked, detail);
                }
            }, 220L);
        }
    }
}
