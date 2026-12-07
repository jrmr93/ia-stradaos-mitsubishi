package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * Tema premium «Autopilot» (Cluster 3D OpenGL ES 2.0 estilo EV cerámico minimalista).
 *
 * Izquierda: reloj grande limpio, vehículo 3D real en OpenGL ES 2.0 (60 FPS en movimiento, 0 % detenido)
 * sobre carriles minimalistas con calles transversales/derivaciones 3D y botón lateral ADAS/Navegación.
 * Derecha: velocímetro curvo en «L» con ondas concéntricas, escala 0..180 y velocidad digital inclinada,
 * más minireproductor limpio justo debajo.
 */
final class Autopilot {
    private Autopilot() { }

    static final String ID = "autopilot";

    // ── estilos y acabados de vehículo 3D ──
    static final String[] BODY_IDS = {"sedan", "suv", "hatch", "pickup", "sport"};
    static final String[] BODY_NAMES = {"Sedán", "SUV", "Hatchback", "Pickup", "Deportivo"};
    static final String[] COLOR_IDS = {"silver", "white", "obsidian", "blue", "red", "emerald"};
    static final String[] COLOR_NAMES = {"Plata titanio", "Blanco perla", "Negro grafito", "Azul eléctrico", "Rojo carmesí", "Verde esmeralda"};

    static String body(String v) {
        if (v != null) for (String s : BODY_IDS) if (s.equals(v)) return s;
        return "suv";
    }

    static String color(String v) {
        if (v != null) for (String s : COLOR_IDS) if (s.equals(v)) return s;
        return "white";
    }

    // ── modos climáticos en la navegación 3D ──
    static final int WX_NONE = 0, WX_SUN = 1, WX_NIGHT = 2, WX_CLOUD = 3, WX_FOG = 4, WX_RAIN = 5, WX_STORM = 6, WX_SNOW = 7;
    static final String[] WX_IDS = {"auto", "sun", "rain", "storm", "cloud", "fog", "snow", "night"};
    static final String[] WX_NAMES = {"Automático (clima real)", "Soleado", "Lluvia", "Tormenta", "Nublado", "Niebla", "Nieve", "Noche despejada"};

    static int weatherMode(int wmoCode, boolean day, String override) {
        if ("sun".equals(override)) return WX_SUN;
        if ("night".equals(override)) return WX_NIGHT;
        if ("cloud".equals(override)) return WX_CLOUD;
        if ("fog".equals(override)) return WX_FOG;
        if ("rain".equals(override)) return WX_RAIN;
        if ("storm".equals(override)) return WX_STORM;
        if ("snow".equals(override)) return WX_SNOW;
        if (wmoCode < 0) return WX_NONE;
        if (wmoCode == 0) return day ? WX_SUN : WX_NIGHT;
        if (wmoCode <= 3) return WX_CLOUD;
        if (wmoCode == 45 || wmoCode == 48) return WX_FOG;
        if ((wmoCode >= 51 && wmoCode <= 67) || (wmoCode >= 80 && wmoCode <= 82)) return WX_RAIN;
        if ((wmoCode >= 71 && wmoCode <= 77) || wmoCode == 85 || wmoCode == 86) return WX_SNOW;
        if (wmoCode >= 95) return WX_STORM;
        return WX_CLOUD;
    }

    // ── colores (claro cerámico EV / oscuro grafito satinado) ──
    static int base(boolean l) { return l ? 0xFFE5E7EC : 0xFF0D1016; }
    static int glass(boolean l) { return l ? 0xCCF2F4F8 : 0xCC161A24; }
    static int glassEdge(boolean l) { return l ? 0x18000000 : 0x18FFFFFF; }
    static int pill(boolean l) { return l ? 0xE6F4F5F9 : 0xE0151922; }
    static int pillEdge(boolean l) { return l ? 0x18000000 : 0x18FFFFFF; }
    static int pillIcon(boolean l) { return l ? 0xFF2C313A : 0xFFCDD3DE; }
    static int soft(boolean l) { return l ? 0x10000000 : 0x14FFFFFF; }
    static int tile(boolean l) { return l ? 0xFFDADDE4 : 0xFF1E232E; }

    static void paint(Canvas c, float w, float h, boolean light, int accent) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h,
            light ? new int[]{0xFFECEDF1, 0xFFE3E5EB, 0xFFDBDDE4}
                : new int[]{0xFF11151E, 0xFF0C0F16, 0xFF090B10},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.28f, h * 0.18f, Math.max(1f, Math.max(w, h) * 0.55f),
            new int[]{light ? 0x44FFFFFF : Aurora.a(accent, 0.04f), 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
    }

    static int grain(boolean light) { return light ? 1 : 2; }

    // ───────────────────────── Barra superior: ◀ P R N D ▶ ─────────────────────────

    static final class GearBar extends View {
        private final float k;
        private final boolean light;
        private boolean moving;
        private int turnDir;
        private float blinkVal;
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ap = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private final RectF rf = new RectF();
        private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        private final Typeface norm = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
        private static final String[] GEARS = {"P", "R", "N", "D"};

        GearBar(Context c, float scale, boolean light) {
            super(c);
            this.k = scale;
            this.light = light;
            tp.setTextAlign(Paint.Align.CENTER);
        }

        void setState(boolean isMoving, int navTurnDir) {
            if (moving != isMoving || turnDir != navTurnDir) {
                moving = isMoving;
                turnDir = navTurnDir;
                if (turnDir == 0) blinkVal = 0f;
                invalidate();
            }
        }

        void setTurnPulse(int dir, float pulse) {
            float p = dir == 0 ? 0f : Math.max(0f, Math.min(1f, pulse));
            if (turnDir != dir || Math.abs(blinkVal - p) > 0.05f) {
                turnDir = dir;
                blinkVal = p;
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cy = h * 0.5f;
            float textSz = Math.min(h * 0.48f, 14f * k);
            tp.setTextSize(textSz);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) * 0.5f;
            float step = Math.min(w * 0.125f, 21f * k);
            float x0 = w * 0.5f - step * 1.5f;
            int activeIdx = moving ? 3 : 0;
            int activeCol = light ? 0xFF1A1E26 : 0xFFFFFFFF;
            int dimCol = light ? 0xFF9EA4AE : 0xFF454B58;

            float ax = x0 + activeIdx * step;
            float pr = Math.min(h * 0.34f, 11.5f * k);
            pillP.setColor(light ? 0x16000000 : 0x1CFFFFFF);
            rf.set(ax - pr, cy - pr, ax + pr, cy + pr);
            c.drawRoundRect(rf, pr * 0.55f, pr * 0.55f, pillP);

            for (int i = 0; i < 4; i++) {
                tp.setTypeface(i == activeIdx ? bold : norm);
                tp.setColor(i == activeIdx ? activeCol : dimCol);
                c.drawText(GEARS[i], x0 + i * step, ty, tp);
            }
            float aw = 13f * k, ah = 9.5f * k;
            float lx = x0 - step * 1.48f;
            float rx = x0 + step * 4.48f;
            drawArrow(c, lx, cy, aw, ah, true, turnDir < 0 ? (blinkVal > 0.05f ? blinkVal : 1f) : 0f);
            drawArrow(c, rx, cy, aw, ah, false, turnDir > 0 ? (blinkVal > 0.05f ? blinkVal : 1f) : 0f);
        }

        private void drawArrow(Canvas c, float cx, float cy, float w, float h, boolean left, float glow) {
            if (glow > 0.05f) {
                ap.setStyle(Paint.Style.FILL);
                ap.setColor(Aurora.a(0xFF2FE673, 0.28f * glow));
                c.drawCircle(cx, cy, w * 0.72f, ap);
            }
            ap.setStyle(Paint.Style.FILL);
            int offCol = light ? 0xFFB8BEC8 : 0xFF25352B;
            ap.setColor(glow > 0.05f ? blendColor(offCol, 0xFF2FE673, glow) : offCol);
            float hw = w * 0.5f, hh = h * 0.5f, stemH = h * 0.24f;
            arrow.reset();
            if (left) {
                arrow.moveTo(cx - hw, cy); arrow.lineTo(cx, cy - hh); arrow.lineTo(cx, cy - stemH);
                arrow.lineTo(cx + hw, cy - stemH); arrow.lineTo(cx + hw, cy + stemH);
                arrow.lineTo(cx, cy + stemH); arrow.lineTo(cx, cy + hh);
            } else {
                arrow.moveTo(cx + hw, cy); arrow.lineTo(cx, cy - hh); arrow.lineTo(cx, cy - stemH);
                arrow.lineTo(cx - hw, cy - stemH); arrow.lineTo(cx - hw, cy + stemH);
                arrow.lineTo(cx, cy + stemH); arrow.lineTo(cx, cy + hh);
            }
            arrow.close();
            c.drawPath(arrow, ap);
        }
    }

    // ───────────────────────── Testigos verticales (opcionales) ─────────────────────────

    static final class StatusRail extends View {
        private final float k;
        private final boolean light;
        private boolean parked = true, gpsOk, nightMode, obdOk, obdWarn, navOn;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        StatusRail(Context c, float scale, boolean light) {
            super(c);
            this.k = scale;
            this.light = light;
            this.nightMode = !light;
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        void setStates(boolean isParked, boolean hasGps, boolean isNight, boolean hasObd, boolean hasObdWarn, boolean isNav) {
            if (parked != isParked || gpsOk != hasGps || nightMode != isNight
                    || obdOk != hasObd || obdWarn != hasObdWarn || navOn != isNav) {
                parked = isParked; gpsOk = hasGps; nightMode = isNight;
                obdOk = hasObd; obdWarn = hasObdWarn; navOn = isNav;
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f;
            int n = 5;
            float step = Math.min(h / (n + 0.5f), 34f * k);
            float y0 = (h - step * (n - 1)) * 0.5f;
            float r = Math.min(w * 0.34f, 9.5f * k);
            int off = light ? 0xFFADB3BD : 0xFF3E444F;

            drawBrake(c, cx, y0, r, parked ? (light ? 0xFF555C68 : 0xFF9EA5B2) : off);
            drawHeadlight(c, cx, y0 + step, r, nightMode ? 0xFF2FE673 : off);
            drawGps(c, cx, y0 + step * 2, r, gpsOk ? 0xFF3A9BFF : off);
            drawRoute(c, cx, y0 + step * 3, r, navOn ? 0xFF27D6C5 : off);
            drawEngine(c, cx, y0 + step * 4, r, obdWarn ? 0xFFFF4D4F : obdOk ? 0xFFFFB22E : off);
        }

        private void drawBrake(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * k); p.setColor(col);
            c.drawCircle(cx, cy, r * 0.65f, p);
            rf.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rf, 145, 70, false, p); c.drawArc(rf, -35, 70, false, p);
            p.setStyle(Paint.Style.FILL); p.setTextSize(r * 0.95f);
            p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Typeface.DEFAULT_BOLD);
            Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText("P", cx, cy - (fm.ascent + fm.descent) * 0.5f, p);
        }

