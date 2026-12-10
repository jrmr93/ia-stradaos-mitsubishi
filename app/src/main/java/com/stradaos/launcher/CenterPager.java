package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/**
 * Carrusel de la tarjeta del centro (2.35, idea de Andrés sobre el PR #64): el mapa y el video en la misma tarjeta.
 * Es sin fin: deslizar a cualquier lado pasa a la otra página. Unos puntitos abajo indican cuál se ve; se desvanecen
 * a los pocos segundos y vuelven al tocar la tarjeta.
 *
 * Solo una página está activa: la que no se ve queda invisible (el mapa deja de dibujar y de pedir teselas) y Main
 * pausa el video y suelta su reproductor ({@link Listener#onPage}). Mientras se arrastra se ven las dos.
 *
 * El mapa en «Explorar» pide que el carrusel no se lleve sus arrastres (requestDisallowInterceptTouchEvent): ahí
 * deslizar mueve el mapa, no cambia de página.
 */
public class CenterPager extends FrameLayout {

    interface Listener { void onPage(int page); }

    /** Permite mantener una página (Video) con su superficie viva en segundo plano sin mostrarla ni robar toques. */
    interface KeepAlive { boolean isKeepAlive(); }

    /**
     * Sport Cockpit (2.40): en la página 0, un deslizamiento puede quedarse adentro de la página (pasar de Cabina a
     * Mapa agrandando el mapa) en vez de cambiar de página. dir: +1 = deslizar a la izquierda (siguiente), -1 = a la
     * derecha. Con una sola página el carrusel también responde, solo para esto.
     */
    interface Gate { boolean handles(int dir); void go(int dir); }

    private static final long DOTS_MS = 3500, FADE_MS = 450;

    private final float s;
    private final int slop, minFling;
    private int page;
    private Listener listener;
    private float downX, downY, dx;
    private boolean dragging, settling;
    private VelocityTracker vt;
    private Gate gate;
    /** Deslizamiento que se queda en la página (lo maneja {@link Gate}). */
    private boolean gated;
    private int gateDir, lastDir;
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG), shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long dotsUntil;
    private int keepAlivePage = -1;
    private KeepAlive keepAliveCheck;

    public CenterPager(Context c, float scale) {
        super(c);
        s = scale;
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity() * 4;
        setWillNotDraw(false);
        dotsUntil = SystemClock.uptimeMillis() + DOTS_MS;
    }

    void setListener(Listener l) { listener = l; }

    void setGate(Gate g) { gate = g; }

    void setKeepAlive(int pageIdx, KeepAlive check) {
        keepAlivePage = pageIdx;
        keepAliveCheck = check;
    }

    void refreshKeepAlive() {
        int n = getChildCount();
        if (dragging || settling) return;
        for (int i = 0; i < n; i++) {
            if (i != page) applyPageVisibility(getChildAt(i), i, false);
        }
    }

    private boolean shouldKeepAlive(int i) {
        return i == keepAlivePage && keepAliveCheck != null && keepAliveCheck.isKeepAlive();
    }

    private void applyPageVisibility(View v, int i, boolean shown) {
        if (shown) {
            v.setVisibility(VISIBLE);
            v.setAlpha(1f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            if (android.os.Build.VERSION.SDK_INT >= 21) v.setTranslationZ(0f);
        } else if (shouldKeepAlive(i)) {
            v.setVisibility(VISIBLE);
            v.setTranslationX(0f);
            v.setPivotX(0f);
            v.setPivotY(0f);
            v.setScaleX(0.02f);
            v.setScaleY(0.02f);
            v.setAlpha(0.01f);
            if (android.os.Build.VERSION.SDK_INT >= 21) v.setTranslationZ(-2f);
        } else {
            v.setVisibility(INVISIBLE);
            v.setAlpha(1f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            if (android.os.Build.VERSION.SDK_INT >= 21) v.setTranslationZ(0f);
        }
    }

    /** Sport Cockpit: los puntitos cuentan las vistas (Cabina, Mapa, Video) y no las páginas; y van más arriba. */
    private int vCount, vIndex;
    private float dotsUp = -1;
    void setVirtualDots(int count, int index) { vCount = count; vIndex = index; showDots(); }
    void setDotsBottom(float px) { dotsUp = px; invalidate(); }

    /** Hacia dónde fue el último cambio de página: +1 siguiente, -1 anterior (0 sin animación). */
    int lastDir() { return lastDir; }

    int page() { return page; }

    /** Agrega una página del tamaño de la tarjeta. */
    void addPage(View v) {
        addView(v, new LayoutParams(-1, -1));
        v.setVisibility(getChildCount() - 1 == page ? VISIBLE : INVISIBLE);
    }

    /** Muestra una página sin animación (al armar la tarjeta o desde las pruebas). */
    void setPage(int p) {
        int n = getChildCount();
        if (n == 0) return;
        page = ((p % n) + n) % n;
        lastDir = 0;
        for (int i = 0; i < n; i++) {
            View v = getChildAt(i);
            v.animate().cancel();
            v.setTranslationX(0);
            applyPageVisibility(v, i, i == page);
        }
        showDots();
        if (listener != null) listener.onPage(page);
    }

    /** Pasa a la página siguiente (+1) o a la anterior (-1) con la animación de siempre. */
    void flip(int dir) {
        if (getChildCount() < 2 || settling) return;
        dx = dir > 0 ? -1 : 1;
        layoutDrag();
        settle(true);
    }

    private void showDots() {
        dotsUntil = SystemClock.uptimeMillis() + DOTS_MS;
        invalidate();
    }

    private int other() {
        int n = getChildCount();
        return dx < 0 ? (page + 1) % n : (page - 1 + n) % n;
    }

    /** Durante el arrastre: la página actual sigue al dedo y la otra entra por el lado contrario. */
    private void layoutDrag() {
        int n = getChildCount(), w = getWidth();
        if (n < 2 || w <= 0) return;
        int o = other();
        for (int i = 0; i < n; i++) {
            View v = getChildAt(i);
            if (i == page) { applyPageVisibility(v, i, true); v.setTranslationX(dx); }
            else if (i == o) { applyPageVisibility(v, i, true); v.setTranslationX(dx + (dx < 0 ? w : -w)); }
            else applyPageVisibility(v, i, false);
        }
    }

    /** Suelta el dedo: se queda en la página o termina de pasar a la otra. */
    private void settle(boolean go) {
        final int n = getChildCount(), w = getWidth();
        if (n < 2 || w <= 0) { dragging = false; return; }
        final int o = other();
        final View cur = getChildAt(page), nxt = getChildAt(o);
        settling = true;
        long dur = 240;
        if (go) {
            final int prevPage = page;
            cur.animate().translationX(dx < 0 ? -w : w).setDuration(dur);
            nxt.animate().translationX(0).setDuration(dur).withEndAction(new Runnable() { public void run() {
                settling = false;
                cur.setTranslationX(0);
                applyPageVisibility(cur, prevPage, false);
                applyPageVisibility(nxt, o, true);
                page = o;
                lastDir = dx < 0 ? 1 : -1;
                showDots();
                if (listener != null) listener.onPage(page);
            }});
        } else {
            cur.animate().translationX(0).setDuration(dur);
            nxt.animate().translationX(dx < 0 ? w : -w).setDuration(dur).withEndAction(new Runnable() { public void run() {
                settling = false;
                nxt.setTranslationX(0);
                applyPageVisibility(nxt, o, false);
            }});
        }
        dragging = false;
    }

    private boolean active() { return getChildCount() >= 2 || (gate != null && getChildCount() == 1); }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (!active()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); dragging = false; gated = false;
                track(e, true);
                showDots();
                return settling;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                if (startDrag(e)) return true;
                break;
            default:
                break;
        }
        return false;
    }

    private boolean startDrag(MotionEvent e) {
        float ddx = e.getX() - downX, ddy = e.getY() - downY;
        if (settling || Math.abs(ddx) < slop || Math.abs(ddx) < Math.abs(ddy) * 1.3f) return false;
        int dir = ddx < 0 ? 1 : -1;
        if (gate != null && page == 0 && (getChildCount() < 2 || gate.handles(dir))) {
            gated = true;
            gateDir = dir;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        dragging = true;
        downX += ddx > 0 ? slop : -slop;    // que no salte la distancia de arranque
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    private void track(MotionEvent e, boolean reset) {
        if (vt == null || reset) { if (vt != null) vt.recycle(); vt = VelocityTracker.obtain(); }
        vt.addMovement(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!active()) return false;
        if (gated) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP) {
                gated = false;
                if (Math.abs(e.getX() - downX) > 36 * s) gate.go(gateDir);
            } else if (a == MotionEvent.ACTION_CANCEL) gated = false;
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); dragging = false; gated = false;
                track(e, true);
                showDots();
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                if (!dragging && !startDrag(e)) return true;
                if (gated) return true;
                dx = e.getX() - downX;
                if (dx == 0) dx = -0.01f;
                layoutDrag();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    float v = 0;
                    if (vt != null) { vt.addMovement(e); vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); }
                    boolean go = e.getActionMasked() == MotionEvent.ACTION_UP
                            && (Math.abs(dx) > getWidth() * 0.22f || (Math.abs(v) > minFling && Math.signum(v) == Math.signum(dx)));
                    settle(go);
                }
                if (vt != null) { vt.recycle(); vt = null; }
                return true;
            default:
                return true;
        }
    }

    @Override protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        int n = vCount > 0 ? vCount : getChildCount(), cur = vCount > 0 ? vIndex : page;
        if (n < 2) return;
        long now = SystemClock.uptimeMillis();
        float a = now < dotsUntil ? 1f : Math.max(0f, 1f - (now - dotsUntil) / (float) FADE_MS);
        if (a <= 0) return;
        float r = 3.2f * s, gap = 12 * s, y = getHeight() - (dotsUp >= 0 ? dotsUp : 8 * s);
        float x0 = getWidth() / 2f - (n - 1) * gap / 2f;
        shade.setColor(0x000000);
        shade.setAlpha(Math.round(90 * a));
        dot.setColor(0xFFFFFF);
        for (int i = 0; i < n; i++) {
            float x = x0 + i * gap;
            c.drawCircle(x, y, r + 1.4f * s, shade);
            dot.setAlpha(Math.round((i == cur ? 255 : 110) * a));
            c.drawCircle(x, y, r, dot);
        }
        removeCallbacks(redraw);
        postDelayed(redraw, now >= dotsUntil ? 32 : dotsUntil - now + 16);
    }

    private final Runnable redraw = new Runnable() { public void run() { invalidate(); } };

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(redraw);
    }
}