        private void drawHeadlight(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * k); p.setColor(col);
            rf.set(cx - r * 0.25f, cy - r * 0.65f, cx + r * 0.95f, cy + r * 0.65f);
            c.drawArc(rf, -90, 180, true, p);
            for (int i = -1; i <= 1; i++) {
                float yy = cy + i * r * 0.42f;
                c.drawLine(cx - r * 0.95f, yy + r * 0.14f, cx - r * 0.35f, yy, p);
            }
        }

        private void drawGps(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * k); p.setColor(col);
            c.drawCircle(cx, cy, r * 0.65f, p);
            c.drawLine(cx, cy - r, cx, cy - r * 0.55f, p); c.drawLine(cx, cy + r * 0.55f, cx, cy + r, p);
            c.drawLine(cx - r, cy, cx - r * 0.55f, cy, p); c.drawLine(cx + r * 0.55f, cy, cx + r, cy, p);
            p.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy, r * 0.24f, p);
        }

        private void drawRoute(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * k); p.setColor(col);
            c.drawLine(cx - r * 0.55f, cy + r * 0.75f, cx - r * 0.2f, cy - r * 0.75f, p);
            c.drawLine(cx + r * 0.55f, cy + r * 0.75f, cx + r * 0.2f, cy - r * 0.75f, p);
            c.drawLine(cx, cy + r * 0.55f, cx, cy + r * 0.15f, p);
            c.drawLine(cx, cy - r * 0.2f, cx, cy - r * 0.55f, p);
        }

        private void drawEngine(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * k); p.setColor(col);
            rf.set(cx - r * 0.75f, cy - r * 0.45f, cx + r * 0.75f, cy + r * 0.55f);
            c.drawRoundRect(rf, r * 0.22f, r * 0.22f, p);
            c.drawLine(cx - r * 0.35f, cy - r * 0.75f, cx + r * 0.35f, cy - r * 0.75f, p);
            c.drawLine(cx, cy - r * 0.75f, cx, cy - r * 0.45f, p);
        }
    }

    // ───────────────────────── Botón lateral circular ADAS + Señal de límite ─────────────────────────

    static final class SteerBadge extends View {
        private final float k;
        private final boolean light;
        private boolean active;
        private float angleDeg;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        SteerBadge(Context c, float scale, boolean light) {
            super(c);
            this.k = scale;
            this.light = light;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        void setActive(boolean on) {
            if (active != on) { active = on; invalidate(); }
        }

        void setAngle(float deg) {
            float d = Math.max(-36f, Math.min(36f, deg));
            if (Math.abs(angleDeg - d) > 0.7f) { angleDeg = d; invalidate(); }
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f * k;
            if (r <= 2) return;
            // Botón circular grafito/claro elegante como en el borde izquierdo de la foto
            p.setStyle(Paint.Style.FILL);
            p.setColor(light ? 0xD8474D58 : 0xD8262D3B);
            c.drawCircle(cx, cy, r, p);
            c.save();
            c.rotate(angleDeg, cx, cy);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(active ? 0xFF60B2FF : 0xFFFFFFFF);
            float ir = r * 0.54f;
            p.setStrokeWidth(2.1f * k);
            c.drawCircle(cx, cy, ir, p);
            p.setStrokeWidth(1.7f * k);
            c.drawLine(cx - ir * 0.85f, cy - ir * 0.12f, cx + ir * 0.85f, cy - ir * 0.12f, p);
            c.drawLine(cx, cy, cx, cy + ir * 0.88f, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, ir * 0.22f, p);
            c.restore();
        }
    }

    static final class LimitSign extends View {
        private final float k;
        private int limit;
        private boolean overspeed;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pulseP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);

        LimitSign(Context c, float scale) {
            super(c);
            this.k = scale;
            bg.setColor(0xFFF6F7F9);
            ring.setStyle(Paint.Style.STROKE); ring.setColor(0xFFD92626);
            pulseP.setStyle(Paint.Style.STROKE); pulseP.setColor(0x88FF3B30);
            tp.setColor(0xFF14161A); tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        }

        void setLimit(int kmhOrMph) { setLimit(kmhOrMph, false); }

        void setLimit(int kmhOrMph, boolean over) {
            if (limit != kmhOrMph || overspeed != over) {
                limit = kmhOrMph;
                overspeed = over && limit > 0;
                setVisibility(limit > 0 ? VISIBLE : INVISIBLE);
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (limit <= 0) return;
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2.5f * k;
            if (r <= 2) return;
            if (overspeed) {
                float ph = (float) (0.5 + 0.5 * Math.sin(SystemClock.uptimeMillis() * 0.008));
                pulseP.setStrokeWidth((2.5f + 2f * ph) * k);
                pulseP.setAlpha(Math.round(70 + 140 * ph));
                c.drawCircle(cx, cy, r + 1.2f * k, pulseP);
                postInvalidateDelayed(50);
            }
            c.drawCircle(cx, cy, r, bg);
            float sw = Math.max(2f * k, r * 0.17f);
            ring.setStrokeWidth(sw);
            c.drawCircle(cx, cy, r - sw * 0.5f, ring);
            String s = String.valueOf(limit);
            tp.setTextSize(r * (s.length() >= 3 ? 0.78f : 0.92f));
            Paint.FontMetrics fm = tp.getFontMetrics();
            c.drawText(s, cx, cy - (fm.ascent + fm.descent) * 0.5f, tp);
        }
    }

    // ───────────────────────── Velocímetro curvo en «L» (estilo exacto de la referencia) ─────────────────────────

    static final class ArcSpeedo extends View {
        private final float k;
        private final boolean light;
        private final int accent;
        private float tgtSpeed, dispSpeed;
        private boolean hasFix, useMph, overspeed, animating;
        private long lastMs;

        private final Paint frameP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint waveP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeHaloP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint speedTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint unitTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path outerPath = new Path();
        private final Path railPath = new Path();
        private final Path activePath = new Path();
        private final Path waveActivePath = new Path();
        private final Path[] wavePaths = new Path[5];
        private final PathMeasure[] waveMeasures = new PathMeasure[5];
        private final float[] waveLens = new float[5];
        private final PathMeasure railMeasure = new PathMeasure();
        private final Paint waveActiveP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickMarkP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tmpCorner = new Path();
        private final PathMeasure tmpMeasure = new PathMeasure();
        private final float[] tmpPos = new float[2];
        private final float[] tmpTan = new float[2];
        private Shader normalShader, normalHaloShader, overlayBgShader;
        private final Paint overlayBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float overlayAlpha;
        private float railLen, lenHoriz, lenCorner, lenVert;
        private float cachedW, cachedH;

        /** Mezcla de fondo translúcido (0 = modo normal, 1 = superpuesto sobre el mapa 3D en modo Cockpit/RPM). */
        void setOverlayBlend(float a) {
            float cl = Math.max(0f, Math.min(1f, a));
            if (Math.abs(cl - overlayAlpha) > 0.005f) {
                overlayAlpha = cl;
                invalidate();
            }
        }

        private final Runnable tick = new Runnable() {
            public void run() {
                long now = SystemClock.uptimeMillis();
                float dt = lastMs > 0 ? Math.min(0.08f, Math.max(0.005f, (now - lastMs) / 1000f)) : 0.016f;
                lastMs = now;
                dispSpeed += (tgtSpeed - dispSpeed) * Math.min(1f, dt * 9f);
                boolean more = Math.abs(tgtSpeed - dispSpeed) > 0.15f;
                if (!more) { dispSpeed = tgtSpeed; animating = false; }
                invalidate();
                if (more) {
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(this);
                    else postDelayed(this, 16);
                }
            }
        };

        ArcSpeedo(Context c, float scale, boolean light, int accent) {
            super(c);
            this.k = scale > 0 ? scale : 1f;
            this.light = light;
            this.accent = accent;
            for (int i = 0; i < wavePaths.length; i++) {
                wavePaths[i] = new Path();
                waveMeasures[i] = new PathMeasure();
            }
            waveActiveP.setStyle(Paint.Style.STROKE);
            waveActiveP.setStrokeCap(Paint.Cap.ROUND);
            waveActiveP.setStrokeJoin(Paint.Join.ROUND);

            frameP.setStyle(Paint.Style.STROKE);
            frameP.setStrokeCap(Paint.Cap.ROUND);
            frameP.setStrokeJoin(Paint.Join.ROUND);
            frameP.setColor(light ? 0x9268707D : 0x7298A4B8);

            waveP.setStyle(Paint.Style.STROKE);
            waveP.setStrokeCap(Paint.Cap.ROUND);
            waveP.setStrokeJoin(Paint.Join.ROUND);

            activeHaloP.setStyle(Paint.Style.STROKE);
            activeHaloP.setStrokeCap(Paint.Cap.ROUND);
            activeHaloP.setStrokeJoin(Paint.Join.ROUND);

            activeP.setStyle(Paint.Style.STROKE);
            activeP.setStrokeCap(Paint.Cap.ROUND);
            activeP.setStrokeJoin(Paint.Join.ROUND);

            tickTxtP.setTextAlign(Paint.Align.CENTER);
            tickTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));

            speedTxtP.setTextAlign(Paint.Align.CENTER);
            speedTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));

            unitTxtP.setTextAlign(Paint.Align.CENTER);
            unitTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            unitTxtP.setColor(light ? 0xFF6B7280 : 0xFF949DAD);
        }

        void setSpeed(float speedVal, boolean ok, boolean mph, boolean over) {
            float v = ok ? Math.max(0f, speedVal) : 0f;
            boolean changed = hasFix != ok || useMph != mph || overspeed != over || Math.abs(v - tgtSpeed) > 0.2f;
            hasFix = ok;
            useMph = mph;
            overspeed = over;
            tgtSpeed = v;
            if (!changed) return;
            if (Math.abs(tgtSpeed - dispSpeed) > 0.15f) {
                if (!animating) {
                    animating = true;
                    lastMs = SystemClock.uptimeMillis();
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(tick);
                    else postDelayed(tick, 16);
                }
            } else {
                dispSpeed = tgtSpeed;
                invalidate();
            }
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0 || h <= 0) return;
            buildGeometry(w, h);
            normalShader = new LinearGradient(w * 0.15f, h * 0.92f, w * 0.95f, h * 0.08f,
                light ? new int[]{0xFF2D3440, 0xFF217BF4, 0xFF00B8A9}
                    : new int[]{0xFF56B8FF, 0xFF2FE6A0, 0xFFE5F45A},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
            normalHaloShader = new LinearGradient(w * 0.15f, h * 0.92f, w * 0.95f, h * 0.08f,
                light ? new int[]{0x382D3440, 0x40217BF4, 0x4000B8A9}
                    : new int[]{0x4456B8FF, 0x442FE6A0, 0x44E5F45A},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
            int bgC = base(light) & 0x00FFFFFF;
            overlayBgShader = new LinearGradient(0f, 0f, w, 0f,
                new int[]{bgC, bgC | (light ? 0x99000000 : 0xA8000000), bgC | (light ? 0xE6000000 : 0xEC000000)},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
            overlayBgP.setShader(overlayBgShader);
        }

        private void buildGeometry(float w, float h) {
            cachedW = w; cachedH = h;
            float padR = Math.max(8f * k, w * 0.035f);
            float padT = Math.max(10f * k, h * 0.05f);
            float padB = Math.max(8f * k, h * 0.045f);
            float leftX = w * 0.12f;
            float rightX = w - padR;
            float topY = padT;
            float botY = h - padB;
            float cr = Math.min(w * 0.19f, h * 0.21f);
            float tr = Math.min(18f * k, w * 0.07f);

            // Marco exterior curvo en «L»
            outerPath.reset();
            outerPath.moveTo(leftX, botY);
            outerPath.lineTo(rightX - cr, botY);
            outerPath.quadTo(rightX, botY, rightX, botY - cr);
            outerPath.lineTo(rightX, topY + tr);
            outerPath.quadTo(rightX, topY, rightX - tr * 1.4f, topY);
            outerPath.lineTo(rightX - w * 0.22f, topY);

            // Riel activo dividido en 3 tramos exactos:
            //   1) Horizontal abajo: 0 → 50 km/h (0 → 30 mph)
            //   2) Curva inferior-derecha: 50 → 60 km/h (30 → 40 mph)
            //   3) Vertical derecha: 60 → 180 km/h (40 → 120 mph)
            float off0 = 2.5f * k;
            float startX0 = leftX + w * 0.14f;
            float endX50 = rightX - cr;
            float startY60 = botY - cr;
            float endY180 = topY + Math.max(tr + 14f * k, h * 0.13f);

            railPath.reset();
            railPath.moveTo(startX0, botY - off0);
            railPath.lineTo(endX50, botY - off0);
            railPath.quadTo(rightX - off0, botY - off0, rightX - off0, startY60);
            railPath.lineTo(rightX - off0, endY180);
            railMeasure.setPath(railPath, false);
            railLen = railMeasure.getLength();

            lenHoriz = Math.max(1f, endX50 - startX0);
            tmpCorner.reset();
            tmpCorner.moveTo(endX50, botY - off0);
            tmpCorner.quadTo(rightX - off0, botY - off0, rightX - off0, startY60);
            tmpMeasure.setPath(tmpCorner, false);
            lenCorner = Math.max(1f, tmpMeasure.getLength());
            lenVert = Math.max(1f, railLen - lenHoriz - lenCorner);

            // 5 líneas concéntricas finas dentro de la esquina inferior-derecha (se pintan progresivamente con más velocidad)
            float step = Math.max(4.5f * k, Math.min(w, h) * 0.024f);
            for (int i = 0; i < wavePaths.length; i++) {
                float d = (i + 1) * step;
                float rIn = Math.max(8f * k, cr - d * 0.85f);
                Path wp = wavePaths[i];
                wp.reset();
                float startX = startX0 + i * 5f * k;
                float endY = endY180 + i * 10f * k;
                wp.moveTo(startX, botY - d);
                wp.lineTo(rightX - d - rIn, botY - d);
                wp.quadTo(rightX - d, botY - d, rightX - d, botY - d - rIn);
                wp.lineTo(rightX - d, Math.min(botY - d - rIn, endY));
                waveMeasures[i].setPath(wp, false);
                waveLens[i] = waveMeasures[i].getLength();
            }
        }

        /** Convierte una velocidad exacta a su distancia exacta en píxeles sobre railPath (0..50 horiz, 50..60 curva, 60..150 vert). */
        private float speedToDist(float sp, boolean mph) {
            float v = Math.max(0f, sp);
            if (mph) {
                if (v <= 30f) return (v / 30f) * lenHoriz;
                if (v <= 40f) return lenHoriz + ((v - 30f) / 10f) * lenCorner;
                return lenHoriz + lenCorner + (Math.min(100f, v) - 40f) / 60f * lenVert;
            }
            if (v <= 50f) return (v / 50f) * lenHoriz;
            if (v <= 60f) return lenHoriz + ((v - 50f) / 10f) * lenCorner;
            return lenHoriz + lenCorner + (Math.min(150f, v) - 60f) / 90f * lenVert;
        }

        /** Color dinámico de velocidad: azul a baja velocidad -> naranja -> rojo intenso a alta velocidad. */
        private int speedColor(float frac) {
            float f = Math.max(0f, Math.min(1f, frac));
            int blue0 = light ? 0xFF1A73E8 : 0xFF2B8CFF;
            int blue1 = light ? 0xFF0099FF : 0xFF38BDF8;
            int amber = light ? 0xFFF5820B : 0xFFFFA51F;
            int orangeRed = 0xFFFF4D1C;
            int red = 0xFFE61E25;
            if (f < 0.28f) return blendColor(blue0, blue1, f / 0.28f);
            if (f < 0.56f) return blendColor(blue1, amber, (f - 0.28f) / 0.28f);
            if (f < 0.78f) return blendColor(amber, orangeRed, (f - 0.56f) / 0.22f);
            return blendColor(orangeRed, red, (f - 0.78f) / 0.22f);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            // Viñeta atmosférica suave al superponerse sobre la navegación 3D en modo RPM Dual Cockpit
            if (overlayAlpha > 0.01f && overlayBgShader != null) {
                overlayBgP.setAlpha(Math.round(255f * overlayAlpha));
                c.drawRect(0f, 0f, w, h, overlayBgP);
            }

            // 1. Fondo sutil de las 5 líneas concéntricas
            waveP.setStrokeWidth(1.05f * k);
            for (int i = 0; i < wavePaths.length; i++) {
                int alpha = Math.round((light ? 44 : 36) * (1f - i * 0.16f));
                waveP.setColor((light ? 0x006B7280 : 0x0098A4B8) | (alpha << 24));
                c.drawPath(wavePaths[i], waveP);
            }

            frameP.setStrokeWidth(1.65f * k);
            c.drawPath(outerPath, frameP);

            float activeDist = hasFix ? speedToDist(dispSpeed, useMph) : 0f;
            float maxSp = useMph ? 100f : 150f;
            float spFrac = hasFix ? Math.min(1f, Math.max(0f, dispSpeed / maxSp)) : 0f;
            float railFrac = railLen > 1f ? Math.min(1f, activeDist / railLen) : 0f;
            int dynCol = speedColor(spFrac);

            // 2. Pintado progresivo de líneas interiores: a baja velocidad solo 1 línea (azul) y al subir velocidad más líneas hacia rojo
            if (hasFix && dispSpeed > 0.5f) {
                waveActiveP.setShader(null);
                // Umbrales escalonados: en km/h → línea 1 desde 25, línea 2 desde 50, línea 3 desde 75, línea 4 desde 100, línea 5 desde 125
                float stepSp = maxSp / 6f;
                for (int i = 0; i < wavePaths.length; i++) {
                    float thresh = stepSp * (i + 1);
                    if (dispSpeed <= thresh || waveLens[i] <= 1f) continue;
                    // Avanza suavemente acompañando la punta de la línea principal
                    float appear = Math.min(1f, (dispSpeed - thresh) / (stepSp * 0.85f));
                    float segLen = waveLens[i] * Math.min(1f, railFrac * (0.98f - i * 0.04f)) * appear;
                    if (segLen > 1f) {
                        waveActivePath.reset();
                        waveMeasures[i].getSegment(0f, segLen, waveActivePath, true);
                        int wCol = blendColor(speedColor(Math.max(0f, spFrac - (i + 1) * 0.05f)), dynCol, 0.72f);
                        waveActiveP.setColor(wCol);
                        waveActiveP.setStrokeWidth((2.4f - i * 0.24f) * k);
                        waveActiveP.setAlpha(Math.round((220 - i * 24) * appear));
                        c.drawPath(waveActivePath, waveActiveP);
                    }
                }
            }

            // 3. Línea principal de velocidad (siempre la 1.ª en pintarse, calibrada 1:1 con la escala, transición azul -> rojo)
            if (activeDist > 1f && railLen > 1f) {
                activePath.reset();
                railMeasure.getSegment(0f, Math.min(railLen, activeDist), activePath, true);
                activeHaloP.setShader(null);
                activeHaloP.setColor((dynCol & 0x00FFFFFF) | 0x4C000000);
                activeP.setShader(null);
                activeP.setColor(dynCol);
                activeHaloP.setStrokeWidth(9.2f * k);
                c.drawPath(activePath, activeHaloP);
                activeP.setStrokeWidth(3.9f * k);
                c.drawPath(activePath, activeP);

                // Punta luminosa exactamente sobre la velocidad real en la escala
                railMeasure.getPosTan(Math.min(railLen, activeDist), tmpPos, null);
                tipP.setStyle(Paint.Style.FILL);
                tipP.setColor(dynCol);
                c.drawCircle(tmpPos[0], tmpPos[1], 4.4f * k, tipP);
            }

            // Escala calibrada 1:1 hasta 150: horizontal 0·25·50 | vertical 60·90·120·150 (o 0..100 mph)
            int[] ticks = useMph ? new int[]{0, 15, 30, 40, 60, 80, 100} : new int[]{0, 25, 50, 60, 90, 120, 150};
            float tickSz = Math.max(11f * k, Math.min(14.5f * k, h * 0.050f));
            tickTxtP.setTextSize(tickSz);
            Paint.FontMetrics tfm = tickTxtP.getFontMetrics();
            float tBaseOff = -(tfm.ascent + tfm.descent) * 0.5f;
            float tickIn = 6.5f * k;
            float lblOff = Math.max(21f * k, Math.min(w, h) * 0.098f);
            int activeCol = light ? 0xFF1A1E26 : 0xFFFFFFFF;
            int mutedCol = light ? 0xFF666D7A : 0xFF7B8598;
            tickMarkP.setStyle(Paint.Style.STROKE);
            tickMarkP.setStrokeCap(Paint.Cap.ROUND);
            tickMarkP.setStrokeWidth(1.6f * k);
            for (int i = 0; i < ticks.length; i++) {
                float d = Math.min(railLen, speedToDist(ticks[i], useMph));
                railMeasure.getPosTan(d, tmpPos, tmpTan);
                float nx = tmpTan[1], ny = -tmpTan[0];
                boolean reached = hasFix && dispSpeed >= ticks[i] - 0.5f && (ticks[i] > 0 || dispSpeed < 2f);
                tickMarkP.setColor(reached ? dynCol : (light ? 0x606B7280 : 0x5598A4B8));
                c.drawLine(tmpPos[0], tmpPos[1], tmpPos[0] + nx * tickIn, tmpPos[1] + ny * tickIn, tickMarkP);
                tickTxtP.setColor(reached ? activeCol : mutedCol);
                c.drawText(String.valueOf(ticks[i]), tmpPos[0] + nx * lblOff, tmpPos[1] + ny * lblOff + tBaseOff, tickTxtP);
            }

            // Velocidad actual grande y centrada
            String spStr = hasFix ? String.valueOf(Math.round(dispSpeed)) : "0";
            float centerX = w * 0.41f;
            float maxNumW = spStr.length() >= 3 ? w * 0.34f : w * 0.42f;
            float speedSz = Math.max(64f * k, Math.min(142f * k, Math.min(h * 0.50f, maxNumW)));
            speedTxtP.setTextSize(speedSz);
            speedTxtP.setColor(light ? 0xFF1C2028 : 0xFFF4F6FA);
            float spY = h * 0.53f;
            c.drawText(spStr, centerX, spY, speedTxtP);

            unitTxtP.setTextSize(Math.max(13f * k, Math.min(19f * k, h * 0.068f)));
            c.drawText(useMph ? "mph" : "km/h", centerX, spY + speedSz * 0.27f, unitTxtP);
        }
    }

    // ───────────────────────── Cuentarrevoluciones curvo en «L» invertida (espejo simétrico de ArcSpeedo para OBD2) ─────────────────────────

    static final class ArcRpm extends View {
        private static final float MAX_RPM = 8000f;
        private final float k;
        private final boolean light;
        private float tgtRpm, dispRpm;
        private boolean hasRpm, obdLive, animating;
        private long lastMs;

        private final Paint frameP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint waveP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeHaloP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint waveActiveP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickMarkP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rpmTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint unitTxtP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint overlayBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint redlineP = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path outerPath = new Path();
        private final Path railPath = new Path();
        private final Path activePath = new Path();
        private final Path waveActivePath = new Path();
        private final Path redlinePath = new Path();
        private final Path[] wavePaths = new Path[5];
        private final PathMeasure[] waveMeasures = new PathMeasure[5];
        private final float[] waveLens = new float[5];
        private final PathMeasure railMeasure = new PathMeasure();
        private final Path tmpCorner = new Path();
        private final PathMeasure tmpMeasure = new PathMeasure();
        private final float[] tmpPos = new float[2];
        private final float[] tmpTan = new float[2];
        private Shader overlayBgShader;
        private float overlayAlpha = 1f;
        private float railLen, lenHoriz, lenCorner, lenVert;

        private final Runnable tick = new Runnable() {
            public void run() {
                long now = SystemClock.uptimeMillis();
                float dt = lastMs > 0 ? Math.min(0.08f, Math.max(0.005f, (now - lastMs) / 1000f)) : 0.016f;
                lastMs = now;
                dispRpm += (tgtRpm - dispRpm) * Math.min(1f, dt * 11f);
                boolean more = Math.abs(tgtRpm - dispRpm) > 12f;
                if (!more) { dispRpm = tgtRpm; animating = false; }
                invalidate();
                if (more) {
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(this);
                    else postDelayed(this, 16);
                }
            }
        };

        ArcRpm(Context c, float scale, boolean light) {
            super(c);
            this.k = scale > 0 ? scale : 1f;
            this.light = light;
            for (int i = 0; i < wavePaths.length; i++) {
                wavePaths[i] = new Path();
                waveMeasures[i] = new PathMeasure();
            }
            for (Paint p : new Paint[]{frameP, waveP, activeHaloP, activeP, waveActiveP, redlineP}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
            }
            frameP.setColor(light ? 0x9268707D : 0x7298A4B8);
            redlineP.setColor(0x88E61E25);

            tickTxtP.setTextAlign(Paint.Align.CENTER);
            tickTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));

            rpmTxtP.setTextAlign(Paint.Align.CENTER);
            rpmTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));

            unitTxtP.setTextAlign(Paint.Align.CENTER);
            unitTxtP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            unitTxtP.setColor(light ? 0xFF6B7280 : 0xFF949DAD);
        }

        void setOverlayBlend(float a) {
            float cl = Math.max(0f, Math.min(1f, a));
            if (Math.abs(cl - overlayAlpha) > 0.005f) {
                overlayAlpha = cl;
                invalidate();
            }
        }

        void setRpm(float rpmVal, boolean live) {
            boolean ok = !Float.isNaN(rpmVal) && rpmVal >= 0f;
            float v = ok ? Math.min(MAX_RPM, Math.max(0f, rpmVal)) : 0f;
            boolean changed = hasRpm != ok || obdLive != live || Math.abs(v - tgtRpm) > 15f;
            hasRpm = ok;
            obdLive = live;
            tgtRpm = v;
            if (!changed) return;
            if (Math.abs(tgtRpm - dispRpm) > 15f) {
                if (!animating) {
                    animating = true;
                    lastMs = SystemClock.uptimeMillis();
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(tick);
                    else postDelayed(tick, 16);
                }
            } else {
                dispRpm = tgtRpm;
                invalidate();
            }
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0 || h <= 0) return;
            buildGeometry(w, h);
            int bgC = base(light) & 0x00FFFFFF;
            overlayBgShader = new LinearGradient(0f, 0f, w, 0f,
                new int[]{bgC | (light ? 0xE6000000 : 0xEC000000), bgC | (light ? 0x99000000 : 0xA8000000), bgC},
                new float[]{0f, 0.64f, 1f}, Shader.TileMode.CLAMP);
            overlayBgP.setShader(overlayBgShader);
        }

        private void buildGeometry(float w, float h) {
            float padL = Math.max(8f * k, w * 0.035f);
            float padT = Math.max(10f * k, h * 0.05f);
            float padB = Math.max(8f * k, h * 0.045f);
            float rightX = w * 0.88f;
            float leftX = padL;
            float topY = padT;
            float botY = h - padB;
            float cr = Math.min(w * 0.22f, h * 0.21f);
            float tr = Math.min(18f * k, w * 0.08f);

            // Marco exterior curvo en «L» espejada hacia la izquierda
            outerPath.reset();
            outerPath.moveTo(rightX, botY);
            outerPath.lineTo(leftX + cr, botY);
            outerPath.quadTo(leftX, botY, leftX, botY - cr);
            outerPath.lineTo(leftX, topY + tr);
            outerPath.quadTo(leftX, topY, leftX + tr * 1.4f, topY);
            outerPath.lineTo(leftX + w * 0.24f, topY);

            // Riel activo calibrado 1:1:
            //   1) Horizontal abajo: 0 → 2000 RPM (0..2)
            //   2) Curva inferior-izquierda: 2000 → 3000 RPM (2..3)
            //   3) Vertical izquierda: 3000 → 8000 RPM (3..8)
            float off0 = 2.5f * k;
            float startX0 = rightX - w * 0.14f;
            float endX2 = leftX + cr;
            float startY3 = botY - cr;
            float endY8 = topY + Math.max(tr + 14f * k, h * 0.13f);

            railPath.reset();
            railPath.moveTo(startX0, botY - off0);
            railPath.lineTo(endX2, botY - off0);
            railPath.quadTo(leftX + off0, botY - off0, leftX + off0, startY3);
            railPath.lineTo(leftX + off0, endY8);
            railMeasure.setPath(railPath, false);
            railLen = railMeasure.getLength();

            lenHoriz = Math.max(1f, startX0 - endX2);
            tmpCorner.reset();
            tmpCorner.moveTo(endX2, botY - off0);
            tmpCorner.quadTo(leftX + off0, botY - off0, leftX + off0, startY3);
            tmpMeasure.setPath(tmpCorner, false);
            lenCorner = Math.max(1f, tmpMeasure.getLength());
            lenVert = Math.max(1f, railLen - lenHoriz - lenCorner);

            // Zona roja sutil (6500 → 8000 RPM) en el tramo superior izquierdo
            redlinePath.reset();
            if (railLen > 1f) {
                railMeasure.getSegment(rpmToDist(6500f), railLen, redlinePath, true);
            }

            // 5 líneas concéntricas interiores espejadas (se pintan progresivamente con más RPM)
            float step = Math.max(4.5f * k, Math.min(w, h) * 0.024f);
            for (int i = 0; i < wavePaths.length; i++) {
                float d = (i + 1) * step;
                float rIn = Math.max(8f * k, cr - d * 0.85f);
                Path wp = wavePaths[i];
                wp.reset();
                float startX = startX0 - i * 5f * k;
                float endY = endY8 + i * 10f * k;
                wp.moveTo(startX, botY - d);
                wp.lineTo(leftX + d + rIn, botY - d);
                wp.quadTo(leftX + d, botY - d, leftX + d, botY - d - rIn);
                wp.lineTo(leftX + d, Math.min(botY - d - rIn, endY));
                waveMeasures[i].setPath(wp, false);
                waveLens[i] = waveMeasures[i].getLength();
            }
        }

        private float rpmToDist(float rpm) {
            float v = Math.max(0f, Math.min(MAX_RPM, rpm));
            if (v <= 2000f) return (v / 2000f) * lenHoriz;
            if (v <= 3000f) return lenHoriz + ((v - 2000f) / 1000f) * lenCorner;
            return lenHoriz + lenCorner + ((v - 3000f) / 5000f) * lenVert;
        }

        private int rpmColor(float frac) {
            float f = Math.max(0f, Math.min(1f, frac));
            int blue0 = light ? 0xFF1A73E8 : 0xFF2B8CFF;
            int blue1 = light ? 0xFF0099FF : 0xFF38BDF8;
            int amber = light ? 0xFFF5820B : 0xFFFFA51F;
            int orangeRed = 0xFFFF4D1C;
            int red = 0xFFE61E25;
            if (f < 0.28f) return blendColor(blue0, blue1, f / 0.28f);
            if (f < 0.56f) return blendColor(blue1, amber, (f - 0.28f) / 0.28f);
            if (f < 0.78f) return blendColor(amber, orangeRed, (f - 0.56f) / 0.22f);
            return blendColor(orangeRed, red, (f - 0.78f) / 0.22f);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            // Viñeta atmosférica translúcida hacia el borde izquierdo
            if (overlayAlpha > 0.01f && overlayBgShader != null) {
                overlayBgP.setAlpha(Math.round(255f * overlayAlpha));
                c.drawRect(0f, 0f, w, h, overlayBgP);
            }

            // 1. Fondo de las 5 líneas concéntricas
            waveP.setStrokeWidth(1.05f * k);
            for (int i = 0; i < wavePaths.length; i++) {
                int alpha = Math.round((light ? 44 : 36) * (1f - i * 0.16f));
                waveP.setColor((light ? 0x006B7280 : 0x0098A4B8) | (alpha << 24));
                c.drawPath(wavePaths[i], waveP);
            }

            frameP.setStrokeWidth(1.65f * k);
            c.drawPath(outerPath, frameP);

            redlineP.setStrokeWidth(2.2f * k);
            c.drawPath(redlinePath, redlineP);

            float activeDist = hasRpm ? rpmToDist(dispRpm) : 0f;
            float rpmFrac = hasRpm ? Math.min(1f, Math.max(0f, dispRpm / MAX_RPM)) : 0f;
            float railFrac = railLen > 1f ? Math.min(1f, activeDist / railLen) : 0f;
            int dynCol = rpmColor(rpmFrac);

            // 2. Líneas interiores progresivas (azul a baja RPM -> naranja -> rojo en zona alta)
            if (hasRpm && dispRpm > 50f) {
                float stepRpm = MAX_RPM / 6f;
                for (int i = 0; i < wavePaths.length; i++) {
                    float thresh = stepRpm * (i + 1);
                    if (dispRpm <= thresh || waveLens[i] <= 1f) continue;
                    float appear = Math.min(1f, (dispRpm - thresh) / (stepRpm * 0.85f));
                    float segLen = waveLens[i] * Math.min(1f, railFrac * (0.98f - i * 0.04f)) * appear;
                    if (segLen > 1f) {
                        waveActivePath.reset();
                        waveMeasures[i].getSegment(0f, segLen, waveActivePath, true);
                        int wCol = blendColor(rpmColor(Math.max(0f, rpmFrac - (i + 1) * 0.05f)), dynCol, 0.72f);
                        waveActiveP.setColor(wCol);
                        waveActiveP.setStrokeWidth((2.4f - i * 0.24f) * k);
                        waveActiveP.setAlpha(Math.round((220 - i * 24) * appear));
                        c.drawPath(waveActivePath, waveActiveP);
                    }
                }
            }

            // 3. Línea principal de RPM + halo + punta luminosa
            if (activeDist > 1f && railLen > 1f) {
                activePath.reset();
                railMeasure.getSegment(0f, Math.min(railLen, activeDist), activePath, true);
                activeHaloP.setColor((dynCol & 0x00FFFFFF) | 0x4C000000);
                activeP.setColor(dynCol);
                activeHaloP.setStrokeWidth(9.2f * k);
                c.drawPath(activePath, activeHaloP);
                activeP.setStrokeWidth(3.9f * k);
                c.drawPath(activePath, activeP);

                railMeasure.getPosTan(Math.min(railLen, activeDist), tmpPos, null);
                tipP.setStyle(Paint.Style.FILL);
                tipP.setColor(dynCol);
                c.drawCircle(tmpPos[0], tmpPos[1], 4.4f * k, tipP);
            }

            // Escala calibrada 1:1 (x1000 RPM): 0·1·2 abajo | 3·4·5·6·7·8 vertical izquierda
            int[] ticks = {0, 1, 2, 3, 4, 5, 6, 7, 8};
            float tickSz = Math.max(10.5f * k, Math.min(14f * k, h * 0.046f));
            tickTxtP.setTextSize(tickSz);
            Paint.FontMetrics tfm = tickTxtP.getFontMetrics();
            float tBaseOff = -(tfm.ascent + tfm.descent) * 0.5f;
            float tickIn = 6.5f * k;
            float lblOff = Math.max(20f * k, Math.min(w, h) * 0.095f);
            int activeCol = light ? 0xFF1A1E26 : 0xFFFFFFFF;
            int mutedCol = light ? 0xFF666D7A : 0xFF7B8598;
            tickMarkP.setStyle(Paint.Style.STROKE);
            tickMarkP.setStrokeCap(Paint.Cap.ROUND);
            tickMarkP.setStrokeWidth(1.6f * k);
            for (int i = 0; i < ticks.length; i++) {
                float rpmVal = ticks[i] * 1000f;
                float d = Math.min(railLen, rpmToDist(rpmVal));
                railMeasure.getPosTan(d, tmpPos, tmpTan);
                // Normal hacia el interior del arco espejado (-tanY, +tanX)
                float nx = -tmpTan[1], ny = tmpTan[0];
                boolean reached = hasRpm && dispRpm >= rpmVal - 40f && (ticks[i] > 0 || dispRpm < 100f);
                boolean isRedZone = ticks[i] >= 7;
                tickMarkP.setColor(reached ? dynCol : (isRedZone ? 0xB0E61E25 : (light ? 0x606B7280 : 0x5598A4B8)));
                c.drawLine(tmpPos[0], tmpPos[1], tmpPos[0] + nx * tickIn, tmpPos[1] + ny * tickIn, tickMarkP);
                tickTxtP.setColor(isRedZone ? (reached ? 0xFFE61E25 : 0xB8E61E25) : (reached ? activeCol : mutedCol));
                c.drawText(String.valueOf(ticks[i]), tmpPos[0] + nx * lblOff, tmpPos[1] + ny * lblOff + tBaseOff, tickTxtP);
            }

            // Lectura digital central de RPM (OBD2)
            String rpmStr = hasRpm ? String.valueOf(Math.round(dispRpm)) : (obdLive ? "0" : "--");
            float centerX = w * 0.60f;
            float maxNumW = rpmStr.length() >= 4 ? w * 0.44f : w * 0.46f;
            float numSz = Math.max(38f * k, Math.min(82f * k, Math.min(h * 0.29f, maxNumW * (rpmStr.length() >= 4 ? 0.56f : 0.78f))));
            rpmTxtP.setTextSize(numSz);
            rpmTxtP.setColor(hasRpm && dispRpm >= 6500f ? 0xFFE61E25 : (light ? 0xFF1C2028 : 0xFFF4F6FA));
            float spY = h * 0.52f;
            c.drawText(rpmStr, centerX, spY, rpmTxtP);

            unitTxtP.setTextSize(Math.max(11.5f * k, Math.min(16f * k, h * 0.056f)));
            c.drawText(hasRpm || obdLive ? "RPM · x1000" : "RPM · OBD2", centerX, spY + numSz * 0.34f, unitTxtP);
        }
    }

    // ───────────────────────── Barra horizontal animada de potencia / regeneración ─────────────────────────

    static final class PowerBar extends View {
        private final float k;
        private final boolean light;
        private float tgtFrac, dispFrac, tgtRegen, dispRegen;
        private boolean alert, animating;
        private long lastMs;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        private final Runnable tick = new Runnable() {
            public void run() {
                long now = SystemClock.uptimeMillis();
                float dt = lastMs > 0 ? Math.min(0.08f, Math.max(0.005f, (now - lastMs) / 1000f)) : 0.016f;
                lastMs = now;
                float a = Math.min(1f, dt * 10f);
                dispFrac += (tgtFrac - dispFrac) * a;
                dispRegen += (tgtRegen - dispRegen) * a;
                boolean more = Math.abs(tgtFrac - dispFrac) > 0.004f || Math.abs(tgtRegen - dispRegen) > 0.004f;
                if (!more) { dispFrac = tgtFrac; dispRegen = tgtRegen; animating = false; }
                invalidate();
                if (more) {
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(this);
                    else postDelayed(this, 16);
                }
            }
        };

        PowerBar(Context c, float scale, boolean light) {
            super(c);
            this.k = scale;
            this.light = light;
        }

        void setValue(float fraction, boolean highAlert) { setValue(fraction, 0f, highAlert); }

        void setValue(float fraction, float regenFraction, boolean highAlert) {
            float f = Math.max(0f, Math.min(1f, fraction));
            float rg = Math.max(0f, Math.min(1f, regenFraction));
            if (Math.abs(f - tgtFrac) > 0.005f || Math.abs(rg - tgtRegen) > 0.005f || alert != highAlert) {
                tgtFrac = f; tgtRegen = rg; alert = highAlert;
                if (!animating) {
                    animating = true;
                    lastMs = SystemClock.uptimeMillis();
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(tick);
                    else postDelayed(tick, 16);
                }
            }
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0) return;
            float mid = w * 0.36f;
            fillP.setShader(new LinearGradient(mid, 0, w, 0,
                light ? new int[]{0xFF1F2733, 0xFF2874E8, 0xFFFF5A36}
                    : new int[]{0xFFF0F4FA, 0xFF5AB8FF, 0xFFFF5252},
                new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cy = h * 0.5f;
            float barH = Math.max(2.8f * k, h * 0.36f);
            float r = barH * 0.5f;
            p.setColor(light ? 0x24000000 : 0x2EFFFFFF);
            rf.set(0, cy - barH * 0.42f, w, cy + barH * 0.42f);
            c.drawRoundRect(rf, r, r, p);
            float mid = w * 0.36f;
            p.setColor(light ? 0x48000000 : 0x5AFFFFFF);
            c.drawRect(mid - 0.8f * k, cy - barH * 1.2f, mid + 0.8f * k, cy + barH * 1.2f, p);
            float regW = mid * dispRegen;
            if (regW > 1f) {
                p.setColor(0xFF2FE673);
                rf.set(mid - regW, cy - barH * 0.65f, mid, cy + barH * 0.65f);
                c.drawRoundRect(rf, r, r, p);
            }
            float fillW = (w - mid) * dispFrac;
            if (fillW > 1f) {
                rf.set(mid, cy - barH * 0.68f, mid + fillW, cy + barH * 0.68f);
                if (alert) { p.setColor(0xFFFF4D4F); c.drawRoundRect(rf, r, r, p); }
                else c.drawRoundRect(rf, r, r, fillP);
            }
        }
    }

    // ───────────────────────── Vista 3D OpenGL ES 2.0 + Overlay ligero de calles ─────────────────────────

    static final class RoadView extends FrameLayout implements AutopilotGL.FrameHost {
        interface OnRoadInfo {
            void onRoadInfo(int mapMaxSpeedKmh, String streetName);
        }

        private static final int SAMPLES = 28;
        private static final float FAR_Z = 165f;

        private static volatile ArrayList<OfflineMap.RoadPoly> sOnlineRoads;
        private static volatile double sOnlineLat = Double.NaN, sOnlineLon = Double.NaN;
        private static final String[] OVERPASS_URLS = {
            "https://overpass-api.de/api/interpreter?data=",
            "https://overpass.kumi.systems/api/interpreter?data=",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter?data="
        };

        private final Context appCtx;
        private final float k;
        private final boolean light;
        private final OnRoadInfo infoCb;
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final Object stateLock = new Object();

        private final AutopilotGL glView;
        private final HudOverlay overlay;
        private final Bitmap userCarBmp;
        private final boolean useUserPhoto;

        private GearBar linkedGearBar;
        private SteerBadge linkedSteer;

        private boolean hasFix;
        private double gpsLat, gpsLon, dispLat, dispLon, prevLat, prevLon;
        private float gpsBearing, tgtBearing, dispBearing;
        private float gpsKmh, tgtKmh, dispKmh, prevKmh;
        private float smoothYaw;
        private volatile float smoothDecel;
        private float camSpeedZoom, camAheadShift;
        private float scrollMeters, wheelRotDeg, steerWheelDeg;
        private long lastGpsMs;
        private boolean overspeed;
        private int navTurnDir;
        private volatile int weatherMode;
        private double smoothSnapE, smoothSnapN;
        private boolean hasSmoothSnap;

        private volatile ArrayList<OfflineMap.RoadPoly> cachedRoads;
        private volatile boolean roadsFromOnline, roadsFromDisk, querying, forceOnline;

        /** Conmuta entre mapa sin conexión (.map) y mapa en vivo con internet (OSM), recargando las vías al instante. */
        void setForceOnline(boolean online) {
            if (forceOnline == online) return;
            forceOnline = online;
            cachedRoads = null;
            queryLat = Double.NaN;
            queryLon = Double.NaN;
            roadsFromOnline = false;
            roadsFromDisk = false;
            if (hasFix && !Double.isNaN(dispLat) && !Double.isNaN(dispLon)) {
                maybeQueryRoads(dispLat, dispLon);
            }
            if (glView != null) glView.requestRenderFrame();
        }
        private double queryLat = Double.NaN, queryLon = Double.NaN;
        private volatile long lastOnlineErrMs;

        private double snapOffE, snapOffN;
        private boolean[] mainRoadFlags = new boolean[420];
        private final double[] chainPts = new double[200];
        private final float[] rawX = new float[100];
        private final float[] rawZ = new float[100];
        private final float[] chX = new float[204];
        private final float[] chZ = new float[204];
        private final float[] sideX = new float[128];
        private final float[] sideZ = new float[128];
        private final float[] sideSmX = new float[256];
        private final float[] sideSmZ = new float[256];
        private final float[] routeRawX = new float[200];
        private final float[] routeRawZ = new float[200];
        private final float[] routeSmX = new float[408];
        private final float[] routeSmZ = new float[408];

        private int lastReportedLimit;
        private String lastReportedStreet = "";
        private String lastBadgeText = "";
        private boolean lastBadgeReal;
        private String lastCrossText = "";
        private long lastUiSyncMs;

        RoadView(Context c, float scale, boolean light, int accent,
                 Bitmap userCar, boolean userCutout, boolean preferUserPhoto,
                 String bodyStyle, String carColor, OnRoadInfo cb) {
            super(c);
            this.appCtx = c.getApplicationContext();
            this.k = scale > 0 ? scale : 1f;
            this.light = light;
            this.userCarBmp = userCar;
            this.useUserPhoto = preferUserPhoto && userCar != null;
            this.infoCb = cb;

            glView = new AutopilotGL(c, light, bodyStyle, carColor, this);
            addView(glView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            overlay = new HudOverlay(c, this.k, light, this.useUserPhoto ? userCar : null);
            addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        void bindCluster(GearBar gb, SteerBadge sb) {
            this.linkedGearBar = gb;
            this.linkedSteer = sb;
        }

        float getDecelFraction() {
            return Math.max(0f, Math.min(1f, smoothDecel / 12f));
        }

        void setWeather(int mode) {
            if (weatherMode != mode) {
                weatherMode = mode;
                overlay.setWeatherMode(mode);
                glView.requestRenderFrame();
            }
        }
        void onPause() { overlay.setPaused(true); glView.onHostPause(); }
        void onResume() { overlay.setPaused(false); glView.onHostResume(); glView.requestRenderFrame(); }
        void refreshRoute() {
            if (Nav.active == null) {
                synchronized (stateLock) { navTurnDir = 0; }
            }
            if (glView != null) glView.requestRenderFrame();
        }
        void startTicker() { overlay.setPaused(false); glView.onHostResume(); glView.requestRenderFrame(); }
        void stopTicker() { overlay.setPaused(true); glView.releaseGL(); }

        void setSpeed(float kmh, boolean ok) {
            setDrivingState(kmh, ok, navTurnDir, overspeed);
        }

        void setDrivingState(float kmh, boolean ok, int navTurn, boolean isOverspeed) {
            synchronized (stateLock) {
                float newTgt = ok ? Math.max(0f, kmh) : 0f;
                float delta = prevKmh - newTgt;
                if (delta > 0.6f) smoothDecel = smoothDecel * 0.45f + Math.min(18f, delta * 1.4f) * 0.55f;
                else smoothDecel *= 0.6f;
                prevKmh = tgtKmh;
                tgtKmh = newTgt;
                navTurnDir = navTurn;
                overspeed = isOverspeed;
            }
            glView.requestRenderFrame();
        }

        void setPosition(double lat, double lon, float bearing, float kmh) {
            long now = SystemClock.uptimeMillis();
            synchronized (stateLock) {
                float dtGps = lastGpsMs > 0 ? Math.max(0.25f, Math.min(4f, (now - lastGpsMs) / 1000f)) : 1f;
                lastGpsMs = now;
                if (!hasFix) {
                    hasFix = true;
                    dispLat = gpsLat = prevLat = lat;
                    dispLon = gpsLon = prevLon = lon;
                    if (!Float.isNaN(bearing)) dispBearing = tgtBearing = gpsBearing = normDeg(bearing);
                } else {
                    prevLat = gpsLat; prevLon = gpsLon;
                    gpsLat = lat; gpsLon = lon;
                    float newB = bearing;
                    if (Float.isNaN(newB)) {
                        double moved = haversineM(prevLat, prevLon, lat, lon);
                        if (moved > 2.5) newB = (float) bearingDeg(prevLat, prevLon, lat, lon);
                    }
                    if (!Float.isNaN(newB)) {
                        float nb = normDeg(newB);
                        float diff = angleDiff(tgtBearing, nb);
                        // Filtrar micro-ruido de rumbo a muy baja velocidad
                        if (kmh >= 7f || Math.abs(diff) > 2.2f) {
                            tgtBearing = nb;
                            gpsBearing = nb;
                            float instYaw = Math.max(-42f, Math.min(42f, diff / dtGps));
                            smoothYaw = smoothYaw * 0.62f + instYaw * 0.38f;
                        }
                    } else {
                        smoothYaw *= 0.72f;
                    }
                }
                if (kmh >= 0f) {
                    float delta = tgtKmh - kmh;
                    if (delta > 0.6f) smoothDecel = smoothDecel * 0.55f + Math.min(18f, delta / dtGps) * 0.45f;
                    else smoothDecel *= 0.70f;
                    prevKmh = tgtKmh;
                    tgtKmh = kmh;
                    gpsKmh = kmh;
                }
            }
            maybeQueryRoads(lat, lon);
            glView.requestRenderFrame();
        }

        @Override public boolean fillRenderState(float dt, AutopilotGL.SceneState out) {
            boolean moving = false;
            boolean fix;
            double dLat, dLon;
            float dBear, dKmh, yaw, decel;
            int nTurn;
            boolean over;

            synchronized (stateLock) {
                float cdt = Math.min(0.05f, Math.max(0.004f, dt));
                // 1. Velocidad suavizada (sin escalones bruscos de 1 Hz)
                float kDiff = tgtKmh - dispKmh;
                if (Math.abs(kDiff) > 0.15f) { dispKmh += kDiff * Math.min(1f, cdt * 4.5f); moving = true; }
                else dispKmh = tgtKmh;

                if (hasFix) {
                    // 2. Rumbo suavizado con amortiguación continua (elimina saltos al doblar)
                    float bDiff = angleDiff(dispBearing, tgtBearing);
                    if (Math.abs(bDiff) > 0.08f) {
                        dispBearing = normDeg(dispBearing + bDiff * Math.min(1f, cdt * 4.2f));
                        moving = true;
                    } else dispBearing = tgtBearing;

                    // 3. Predictor de velocidad constante a 60 FPS (NUNCA frena a los 0.95 s ni retrocede al llegar el GPS)
                    long ageMs = SystemClock.uptimeMillis() - lastGpsMs;
                    double ageSec = Math.min(2.4, Math.max(0.0, ageMs / 1000.0));
                    // Solo comienza a frenar si pasaron > 2.0 s sin señal GPS nueva
                    double decay = ageSec > 2.0 ? Math.max(0.0, 1.0 - (ageSec - 2.0) / 0.5) : 1.0;
                    double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
                    double radD = Math.toRadians(dispBearing);
                    double sinD = Math.sin(radD), cosD = Math.cos(radD);

                    // Posición predicha desde el último fix GPS real
                    double radG = Math.toRadians(gpsBearing);
                    double predDist = (gpsKmh / 3.6) * Math.min(ageSec, 2.0);
                    double predLat = gpsLat + (Math.cos(radG) * predDist) / 111320.0;
                    double predLon = gpsLon + (Math.sin(radG) * predDist) / (111320.0 * cosLat);

                    double errE = (predLon - dispLon) * 111320.0 * cosLat;
                    double errN = (predLat - dispLat) * 111320.0;
                    double errDist = Math.sqrt(errE * errE + errN * errN);

                    if (errDist > 45.0) {
                        // Salto grande (primer fix o salida de túnel): reubicar directo
                        dispLat = predLat;
                        dispLon = predLon;
                        hasSmoothSnap = false;
                        moving = true;
                    } else if (dispKmh >= 0.8f) {
                        // Avance continuo fluido a 60 FPS + corrección suave de deriva sin jamás retroceder
                        double baseStep = (dispKmh / 3.6) * cdt * decay;
                        double fwdErr = errE * sinD + errN * cosD;
                        double latErr = errE * cosD - errN * sinD;
                        // Ajuste longitudinal acotado: absorbe el error de fase sin frenar ni dar tirones
                        double fwdCorr = Math.max(-baseStep * 0.42, Math.min(baseStep * 0.65, fwdErr * cdt * 1.4));
                        double stepFwd = Math.max(0.0, baseStep + fwdCorr);
                        double stepLat = latErr * Math.min(0.14, cdt * 2.4);
                        double moveE = stepFwd * sinD + stepLat * cosD;
                        double moveN = stepFwd * cosD - stepLat * sinD;
                        dispLat += moveN / 111320.0;
                        dispLon += moveE / (111320.0 * cosLat);
                        moving = true;
                    } else if (errDist > 0.25) {
                        double a = Math.min(0.2, cdt * 2.5);
                        dispLat += (predLat - dispLat) * a;
                        dispLon += (predLon - dispLon) * a;
                        moving = true;
                    }
                }

                float tgtZoom = Math.min(1f, dispKmh / 120f);
                if (Math.abs(tgtZoom - camSpeedZoom) > 0.004f) {
                    camSpeedZoom += (tgtZoom - camSpeedZoom) * Math.min(1f, dt * 3.5f); moving = true;
                }
                float tgtShift = Math.max(-1f, Math.min(1f, smoothYaw / 24f));
                if (Math.abs(tgtShift - camAheadShift) > 0.004f) {
                    camAheadShift += (tgtShift - camAheadShift) * Math.min(1f, dt * 4.5f); moving = true;
                }
                float tgtSteer = Math.max(-26f, Math.min(26f, smoothYaw * 1.15f));
                if (Math.abs(tgtSteer - steerWheelDeg) > 0.2f) {
                    steerWheelDeg += (tgtSteer - steerWheelDeg) * Math.min(1f, dt * 9f); moving = true;
                } else steerWheelDeg = tgtSteer;

                if (smoothDecel > 0.15f) { smoothDecel *= Math.max(0f, 1f - dt * 2.5f); moving = true; }
                else smoothDecel = 0f;

                if (dispKmh >= 1.2f) {
                    float stepM = (dispKmh / 3.6f) * dt;
                    scrollMeters = (scrollMeters + stepM) % 10000f;
                    wheelRotDeg = (wheelRotDeg + (float) Math.toDegrees(stepM / 0.35f)) % 360f;
                    moving = true;
                } else {
                    smoothYaw *= Math.max(0f, 1f - dt * 4.5f);
                    if (Math.abs(smoothYaw) > 0.25f) moving = true; else smoothYaw = 0f;
                }

                fix = hasFix; dLat = dispLat; dLon = dispLon; dBear = dispBearing;
                dKmh = dispKmh; yaw = smoothYaw; decel = smoothDecel;
                nTurn = navTurnDir; over = overspeed;
            }

            int blinkDir = nTurn != 0 ? nTurn : (dKmh >= 4.5f && Math.abs(yaw) > 8.5f ? (yaw > 0 ? 1 : -1) : 0);
            float pulse = blinkDir != 0 ? (float) (0.5 + 0.5 * Math.sin(SystemClock.uptimeMillis() * 0.0105)) : 0f;
            if (blinkDir != 0) moving = true;

            out.light = light;
            out.show3DCar = !useUserPhoto;
            out.overspeed = over;
            out.braking = dKmh < 1.5f || decel > 1.8f;
            out.speedKmh = dKmh;
            out.decelFrac = Math.max(0f, Math.min(1f, decel / 12f));
            out.smoothYaw = yaw;
            out.camSpeedZoom = camSpeedZoom;
            out.camAheadShift = camAheadShift;
            out.scrollMeters = scrollMeters;
            out.wheelRotDeg = wheelRotDeg;
            out.steerWheelDeg = steerWheelDeg;
            out.blinkL = blinkDir < 0 ? pulse : 0f;
            out.blinkR = blinkDir > 0 ? pulse : 0f;
            out.weatherMode = weatherMode;

            String[] badgeHolder = new String[2];
            boolean realGeom = build3DScene(fix, dLat, dLon, dBear, dKmh, yaw, out, badgeHolder);

            long nowMs = SystemClock.uptimeMillis();
            final String bTxt = badgeHolder[0];
            final String cTxt = badgeHolder[1] != null ? badgeHolder[1] : "";
            final boolean badgeChanged = !bTxt.equals(lastBadgeText) || realGeom != lastBadgeReal || !cTxt.equals(lastCrossText);
            if (badgeChanged || nowMs - lastUiSyncMs >= 33L) {
                lastUiSyncMs = nowMs;
                if (badgeChanged) { lastBadgeText = bTxt; lastBadgeReal = realGeom; lastCrossText = cTxt; }
                final int fDir = blinkDir;
                final float fPulse = pulse;
                final float fSteer = steerWheelDeg;
                final float fYaw = yaw;
                final boolean fReal = realGeom;
                ui.post(new Runnable() {
                    public void run() {
                        if (badgeChanged) overlay.setLabels(bTxt, fReal, cTxt);
                        if (useUserPhoto) overlay.setUserCarTilt(fYaw);
                        if (linkedGearBar != null) linkedGearBar.setTurnPulse(fDir, fPulse);
                        if (linkedSteer != null) linkedSteer.setAngle(fSteer);
                    }
                });
            }
            return moving;
        }

        private boolean build3DScene(boolean fix, double dLat, double dLon, float dBear, float dKmh, float yaw,
                                     AutopilotGL.SceneState out, String[] badgeHolder) {
            snapOffE = 0; snapOffN = 0;
            out.currentLanes = 2;
            out.mainCount = SAMPLES;
            out.crosswalkCount = 0;
            out.crossVertCount = 0;
            out.routeVertCount = 0;

            for (int i = 0; i < SAMPLES; i++) {
                float u = i / (float) (SAMPLES - 1);
                out.mainZ[i] = -7.5f + 168f * (u * u * 0.70f + u * 0.30f);
                out.mainX[i] = 0f;
            }

            ArrayList<OfflineMap.RoadPoly> roads = cachedRoads;
            int rCount = roads != null ? roads.size() : 0;
            if (rCount > mainRoadFlags.length) mainRoadFlags = new boolean[rCount + 64];
            for (int i = 0; i < rCount; i++) mainRoadFlags[i] = false;

            boolean realGeom = false;
            String mainRoadName = "";
            String srcTag = querying ? "Cargando…" : (fix ? "GPS" : "");

            // 1) Emparejar la calle real del mapa (carriles, límite de velocidad e intersecciones)
            if (fix && roads != null && !roads.isEmpty()) {
                int bestIdx = findMatchingRoadIndex(roads, dLat, dLon, dBear);
                if (bestIdx >= 0) {
                    OfflineMap.RoadPoly best = roads.get(bestIdx);
                    out.currentLanes = best.lanes > 0 ? best.lanes : (best.roadClass >= 8 ? 3 : best.roadClass >= 5 ? 2 : 1);
                    if (best.maxSpeed != lastReportedLimit || (best.name != null && !best.name.equals(lastReportedStreet))) {
                        lastReportedLimit = best.maxSpeed;
                        lastReportedStreet = best.name != null ? best.name : "";
                        if (infoCb != null) {
                            final int sp = lastReportedLimit;
                            final String nm = lastReportedStreet;
                            ui.post(new Runnable() { public void run() { infoCb.onRoadInfo(sp, nm); } });
                        }
                    }
                    int chained = buildChainedMainRoad(roads, bestIdx, dLat, dLon, dBear);
                    if (chained >= 2 && samplePolyline3D(chainPts, chained, dLat, dLon, dBear, out)) {
                        realGeom = true;
                        srcTag = roadsFromOnline ? (roadsFromDisk ? "Caché" : "OSM") : "Mapa";
                        mainRoadName = best.name != null ? best.name : "";
                    }
                }
            }

            // 2) Si hay ruta calculada o activa (Nav.active), usarla de respaldo para la vía principal
            //    y construir siempre el corredor 3D rojo claro siguiendo todas las calles/giros de la ruta
            Nav.Route r = Nav.active;
            if (r != null && r.pts != null && r.pts.length >= 4) {
                double rLat = fix ? dLat : r.pts[0];
                double rLon = fix ? dLon : r.pts[1];
                float rBear = fix ? dBear : (float) bearingDeg(r.pts[0], r.pts[1], r.pts[2], r.pts[3]);
                if (!realGeom && samplePolyline3D(r.pts, r.pts.length / 2, rLat, rLon, rBear, out)) {
                    realGeom = true;
                }
                if (buildRouteMesh3D(r, rLat, rLon, rBear, out)) {
                    srcTag = "Ruta";
                    if (mainRoadName.length() == 0 && r.destName != null) mainRoadName = r.destName;
                }
            }

            if (!realGeom) {
                float speedMs = Math.max(4.5f, dKmh / 3.6f);
                float curv = Math.max(-0.013f, Math.min(0.013f, (float) Math.toRadians(yaw) / speedMs));
                for (int i = 0; i < SAMPLES; i++) {
                    float d = Math.max(0f, out.mainZ[i]);
                    out.mainX[i] = 0.5f * curv * d * d;
                }
            }

            String crossName = "";
            if (fix && roads != null && !roads.isEmpty()) {
                crossName = buildCrossMeshes3D(roads, dLat, dLon, dBear, mainRoadName, out);
            }

            badgeHolder[0] = mainRoadName.length() > 0 ? mainRoadName : (srcTag.length() > 0 ? ("Vía · " + srcTag) : "");
            badgeHolder[1] = crossName;
            return realGeom;
        }

        /**
         * Construye la malla 3D en rojo claro sobre las calles que sigue la ruta activa/calculada
         * (incluye giros a izquierda/derecha, intersecciones y curvas hasta ~195 m adelante).
         */
        private boolean buildRouteMesh3D(Nav.Route r, double dLat, double dLon, float dBear, AutopilotGL.SceneState out) {
            if (r == null || r.pts == null || r.pts.length < 4) return false;
            double[] pts = r.pts;
            int n = pts.length / 2;
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dLat)));
            double rad = Math.toRadians(dBear);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            // Buscar el segmento más cercano cerca de Nav.curPtIdx (y si está lejos, en toda la ruta)
            int hint = Math.max(0, Math.min(n - 2, Nav.curPtIdx));
            int winStart = Math.max(0, hint - 25);
            int winEnd = Math.min(n - 2, hint + 120);
            int bestSeg = -1;
            double bestDist2 = 1e12, bestT = 0;

            for (int pass = 0; pass < 2; pass++) {
                int s0 = pass == 0 ? winStart : 0;
                int s1 = pass == 0 ? winEnd : n - 2;
                for (int i = s0; i <= s1; i++) {
                    double e0 = (pts[i * 2 + 1] - dLon) * 111320.0 * cosLat;
                    double n0 = (pts[i * 2] - dLat) * 111320.0;
                    double e1 = (pts[(i + 1) * 2 + 1] - dLon) * 111320.0 * cosLat;
                    double n1 = (pts[(i + 1) * 2] - dLat) * 111320.0;
                    double dx = e1 - e0, dy = n1 - n0, len2 = dx * dx + dy * dy;
                    double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
                    double px = e0 + t * dx, py = n0 + t * dy, d2 = px * px + py * py;
                    if (d2 < bestDist2) { bestDist2 = d2; bestSeg = i; bestT = t; }
                }
                if (bestSeg >= 0 && bestDist2 <= 180.0 * 180.0) break;
            }
            if (bestSeg < 0 || bestDist2 > 220.0 * 220.0) return false;

            // Punto exacto proyectado sobre la ruta (pie de perpendicular)
            double fLat = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
            double fLon = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
            double fe = (fLon - dLon) * 111320.0 * cosLat - snapOffE;
            double fn = (fLat - dLat) * 111320.0 - snapOffN;
            float footZ = (float) (fe * sinH + fn * cosH);
            float footX = (float) (fe * cosH - fn * sinH);

            int rawN = 0;
            // Cola corta detrás del vehículo (~10 m hacia atrás sobre la ruta) para continuidad bajo el chasis
            double b0e = (pts[bestSeg * 2 + 1] - dLon) * 111320.0 * cosLat - snapOffE;
            double b0n = (pts[bestSeg * 2] - dLat) * 111320.0 - snapOffN;
            float b0Z = (float) (b0e * sinH + b0n * cosH);
            float b0X = (float) (b0e * cosH - b0n * sinH);
            float bdx = b0X - footX, bdz = b0Z - footZ;
            float bLen = (float) Math.sqrt(bdx * bdx + bdz * bdz);
            if (bLen > 0.6f) {
                float backDist = Math.min(10.0f, bLen);
                routeRawX[rawN] = footX + (bdx / bLen) * backDist;
                routeRawZ[rawN] = footZ + (bdz / bLen) * backDist;
                rawN++;
            } else if (bestSeg > 0) {
                double pbe = (pts[(bestSeg - 1) * 2 + 1] - dLon) * 111320.0 * cosLat - snapOffE;
                double pbn = (pts[(bestSeg - 1) * 2] - dLat) * 111320.0 - snapOffN;
                float pbZ = (float) (pbe * sinH + pbn * cosH);
                float pbX = (float) (pbe * cosH - pbn * sinH);
                float pdx = pbX - footX, pdz = pbZ - footZ;
                float pLen = (float) Math.sqrt(pdx * pdx + pdz * pdz);
                if (pLen > 0.6f) {
                    float backDist = Math.min(10.0f, pLen);
                    routeRawX[rawN] = footX + (pdx / pLen) * backDist;
                    routeRawZ[rawN] = footZ + (pdz / pLen) * backDist;
                    rawN++;
                }
            }
            routeRawX[rawN] = footX;
            routeRawZ[rawN] = footZ;
            rawN++;

            // Caminar hacia adelante por la ruta hasta ~195 m subdividiendo tramos largos para niebla y giros limpios
            float accDist = 0f;
            float maxAhead = 195f;
            float prevX = footX, prevZ = footZ;
            for (int idx = bestSeg + 1; idx < n && rawN < routeRawX.length - 2 && accDist < maxAhead; idx++) {
                double e = (pts[idx * 2 + 1] - dLon) * 111320.0 * cosLat - snapOffE;
                double nn = (pts[idx * 2] - dLat) * 111320.0 - snapOffN;
                float fz = (float) (e * sinH + nn * cosH);
                float lx = (float) (e * cosH - nn * sinH);
                float dx = lx - prevX, dz = fz - prevZ;
                float segL = (float) Math.sqrt(dx * dx + dz * dz);
                if (segL < 0.6f && idx < n - 1) continue;

                boolean clipped = false;
                if (accDist + segL > maxAhead && segL > 0.01f) {
                    float frac = (maxAhead - accDist) / segL;
                    lx = prevX + dx * frac;
                    fz = prevZ + dz * frac;
                    dx = lx - prevX; dz = fz - prevZ;
                    segL = maxAhead - accDist;
                    clipped = true;
                }

                int subs = Math.max(1, (int) Math.ceil(segL / 14.0f));
                for (int s = 1; s <= subs && rawN < routeRawX.length; s++) {
                    float t = s / (float) subs;
                    routeRawX[rawN] = prevX + dx * t;
                    routeRawZ[rawN] = prevZ + dz * t;
                    rawN++;
                }
                accDist += segL;
                prevX = lx;
                prevZ = fz;
                if (clipped) break;
            }
            if (rawN < 2) return false;

            int sn = rawN >= 3 ? chaikinSmooth(routeRawX, routeRawZ, rawN, routeSmX, routeSmZ) : rawN;
            float[] sx = rawN >= 3 ? routeSmX : routeRawX;
            float[] sz = rawN >= 3 ? routeSmZ : routeRawZ;

            float hw = out.currentLanes >= 3 ? 3.55f : 3.05f;
            float[] verts = out.routeVerts;
            int maxVerts = verts.length / 5 - 6;
            int vCount = 0;

            float accV = 0f;
            float prevLx = 0, prevLz = 0, prevRx = 0, prevRz = 0, prevV = 0;
            boolean hasPrev = false;

            for (int i = 0; i < sn && vCount < maxVerts; i++) {
                float wx = sx[i];
                float wz = -sz[i]; // OpenGL: -Z hacia adelante
                if (i > 0) {
                    float dx = sx[i] - sx[i - 1], dz = sz[i] - sz[i - 1];
                    accV += (float) Math.sqrt(dx * dx + dz * dz);
                }

                // Tangente con inglete acotado para giros limpios de 90° sin estrangulamientos
                float tx, tz, miterScale = 1f;
                if (i == 0) {
                    tx = sx[1] - sx[0];
                    tz = -(sz[1] - sz[0]);
                    float l = (float) Math.sqrt(tx * tx + tz * tz);
                    if (l < 1e-4f) continue;
                    tx /= l; tz /= l;
                } else if (i == sn - 1) {
                    tx = sx[i] - sx[i - 1];
                    tz = -(sz[i] - sz[i - 1]);
                    float l = (float) Math.sqrt(tx * tx + tz * tz);
                    if (l < 1e-4f) continue;
                    tx /= l; tz /= l;
                } else {
                    float t0x = sx[i] - sx[i - 1], t0z = -(sz[i] - sz[i - 1]);
                    float l0 = (float) Math.sqrt(t0x * t0x + t0z * t0z);
                    float t1x = sx[i + 1] - sx[i], t1z = -(sz[i + 1] - sz[i]);
                    float l1 = (float) Math.sqrt(t1x * t1x + t1z * t1z);
                    if (l0 < 1e-4f && l1 < 1e-4f) continue;
                    if (l0 >= 1e-4f) { t0x /= l0; t0z /= l0; } else { t0x = t1x / l1; t0z = t1z / l1; }
                    if (l1 >= 1e-4f) { t1x /= l1; t1z /= l1; } else { t1x = t0x; t1z = t0z; }
                    tx = t0x + t1x; tz = t0z + t1z;
                    float lm = (float) Math.sqrt(tx * tx + tz * tz);
                    if (lm < 0.05f) { tx = t1x; tz = t1z; }
                    else { tx /= lm; tz /= lm; }
                    float dot = Math.max(0.58f, t0x * tx + t0z * tz);
                    miterScale = Math.min(1.42f, 1f / dot);
                }

                float nx = -tz, nz = tx; // normal a la derecha del sentido de avance
                float hwEff = hw * miterScale;
                float lx = wx - nx * hwEff, lz = wz - nz * hwEff;
                float rx = wx + nx * hwEff, rz = wz + nz * hwEff;

                if (hasPrev) {
                    int base = vCount * 5;
                    verts[base]      = prevLx; verts[base + 1]  = 0.036f; verts[base + 2]  = prevLz; verts[base + 3]  = -1f; verts[base + 4]  = prevV;
                    verts[base + 5]  = prevRx; verts[base + 6]  = 0.036f; verts[base + 7]  = prevRz; verts[base + 8]  =  1f; verts[base + 9]  = prevV;
                    verts[base + 10] = rx;     verts[base + 11] = 0.036f; verts[base + 12] = rz;     verts[base + 13] =  1f; verts[base + 14] = accV;
                    verts[base + 15] = prevLx; verts[base + 16] = 0.036f; verts[base + 17] = prevLz; verts[base + 18] = -1f; verts[base + 19] = prevV;
                    verts[base + 20] = rx;     verts[base + 21] = 0.036f; verts[base + 22] = rz;     verts[base + 23] =  1f; verts[base + 24] = accV;
                    verts[base + 25] = lx;     verts[base + 26] = 0.036f; verts[base + 27] = lz;     verts[base + 28] = -1f; verts[base + 29] = accV;
                    vCount += 6;
                }
                prevLx = lx; prevLz = lz; prevRx = rx; prevRz = rz; prevV = accV;
                hasPrev = true;
            }
            out.routeVertCount = vCount;
            return vCount >= 6;
        }

        private String buildCrossMeshes3D(ArrayList<OfflineMap.RoadPoly> roads, double dLat, double dLon, float dBear,
                                          String mainRoadName, AutopilotGL.SceneState out) {
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dLat)));
            double rad = Math.toRadians(dBear);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            float[] verts = out.crossVerts;
            int maxVerts = verts.length / 6 - 12;
            int vCount = 0;
            String bestCrossName = "";
            float bestCrossZ = 1e9f;

            for (int r = 0; r < roads.size() && vCount < maxVerts; r++) {
                if (r < mainRoadFlags.length && mainRoadFlags[r]) continue;
                OfflineMap.RoadPoly rp = roads.get(r);
                double[] pts = rp.pts;
                int n = Math.min(pts.length / 2, sideX.length);
                if (n < 2) continue;

                float minZ = 1e9f, maxZ = -1e9f, minAbsX = 1e9f;
                for (int i = 0; i < n; i++) {
                    double e = (pts[i * 2 + 1] - dLon) * 111320.0 * cosLat - snapOffE;
                    double nn = (pts[i * 2] - dLat) * 111320.0 - snapOffN;
                    float fz = (float) (e * sinH + nn * cosH);
                    float lx = (float) (e * cosH - nn * sinH);
                    sideX[i] = lx; sideZ[i] = fz;
                    if (fz < minZ) minZ = fz; if (fz > maxZ) maxZ = fz;
                    float ax = Math.abs(lx); if (ax < minAbsX) minAbsX = ax;
                }
                if (maxZ < -18f || minZ > FAR_Z || minAbsX > 155f) continue;

                int sn = n >= 3 ? chaikinSmooth(sideX, sideZ, n, sideSmX, sideSmZ) : n;
                float[] sx = n >= 3 ? sideSmX : sideX;
                float[] sz = n >= 3 ? sideSmZ : sideZ;

                float hw = rp.lanes >= 3 ? 4.3f
                    : rp.roadClass >= 8 ? 4.1f : rp.roadClass >= 6 ? 3.3f : rp.roadClass >= 3 ? 2.65f : 2.0f;
                float centerFlag = (rp.roadClass >= 5 || rp.lanes >= 2) ? 1f : 0f;

                float accV = 0f, prevLx = 0, prevLz = 0, prevRx = 0, prevRz = 0, prevV = 0;
                boolean hasPrev = false;

                for (int i = 0; i < sn && vCount < maxVerts; i++) {
                    float x = sx[i], zFwd = sz[i];
                    if (i > 0) {
                        float dx = x - sx[i - 1], dz = zFwd - sz[i - 1];
                        float segL = (float) Math.sqrt(dx * dx + dz * dz);
                        accV += segL;
                        float midZ = (zFwd + sz[i - 1]) * 0.5f;
                        float midX = (x + sx[i - 1]) * 0.5f;
                        if (midZ > 5f && midZ < 95f && segL > 0.3f) {
                            float egoX = interpMainX(out, midZ);
                            boolean crosses = (x - egoX) * (sx[i - 1] - egoX) <= 0f || Math.abs(midX - egoX) < 7.5f;
                            if (crosses && Math.abs(dx) > segL * 0.50f && midZ < 85f) addCrosswalk(out, midZ - 3.6f);
                            if (rp.name != null && rp.name.length() > 0 && !rp.name.equals(mainRoadName) && midZ < bestCrossZ) {
                                if (crosses || Math.abs(midX - egoX) < 24f) { bestCrossZ = midZ; bestCrossName = rp.name; }
                            }
                        }
                    }

                    int i0 = Math.max(0, i - 1), i1 = Math.min(sn - 1, i + 1);
                    float tx = sx[i1] - sx[i0], tz = -(sz[i1] - sz[i0]);
                    float tl = (float) Math.sqrt(tx * tx + tz * tz);
                    if (tl < 1e-4f) continue;
                    float nx = -tz / tl, nz = tx / tl;

                    float wz = -zFwd;
                    float lx = x - nx * hw, lz = wz - nz * hw;
                    float rx = x + nx * hw, rz = wz + nz * hw;

                    if (hasPrev) {
                        int base = vCount * 6;
                        verts[base]     = prevLx; verts[base + 1] = 0.012f; verts[base + 2] = prevLz; verts[base + 3] = -1f; verts[base + 4] = prevV; verts[base + 5] = centerFlag;
                        verts[base + 6] = prevRx; verts[base + 7] = 0.012f; verts[base + 8] = prevRz; verts[base + 9] =  1f; verts[base + 10] = prevV; verts[base + 11] = centerFlag;
                        verts[base + 12] = rx;    verts[base + 13] = 0.012f; verts[base + 14] = rz;   verts[base + 15] =  1f; verts[base + 16] = accV;  verts[base + 17] = centerFlag;
                        verts[base + 18] = prevLx; verts[base + 19] = 0.012f; verts[base + 20] = prevLz; verts[base + 21] = -1f; verts[base + 22] = prevV; verts[base + 23] = centerFlag;
                        verts[base + 24] = rx;     verts[base + 25] = 0.012f; verts[base + 26] = rz;     verts[base + 27] =  1f; verts[base + 28] = accV;  verts[base + 29] = centerFlag;
                        verts[base + 30] = lx;     verts[base + 31] = 0.012f; verts[base + 32] = lz;     verts[base + 33] = -1f; verts[base + 34] = accV;  verts[base + 35] = centerFlag;
                        vCount += 6;
                    }
                    prevLx = lx; prevLz = lz; prevRx = rx; prevRz = rz; prevV = accV;
                    hasPrev = true;
                }
            }
            out.crossVertCount = vCount;
            return bestCrossName;
        }

        private static void addCrosswalk(AutopilotGL.SceneState out, float z) {
            if (z < 2.5f || z > 85f) return;
            for (int i = 0; i < out.crosswalkCount; i++) if (Math.abs(out.crosswalkZ[i] - z) < 18f) return;
            if (out.crosswalkCount < out.crosswalkZ.length) out.crosswalkZ[out.crosswalkCount++] = z;
        }

        private static float interpMainX(AutopilotGL.SceneState out, float z) {
            int n = out.mainCount;
            for (int i = 0; i < n - 1; i++) {
                if (out.mainZ[i + 1] >= z) {
                    float t = (z - out.mainZ[i]) / Math.max(0.01f, out.mainZ[i + 1] - out.mainZ[i]);
                    return out.mainX[i] + (out.mainX[i + 1] - out.mainX[i]) * Math.max(0f, Math.min(1f, t));
                }
            }
            return n > 0 ? out.mainX[n - 1] : 0f;
        }

        private boolean samplePolyline3D(double[] pts, int n, double dLat, double dLon, float dBear, AutopilotGL.SceneState out) {
            if (n < 2) return false;
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dLat)));
            double rad = Math.toRadians(dBear);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            int bestSeg = -1; double bestDist2 = 1e9, bestT = 0; boolean forward = true;
            for (int i = 0; i < n - 1; i++) {
                double e0 = (pts[i * 2 + 1] - dLon) * 111320.0 * cosLat;
                double n0 = (pts[i * 2] - dLat) * 111320.0;
                double e1 = (pts[(i + 1) * 2 + 1] - dLon) * 111320.0 * cosLat;
                double n1 = (pts[(i + 1) * 2] - dLat) * 111320.0;
                double dx = e1 - e0, dy = n1 - n0, len2 = dx * dx + dy * dy;
                double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
                double px = e0 + t * dx, py = n0 + t * dy, d2 = px * px + py * py;
                if (d2 < bestDist2) { bestDist2 = d2; bestSeg = i; bestT = t; forward = (dx * sinH + dy * cosH) >= 0; }
            }
            if (bestSeg < 0 || bestDist2 > 45.0 * 45.0) return false;

            double sLa = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
            double sLo = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
            double baseE = (sLo - dLon) * 111320.0 * cosLat;
            double baseN = (sLa - dLat) * 111320.0;
            if (!hasSmoothSnap || Math.abs(baseE - smoothSnapE) > 20.0 || Math.abs(baseN - smoothSnapN) > 20.0) {
                smoothSnapE = baseE; smoothSnapN = baseN; hasSmoothSnap = true;
            } else {
                smoothSnapE += (baseE - smoothSnapE) * 0.14;
                smoothSnapN += (baseN - smoothSnapN) * 0.14;
            }
            snapOffE = smoothSnapE; snapOffN = smoothSnapN;

            int count = 0;
            rawX[count] = 0f; rawZ[count] = -8.5f; count++;
            rawX[count] = 0f; rawZ[count] = 0f; count++;

            int idx = forward ? bestSeg + 1 : bestSeg, step = forward ? 1 : -1;
            while (idx >= 0 && idx < n && count < rawX.length) {
                double e = (pts[idx * 2 + 1] - dLon) * 111320.0 * cosLat - snapOffE;
                double nn = (pts[idx * 2] - dLat) * 111320.0 - snapOffN;
                float fz = (float) (e * sinH + nn * cosH);
                float lx = (float) (e * cosH - nn * sinH);
                if (fz > rawZ[count - 1] + 1.2f) {
                    rawX[count] = lx; rawZ[count] = fz; count++;
                    if (fz > FAR_Z) break;
                }
                idx += step;
            }
            if (count < 3) return false;

            int smCount = chaikinSmooth(rawX, rawZ, count, chX, chZ);
            int cur = 0;
            for (int i = 0; i < SAMPLES; i++) {
                float z = out.mainZ[i];
                while (cur < smCount - 2 && chZ[cur + 1] < z) cur++;
                float z0 = chZ[cur], z1 = chZ[cur + 1];
                float dz = Math.max(0.1f, z1 - z0);
                if (z > chZ[smCount - 1]) {
                    float slope = Math.max(-1.1f, Math.min(1.1f, (chX[smCount - 1] - chX[smCount - 2]) / Math.max(1f, chZ[smCount - 1] - chZ[smCount - 2])));
                    out.mainX[i] = chX[smCount - 1] + slope * (z - chZ[smCount - 1]);
                } else {
                    float t = Math.max(0f, Math.min(1f, (z - z0) / dz));
                    out.mainX[i] = chX[cur] + (chX[cur + 1] - chX[cur]) * t;
                }
            }
            return true;
        }

        private int buildChainedMainRoad(ArrayList<OfflineMap.RoadPoly> roads, int startIdx, double dLat, double dLon, float dBear) {
            OfflineMap.RoadPoly cur = roads.get(startIdx);
            double[] pts = cur.pts; int n = pts.length / 2;
            if (n < 2) return 0;

            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dLat)));
            double rad = Math.toRadians(dBear);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            int bestSeg = 0; double bestDist2 = 1e9, bestT = 0; boolean forward = true;
            for (int i = 0; i < n - 1; i++) {
                double e0 = (pts[i * 2 + 1] - dLon) * 111320.0 * cosLat;
                double n0 = (pts[i * 2] - dLat) * 111320.0;
                double e1 = (pts[(i + 1) * 2 + 1] - dLon) * 111320.0 * cosLat;
                double n1 = (pts[(i + 1) * 2] - dLat) * 111320.0;
                double dx = e1 - e0, dy = n1 - n0, len2 = dx * dx + dy * dy;
                double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
                double px = e0 + t * dx, py = n0 + t * dy, d2 = px * px + py * py;
                if (d2 < bestDist2) { bestDist2 = d2; bestSeg = i; bestT = t; forward = (dx * sinH + dy * cosH) >= 0; }
            }

            mainRoadFlags[startIdx] = true;
            int maxPairs = chainPts.length / 2, outN = 0;
            int backIdx = forward ? bestSeg : bestSeg + 1;
            chainPts[outN * 2] = pts[backIdx * 2]; chainPts[outN * 2 + 1] = pts[backIdx * 2 + 1]; outN++;

            double sLa = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
            double sLo = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
            chainPts[outN * 2] = sLa; chainPts[outN * 2 + 1] = sLo; outN++;

            int idx = forward ? bestSeg + 1 : bestSeg, step = forward ? 1 : -1;
            double totalDist = 0;
            while (idx >= 0 && idx < n && outN < maxPairs) {
                double la = pts[idx * 2], lo = pts[idx * 2 + 1];
                totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
                chainPts[outN * 2] = la; chainPts[outN * 2 + 1] = lo; outN++;
                if (totalDist > 180.0) break;
                idx += step;
            }

            String curName = cur.name;
            int curClass = cur.roadClass;
            for (int hop = 0; hop < 6 && totalDist < 175.0 && outN < maxPairs - 2; hop++) {
                double tipLa = chainPts[(outN - 1) * 2], tipLo = chainPts[(outN - 1) * 2 + 1];
                double prvLa = chainPts[(outN - 2) * 2], prvLo = chainPts[(outN - 2) * 2 + 1];
                double dE = (tipLo - prvLo) * 111320.0 * cosLat, dN = (tipLa - prvLa) * 111320.0;
                double dL = Math.sqrt(dE * dE + dN * dN);
                if (dL < 0.2) break;
                double ux = dE / dL, uy = dN / dL;

                int nextIdx = -1; boolean nextFwd = true; double bestScore = 1e9;
                for (int r = 0; r < roads.size(); r++) {
                    if (mainRoadFlags[r]) continue;
                    OfflineMap.RoadPoly cand = roads.get(r);
                    double[] cp = cand.pts; int cn = cp.length / 2;
                    if (cn < 2) continue;
                    for (int end = 0; end < 2; end++) {
                        int a = end == 0 ? 0 : cn - 1, b = end == 0 ? 1 : cn - 2;
                        double gap = haversineM(tipLa, tipLo, cp[a * 2], cp[a * 2 + 1]);
                        if (gap > 9.0) continue;
                        double ce = (cp[b * 2 + 1] - cp[a * 2 + 1]) * 111320.0 * cosLat;
                        double cn2 = (cp[b * 2] - cp[a * 2]) * 111320.0;
                        double cl = Math.sqrt(ce * ce + cn2 * cn2);
                        if (cl < 0.2) continue;
                        double dot = (ce * ux + cn2 * uy) / cl;
                        if (dot < 0.55) continue;
                        double score = (1.0 - dot) * 40.0 + gap;
                        if (curName != null && curName.equals(cand.name)) score -= 12.0;
                        score += Math.abs(cand.roadClass - curClass) * 2.0;
                        if (score < bestScore) { bestScore = score; nextIdx = r; nextFwd = (end == 0); }
                    }
                }
                if (nextIdx < 0) break;
                mainRoadFlags[nextIdx] = true;
                OfflineMap.RoadPoly nxt = roads.get(nextIdx);
                if (nxt.name != null && curName == null) curName = nxt.name;
                curClass = nxt.roadClass;
                double[] np = nxt.pts; int nn = np.length / 2;
                int k0 = nextFwd ? 1 : nn - 2, ks = nextFwd ? 1 : -1;
                while (k0 >= 0 && k0 < nn && outN < maxPairs) {
                    double la = np[k0 * 2], lo = np[k0 * 2 + 1];
                    totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
                    chainPts[outN * 2] = la; chainPts[outN * 2 + 1] = lo; outN++;
                    if (totalDist > 180.0) break;
                    k0 += ks;
                }
            }
            return outN;
        }

        private int findMatchingRoadIndex(ArrayList<OfflineMap.RoadPoly> roads, double dLat, double dLon, float dBear) {
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dLat)));
            double rad = Math.toRadians(dBear);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);
            int bestIdx = -1; double bestScore = 1e9;
            for (int r = 0; r < roads.size(); r++) {
                OfflineMap.RoadPoly rp = roads.get(r);
                double[] pts = rp.pts; int n = pts.length / 2;
                for (int i = 0; i < n - 1; i++) {
                    double e0 = (pts[i * 2 + 1] - dLon) * 111320.0 * cosLat;
                    double n0 = (pts[i * 2] - dLat) * 111320.0;
                    double e1 = (pts[(i + 1) * 2 + 1] - dLon) * 111320.0 * cosLat;
                    double n1 = (pts[(i + 1) * 2] - dLat) * 111320.0;
                    double dx = e1 - e0, dy = n1 - n0, len2 = dx * dx + dy * dy;
                    if (len2 < 1.0) continue;
                    double t = Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2));
                    double px = e0 + t * dx, py = n0 + t * dy;
                    double dist = Math.sqrt(px * px + py * py);
                    if (dist > 36.0) continue;
                    double align = Math.abs((dx * sinH + dy * cosH) / Math.sqrt(len2));
                    double score = dist + (1.0 - align) * 24.0 - rp.roadClass * 0.8;
                    if (score < bestScore) { bestScore = score; bestIdx = r; }
                }
            }
            return bestIdx;
        }

        private static int chaikinSmooth(float[] inX, float[] inZ, int n, float[] outX, float[] outZ) {
            if (n < 3 || n * 2 > outX.length) {
                for (int i = 0; i < n; i++) { outX[i] = inX[i]; outZ[i] = inZ[i]; }
                return n;
            }
            int m = 0;
            outX[m] = inX[0]; outZ[m] = inZ[0]; m++;
            for (int i = 0; i < n - 1; i++) {
                float ax = inX[i], az = inZ[i], bx = inX[i + 1], bz = inZ[i + 1];
                if (i > 0) { outX[m] = ax * 0.75f + bx * 0.25f; outZ[m] = az * 0.75f + bz * 0.25f; m++; }
                if (i < n - 2) { outX[m] = ax * 0.25f + bx * 0.75f; outZ[m] = az * 0.25f + bz * 0.75f; m++; }
            }
            outX[m] = inX[n - 1]; outZ[m] = inZ[n - 1]; m++;
            return m;
        }

        private void maybeQueryRoads(final double lat, final double lon) {
            final OfflineMap om = forceOnline ? null : LiveMapView.fileMap;
            if (om != null) {
                if (querying) return;
                if (!Double.isNaN(queryLat) && !roadsFromOnline && haversineM(queryLat, queryLon, lat, lon) < 85.0) return;
                querying = true; queryLat = lat; queryLon = lon;
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            ArrayList<OfflineMap.RoadPoly> list = om.nearbyRoads(lat, lon, 300.0);
                            if (list != null && !list.isEmpty()) {
                                cachedRoads = list; roadsFromOnline = false; roadsFromDisk = false;
                                glView.requestRenderFrame();
                                return;
                            }
                        } catch (Throwable ignored) {
                        } finally { querying = false; }
                        fetchOnlineOrDiskRoads(lat, lon);
                    }
                }, "autopilot-roads").start();
                return;
            }
            ArrayList<OfflineMap.RoadPoly> mem = sOnlineRoads;
            if (mem != null && !Double.isNaN(sOnlineLat) && haversineM(sOnlineLat, sOnlineLon, lat, lon) < 340.0) {
                if (cachedRoads != mem) {
                    cachedRoads = mem; roadsFromOnline = true; queryLat = sOnlineLat; queryLon = sOnlineLon;
                    glView.requestRenderFrame();
                }
                return;
            }
            if (querying) return;
            if (!Double.isNaN(queryLat) && roadsFromOnline && haversineM(queryLat, queryLon, lat, lon) < 340.0) return;
            fetchOnlineOrDiskRoads(lat, lon);
        }

        private void fetchOnlineOrDiskRoads(final double lat, final double lon) {
            if (querying) return;
            querying = true; queryLat = lat; queryLon = lon;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        String cachedJson = readDiskCache(appCtx, lat, lon);
                        if (cachedJson != null) {
                            ArrayList<OfflineMap.RoadPoly> list = parseOverpassJson(cachedJson);
                            if (!list.isEmpty()) {
                                sOnlineRoads = list; sOnlineLat = lat; sOnlineLon = lon;
                                cachedRoads = list; roadsFromOnline = true; roadsFromDisk = true;
                                glView.requestRenderFrame();
                                return;
                            }
                        }
                        if (SystemClock.uptimeMillis() - lastOnlineErrMs < 15000L) return;
                        String q = String.format(Locale.US,
                            "[out:json][timeout:10];way[\"highway\"~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$\"](around:650,%.5f,%.5f);out tags geom;",
                            lat, lon);
                        String enc = URLEncoder.encode(q, "UTF-8");
                        byte[] raw = null;
                        for (int m = 0; m < OVERPASS_URLS.length && raw == null; m++) {
                            try { raw = Net.get(OVERPASS_URLS[m] + enc, 9500); } catch (Throwable ignored) { }
                        }
                        if (raw == null || raw.length == 0) { lastOnlineErrMs = SystemClock.uptimeMillis(); return; }
                        String json = new String(raw, "UTF-8");
                        ArrayList<OfflineMap.RoadPoly> list = parseOverpassJson(json);
                        sOnlineRoads = list; sOnlineLat = lat; sOnlineLon = lon;
                        cachedRoads = list; roadsFromOnline = true; roadsFromDisk = false;
                        if (!list.isEmpty()) writeDiskCache(appCtx, lat, lon, raw);
                        glView.requestRenderFrame();
                    } catch (Throwable ignored) {
                        lastOnlineErrMs = SystemClock.uptimeMillis();
                    } finally { querying = false; }
                }
            }, "autopilot-osm").start();
        }

        private static File diskCacheFile(Context c, double lat, double lon) {
            File dir = new File(c.getCacheDir(), "ap_roads");
            if (!dir.exists()) dir.mkdirs();
            return new File(dir, "r_" + ((int) Math.round(lat * 220.0)) + "_" + ((int) Math.round(lon * 220.0)) + ".json");
        }

        private static String readDiskCache(Context c, double lat, double lon) {
            try {
                File f = diskCacheFile(c, lat, lon);
                if (!f.exists() || f.length() <= 16) return null;
                if (System.currentTimeMillis() - f.lastModified() > 14L * 86400000L) return null;
                byte[] buf = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                try {
                    int off = 0, rd;
                    while (off < buf.length && (rd = in.read(buf, off, buf.length - off)) > 0) off += rd;
                } finally { in.close(); }
                return new String(buf, "UTF-8");
            } catch (Throwable ignored) { return null; }
        }

        private static void writeDiskCache(Context c, double lat, double lon, byte[] raw) {
            try {
                File f = diskCacheFile(c, lat, lon);
                FileOutputStream out = new FileOutputStream(f);
                try { out.write(raw); } finally { out.close(); }
                File dir = f.getParentFile();
                if (dir != null) {
                    File[] files = dir.listFiles();
                    if (files != null && files.length > 28) {
                        Arrays.sort(files, new Comparator<File>() {
                            public int compare(File a, File b) {
                                long d = a.lastModified() - b.lastModified();
                                return d < 0 ? -1 : d > 0 ? 1 : 0;
                            }
                        });
                        for (int i = 0; i < files.length - 24; i++) files[i].delete();
                    }
                }
            } catch (Throwable ignored) { }
        }

        private static ArrayList<OfflineMap.RoadPoly> parseOverpassJson(String json) {
            ArrayList<OfflineMap.RoadPoly> out = new ArrayList<OfflineMap.RoadPoly>();
            try {
                JSONObject root = new JSONObject(json);
                JSONArray els = root.optJSONArray("elements");
                if (els == null) return out;
                int n = Math.min(els.length(), 420);
                for (int i = 0; i < n; i++) {
                    JSONObject el = els.optJSONObject(i);
                    if (el == null) continue;
                    JSONArray geom = el.optJSONArray("geometry");
                    if (geom == null || geom.length() < 2) continue;
                    int gl = geom.length();
                    double[] pts = new double[gl * 2];
                    for (int g = 0; g < gl; g++) {
                        JSONObject pt = geom.optJSONObject(g);
                        if (pt == null) { pts = null; break; }
                        pts[g * 2] = pt.optDouble("lat", 0);
                        pts[g * 2 + 1] = pt.optDouble("lon", 0);
                    }
                    if (pts == null) continue;
                    JSONObject tags = el.optJSONObject("tags");
                    int rc = 3, lanes = 0; short maxSp = 0; String name = null;
                    if (tags != null) {
                        int c = OfflineMap.roadClass(tags.optString("highway", ""));
                        if (c >= 0) rc = c;
                        name = tags.optString("name", null);
                        if (name == null || name.length() == 0) name = tags.optString("ref", null);
                        String ms = tags.optString("maxspeed", null);
                        if (ms != null && ms.length() > 0) maxSp = OfflineMap.parseMaxSpeedKmh(ms);
                        String ln = tags.optString("lanes", null);
                        if (ln != null && ln.length() > 0) lanes = OfflineMap.parseLanes(ln);
                    }
                    out.add(new OfflineMap.RoadPoly(pts, rc, maxSp, name, lanes));
                }
            } catch (Throwable ignored) { }
            return out;
        }

        private static float normDeg(float d) { d %= 360f; return d < 0 ? d + 360f : d; }
        private static float angleDiff(float from, float to) {
            float d = (to - from) % 360f;
            if (d > 180f) d -= 360f;
            if (d < -180f) d += 360f;
            return d;
        }
        private static double haversineM(double la1, double lo1, double la2, double lo2) {
            double dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
            double a = Math.sin(dLa / 2) * Math.sin(dLa / 2)
                + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2))
                * Math.sin(dLo / 2) * Math.sin(dLo / 2);
            return 6371000.0 * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        }
        private static double bearingDeg(double la1, double lo1, double la2, double lo2) {
            double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1);
            double y = Math.sin(dl) * Math.cos(p2);
            double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
            return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
        }

        /** Capa ligera de efectos climáticos vivos + calle actual + próximo cruce + foto propia encima del 3D. */
        private static final class HudOverlay extends View {
            private final float k;
            private final boolean light;
            private final Bitmap userBmp;
            private String mainTxt = "";
            private String crossTxt = "";
            private boolean realGeom;
            private float userYaw;
            private int wxMode;
            private boolean paused, wxAnimOn;
            private long lastWxMs;
            private float wxPhase;

            // Partículas pre-alocadas para lluvia, nieve y salpicaduras (0 asignaciones en onDraw)
            private static final int N_DROPS = 64;
            private final float[] px = new float[N_DROPS];
            private final float[] py = new float[N_DROPS];
            private final float[] ps = new float[N_DROPS];
            private final float[] pl = new float[N_DROPS];

            private final Paint tagBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tagTxP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossTxP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint bmpP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final Paint wxP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sunP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fogP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rf = new RectF();

            private final Runnable wxTick = new Runnable() {
                public void run() {
                    if (!wxAnimOn || paused) return;
                    long now = SystemClock.uptimeMillis();
                    float dt = lastWxMs > 0 ? Math.min(0.08f, Math.max(0.01f, (now - lastWxMs) / 1000f)) : 0.033f;
                    lastWxMs = now;
                    stepWeather(dt);
                    invalidate();
                    if (wxAnimOn && !paused) postDelayed(this, 32L);
                }
            };

            HudOverlay(Context c, float k, boolean light, Bitmap userBmp) {
                super(c);
                this.k = k; this.light = light; this.userBmp = userBmp;
                tagBgP.setColor(light ? 0xCCF4F5F9 : 0xB8141822);
                tagTxP.setTextSize(10f * k * Main.FONT);
                tagTxP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

                crossBgP.setColor(light ? 0xE6F6F7FA : 0xDC151A25);
                crossEdgeP.setStyle(Paint.Style.STROKE);
                crossEdgeP.setStrokeWidth(1f * k);
                crossEdgeP.setColor(light ? 0x20000000 : 0x3680A4D8);
                crossTxP.setColor(light ? 0xFF232833 : 0xFFE3ECFA);
                crossTxP.setTextSize(9.5f * k * Main.FONT);
                crossTxP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

                wxP.setStrokeCap(Paint.Cap.ROUND);
                // Semilla determinista de gotas/copos normalizados (0..1)
                int seed = 1337;
                for (int i = 0; i < N_DROPS; i++) {
                    seed = seed * 1103515245 + 12345;
                    px[i] = ((seed >>> 16) & 0x7fff) / 32768f;
                    seed = seed * 1103515245 + 12345;
                    py[i] = ((seed >>> 16) & 0x7fff) / 32768f;
                    seed = seed * 1103515245 + 12345;
                    ps[i] = 0.65f + (((seed >>> 16) & 0x7fff) / 32768f) * 0.75f;
                    seed = seed * 1103515245 + 12345;
                    pl[i] = 0.70f + (((seed >>> 16) & 0x7fff) / 32768f) * 0.65f;
                }
            }

            void setWeatherMode(int mode) {
                wxMode = mode;
                boolean needAnim = mode == WX_RAIN || mode == WX_STORM || mode == WX_SNOW || mode == WX_CLOUD || mode == WX_FOG;
                if (needAnim && !paused) startWxAnim();
                else stopWxAnim();
                invalidate();
            }

            void setPaused(boolean p) {
                paused = p;
                if (p) stopWxAnim();
                else if (wxMode == WX_RAIN || wxMode == WX_STORM || wxMode == WX_SNOW || wxMode == WX_CLOUD || wxMode == WX_FOG) startWxAnim();
            }

            private void startWxAnim() {
                if (wxAnimOn) return;
                wxAnimOn = true;
                lastWxMs = SystemClock.uptimeMillis();
                removeCallbacks(wxTick);
                postDelayed(wxTick, 32L);
            }

            private void stopWxAnim() {
                wxAnimOn = false;
                removeCallbacks(wxTick);
            }

            @Override protected void onDetachedFromWindow() {
                stopWxAnim();
                super.onDetachedFromWindow();
            }

            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                if (w <= 0 || h <= 0) return;
                sunP.setShader(new RadialGradient(w * 0.80f, h * 0.14f, Math.max(w, h) * 0.48f,
                    new int[]{light ? 0x66FFD670 : 0x55FFBE4F, light ? 0x26FFE299 : 0x1CFFBE4F, 0x00FFD670},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                int fc = light ? 0x00F4F6FA : 0x008A98AE;
                fogP.setShader(new LinearGradient(0, h * 0.16f, 0, h * 0.64f,
                    new int[]{fc, fc | ((light ? 0x78 : 0x38) << 24), fc | ((light ? 0x55 : 0x22) << 24), fc},
                    new float[]{0f, 0.35f, 0.70f, 1f}, Shader.TileMode.CLAMP));
            }

            private void stepWeather(float dt) {
                wxPhase += dt;
                if (wxMode == WX_RAIN || wxMode == WX_STORM) {
                    float spd = wxMode == WX_STORM ? 1.85f : 1.35f;
                    float wind = -0.14f - Math.max(-0.18f, Math.min(0.18f, userYaw * 0.005f));
                    for (int i = 0; i < N_DROPS; i++) {
                        py[i] += spd * ps[i] * dt;
                        px[i] += wind * ps[i] * dt;
                        if (py[i] > 1.05f) { py[i] -= 1.12f; px[i] = (px[i] + 0.37f) % 1f; }
                        if (px[i] < -0.05f) px[i] += 1.10f;
                        if (px[i] > 1.05f) px[i] -= 1.10f;
                    }
                } else if (wxMode == WX_SNOW) {
                    for (int i = 0; i < N_DROPS; i++) {
                        py[i] += 0.24f * ps[i] * dt;
                        px[i] += (float) Math.sin(wxPhase * 1.4f + i) * 0.035f * dt;
                        if (py[i] > 1.04f) { py[i] -= 1.08f; }
                        if (px[i] < 0f) px[i] += 1f; else if (px[i] > 1f) px[i] -= 1f;
                    }
                }
            }

            private void drawWeatherFx(Canvas c, float w, float h) {
                if (wxMode == WX_NONE) return;
                if (wxMode == WX_SUN) {
                    // Sol cálido con halo suave y rayos diagonales sutiles en la parte superior derecha
                    c.drawRect(0, 0, w, h * 0.65f, sunP);
                    wxP.setStyle(Paint.Style.FILL);
                    wxP.setColor(light ? 0x66FFE08A : 0x55FFD166);
                    c.drawCircle(w * 0.80f, h * 0.14f, 16f * k, wxP);
                    wxP.setStyle(Paint.Style.STROKE);
                    wxP.setColor(light ? 0x22FFD56B : 0x1EFFD166);
                    wxP.setStrokeWidth(14f * k);
                    c.drawLine(w * 0.80f, h * 0.14f, w * 0.42f, h * 0.52f, wxP);
                    wxP.setStrokeWidth(9f * k);
                    c.drawLine(w * 0.80f, h * 0.14f, w * 0.62f, h * 0.56f, wxP);
                } else if (wxMode == WX_NIGHT) {
                    // Noche despejada: luna sutil y estrellas discretas en el cielo superior
                    wxP.setStyle(Paint.Style.FILL);
                    wxP.setColor(light ? 0x5564748B : 0xBBDBEAFE);
                    for (int i = 0; i < 18; i++) {
                        float sx = px[i] * w, sy = py[i] * h * 0.34f + 8f * k;
                        c.drawCircle(sx, sy, (1.0f + (i % 3) * 0.45f) * k, wxP);
                    }
                    wxP.setColor(light ? 0x4464748B : 0x99E2ECFF);
                    c.drawCircle(w * 0.82f, h * 0.15f, 11f * k, wxP);
                } else if (wxMode == WX_CLOUD) {
                    // Nubes translúcidas desplazándose lentamente por el cielo
                    wxP.setStyle(Paint.Style.FILL);
                    wxP.setColor(light ? 0x52FFFFFF : 0x2494A3B8);
                    for (int i = 0; i < 5; i++) {
                        float cw = w * (0.22f + (i % 3) * 0.08f);
                        float cx = ((px[i] + wxPhase * (0.014f + (i % 2) * 0.006f)) % 1.3f - 0.15f) * w;
                        float cy = h * (0.09f + (i % 3) * 0.075f);
                        rf.set(cx - cw * 0.5f, cy - 11f * k, cx + cw * 0.5f, cy + 11f * k);
                        c.drawRoundRect(rf, 11f * k, 11f * k, wxP);
                    }
                } else if (wxMode == WX_FOG) {
                    // Niebla suave flotando sobre el horizonte de la vía
                    c.drawRect(0, h * 0.16f, w, h * 0.64f, fogP);
                    wxP.setStyle(Paint.Style.FILL);
                    wxP.setColor(light ? 0x44FFFFFF : 0x1ECBD5E1);
                    for (int i = 0; i < 4; i++) {
                        float cw = w * 0.48f;
                        float cx = ((px[i] + wxPhase * 0.02f) % 1.4f - 0.2f) * w;
                        float cy = h * (0.28f + i * 0.085f);
                        rf.set(cx - cw * 0.5f, cy - 12f * k, cx + cw * 0.5f, cy + 12f * k);
                        c.drawRoundRect(rf, 12f * k, 12f * k, wxP);
                    }
                } else if (wxMode == WX_RAIN || wxMode == WX_STORM) {
                    boolean storm = wxMode == WX_STORM;
                    // Relámpago atmosférico sutil en tormenta cada ~5.5 s
                    if (storm) {
                        float cyc = wxPhase % 5.6f;
                        if (cyc < 0.14f || (cyc > 0.22f && cyc < 0.30f)) {
                            wxP.setStyle(Paint.Style.FILL);
                            wxP.setColor(light ? 0x38FFFFFF : 0x2CDCEBFF);
                            c.drawRect(0, 0, w, h * 0.55f, wxP);
                        }
                    }
                    // Gotas de lluvia cayendo en diagonal sobre la carretera 3D
                    wxP.setStyle(Paint.Style.STROKE);
                    wxP.setColor(light ? (storm ? 0x80476285 : 0x6C4F6E94) : (storm ? 0x92B8D8FF : 0x7CA6CCFA));
                    float slant = -5.5f * k - Math.max(-8f, Math.min(8f, userYaw * 0.22f)) * k;
                    int count = storm ? N_DROPS : 46;
                    for (int i = 0; i < count; i++) {
                        float x0 = px[i] * w;
                        float y0 = py[i] * h;
                        float len = (storm ? 22f : 16f) * k * pl[i];
                        wxP.setStrokeWidth((storm ? 1.5f : 1.25f) * k * ps[i]);
                        c.drawLine(x0, y0, x0 + slant, y0 + len, wxP);
                    }
                    // Pequeñas salpicaduras ovaladas al caer gotas sobre el piso de la vía
                    wxP.setStrokeWidth(1.0f * k);
                    wxP.setColor(light ? 0x444F6E94 : 0x489AC4F5);
                    for (int i = 0; i < 10; i++) {
                        float sp = (wxPhase * 2.2f + i * 0.37f) % 1f;
                        float sx = (0.18f + px[i + 12] * 0.64f) * w;
                        float sy = (0.58f + py[i + 12] * 0.34f) * h;
                        float rr = (2f + sp * 7f) * k;
                        wxP.setAlpha(Math.round((1f - sp) * (light ? 85 : 95)));
                        rf.set(sx - rr, sy - rr * 0.35f, sx + rr, sy + rr * 0.35f);
                        c.drawOval(rf, wxP);
                    }
                } else if (wxMode == WX_SNOW) {
                    wxP.setStyle(Paint.Style.FILL);
                    wxP.setColor(light ? 0xCCFFFFFF : 0xBBEEF6FF);
                    for (int i = 0; i < 52; i++) {
                        float x0 = px[i] * w, y0 = py[i] * h;
                        c.drawCircle(x0, y0, (1.6f + pl[i] * 1.9f) * k, wxP);
                    }
                }
            }

            void setLabels(String main, boolean real, String cross) {
                mainTxt = main != null ? main : "";
                realGeom = real;
                crossTxt = cross != null ? cross : "";
                invalidate();
            }

            void setUserCarTilt(float yaw) {
                if (Math.abs(userYaw - yaw) > 0.6f) { userYaw = yaw; invalidate(); }
            }

            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;

                drawWeatherFx(c, w, h);

                if (userBmp != null && !userBmp.isRecycled()) {
                    // Imagen del vehículo con tamaño contenido y bien centrada dentro de los carriles 3D
                    float maxW = Math.min(w * 0.54f, h * 0.52f);
                    float maxH = h * 0.39f;
                    float sc = Math.min(maxW / Math.max(1f, userBmp.getWidth()), maxH / Math.max(1f, userBmp.getHeight()));
                    float dw = userBmp.getWidth() * sc, dh = userBmp.getHeight() * sc;
                    float sway = Math.max(-w * 0.04f, Math.min(w * 0.04f, userYaw * 0.35f * k));
                    float tilt = Math.max(-4.5f, Math.min(4.5f, userYaw * 0.14f));
                    float bottomY = h * 0.965f;
                    c.save();
                    c.translate(w * 0.50f + sway, bottomY - dh * 0.5f);
                    c.rotate(tilt);
                    rf.set(-dw * 0.5f, -dh * 0.5f, dw * 0.5f, dh * 0.5f);
                    c.drawBitmap(userBmp, null, rf, bmpP);
                    c.restore();
                }

                // Etiqueta discreta arriba-izquierda con calle actual (libre del carro grande abajo)
                if (mainTxt.length() > 0) {
                    String txt = mainTxt.length() > 24 ? mainTxt.substring(0, 23) + "…" : mainTxt;
                    float tw = tagTxP.measureText(txt);
                    float ph = 18.5f * k, pw = tw + 14f * k;
                    float rx = 10f * k, ry = 8f * k;
                    rf.set(rx, ry, rx + pw, ry + ph);
                    c.drawRoundRect(rf, ph * 0.5f, ph * 0.5f, tagBgP);
                    Paint.FontMetrics fm = tagTxP.getFontMetrics();
                    tagTxP.setColor(realGeom ? (light ? 0xFF2B313C : 0xFFDCE4F2) : (light ? 0xFF666D7A : 0xFF9EA6B5));
                    c.drawText(txt, rx + 7f * k, ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f, tagTxP);
                }

                // Próximo cruce adelante (discreto arriba-derecha de la vista 3D)
                if (crossTxt.length() > 0) {
                    String txt = "↱ " + (crossTxt.length() > 20 ? crossTxt.substring(0, 19) + "…" : crossTxt);
                    float tw = crossTxP.measureText(txt);
                    float ph = 18.5f * k, pw = tw + 14f * k;
                    float rx = w - pw - 10f * k, ry = 8f * k;
                    rf.set(rx, ry, rx + pw, ry + ph);
                    c.drawRoundRect(rf, ph * 0.5f, ph * 0.5f, crossBgP);
                    c.drawRoundRect(rf, ph * 0.5f, ph * 0.5f, crossEdgeP);
                    Paint.FontMetrics fm = crossTxP.getFontMetrics();
                    c.drawText(txt, rx + 7f * k, ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f, crossTxP);
                }
            }
        }
    }

    private static int blendColor(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int aa = (a >>> 24) & 255, ar = (a >>> 16) & 255, ag = (a >>> 8) & 255, ab = a & 255;
        int ba = (b >>> 24) & 255, br = (b >>> 16) & 255, bg = (b >>> 8) & 255, bb = b & 255;
        return ((Math.round(aa + (ba - aa) * t)) << 24)
            | ((Math.round(ar + (br - ar) * t)) << 16)
            | ((Math.round(ag + (bg - ag) * t)) << 8)
            | Math.round(ab + (bb - ab) * t);
    }

    // ───────────────────────── Miniatura para la galería de Temas ─────────────────────────

    static final class Thumb extends View {
        boolean selected;
        private final float k;
        private final boolean portrait, light;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Path road = new Path();

        Thumb(Context c, float scale, boolean portrait, boolean light) {
            super(c);
            this.k = scale;
            this.portrait = portrait;
            this.light = light;
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            int h = Math.round(w * (portrait ? 1.42f : 0.586f));
            setMeasuredDimension(w, Math.max(40, h));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = 11f * k;
            p.setStyle(Paint.Style.FILL);
            p.setColor(base(light));
            rf.set(0, 0, w, h);
            c.drawRoundRect(rf, rad, rad, p);

            // Izquierda: reloj + carriles minimalistas + SUV blanco 3D
            float cxCar = portrait ? w * 0.50f : w * 0.27f;
            float clkY = portrait ? h * 0.16f : h * 0.34f;
            p.setColor(light ? 0xFF22262E : 0xFFF2F4F8);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            p.setTextSize(h * (portrait ? 0.10f : 0.17f));
            c.drawText("09:40", cxCar, clkY, p);

            float rt = portrait ? h * 0.24f : h * 0.48f;
            float rb = portrait ? h * 0.56f : h * 0.88f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * k);
            p.setColor(light ? 0xFF6B7280 : 0xFF7B8599);
            c.drawLine(cxCar - w * 0.08f, rt, cxCar - w * 0.19f, rb, p);
            c.drawLine(cxCar + w * 0.08f, rt, cxCar + w * 0.19f, rb, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFF3F5F8);
            float cw = w * (portrait ? 0.20f : 0.16f), ch = cw * 1.18f;
            float cyCar = (rt + rb) * 0.56f;
            rf.set(cxCar - cw * 0.5f, cyCar - ch * 0.5f, cxCar + cw * 0.5f, cyCar + ch * 0.5f);
            c.drawRoundRect(rf, cw * 0.24f, cw * 0.24f, p);
            p.setColor(0xFF1F242D);
            rf.set(cxCar - cw * 0.36f, cyCar - ch * 0.34f, cxCar + cw * 0.36f, cyCar + ch * 0.08f);
            c.drawRoundRect(rf, cw * 0.12f, cw * 0.12f, p);

            // Derecha: velocímetro curvo en «L» + minireproductor
            float rx = portrait ? w * 0.12f : w * 0.54f;
            float rw = portrait ? w * 0.76f : w * 0.40f;
            float ry = portrait ? h * 0.60f : h * 0.16f;
            float rh = portrait ? h * 0.24f : h * 0.56f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.3f * k);
            p.setColor(light ? 0xFF7A818E : 0xFF7D8799);
            road.reset();
            road.moveTo(rx + rw * 0.12f, ry + rh);
            road.lineTo(rx + rw * 0.78f, ry + rh);
            road.quadTo(rx + rw, ry + rh, rx + rw, ry + rh * 0.72f);
            road.lineTo(rx + rw, ry + rh * 0.08f);
            road.lineTo(rx + rw * 0.78f, ry);
            c.drawPath(road, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(light ? 0xFF1D2129 : 0xFFFFFFFF);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
            p.setTextSize(h * (portrait ? 0.13f : 0.26f));
            c.drawText("0", rx + rw * 0.45f, ry + rh * 0.54f, p);

            float py = ry + rh + h * 0.05f;
            float ph = h * 0.14f;
            p.setColor(tile(light));
            rf.set(rx + rw * 0.08f, py, rx + rw * 0.26f, py + ph);
            c.drawRoundRect(rf, 3 * k, 3 * k, p);
            rf.set(rx + rw * 0.32f, py + ph * 0.45f, rx + rw * 0.94f, py + ph * 0.95f);
            c.drawRoundRect(rf, 3 * k, 3 * k, p);

            if (selected) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f * k); p.setColor(Main.RED);
                rf.set(1.2f * k, 1.2f * k, w - 1.2f * k, h - 1.2f * k);
                c.drawRoundRect(rf, rad, rad, p);
            }
        }
    }
}
