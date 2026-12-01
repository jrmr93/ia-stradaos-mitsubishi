package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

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
 * Tema premium «Autopilot Pro» (Cluster 2.5D estilo Tesla/ADAS de nivel OEM).
 *
 * Izquierda: barra vertical de testigos, ícono de volante/GPS, señal de límite
 * con pulso de exceso,
 * velocímetro digital grande, barra animada de potencia/regeneración y
 * reproductor compacto con progreso.
 * Derecha: motor 2.5D a 60 FPS (VSync) con 0 % CPU detenido:
 * - Curvas suavizadas (Chaikin splines) y encadenamiento continuo de la vía
 * principal
 * - 3 bandas de profundidad atmosférica para calles transversales, derivaciones
 * e intersecciones
 * - Carriles reales (lanes), pasos peatonales/líneas de pare automáticos en
 * cruces y etiqueta de próxima calle
 * - Caché en memoria + disco para vías OSM online (0 ms en rutas frecuentes) y
 * soporte OfflineMap (.map)
 * - 5 carrocerías HD multicapa × 6 acabados metálicos + faros nocturnos, freno
 * LED y direccionales dinámicas
 */
final class Autopilot {
    private Autopilot() {
    }

    private Autopilot() {
    }

    static final String ID = "autopilot";

    // ── colores (oscuro / claro) ──
    static int base(boolean l) {
        return l ? 0xFFE9ECF0 : 0xFF07080B;
    }

    // ── estilos y acabados de vehículo integrados ──
    static final String[] BODY_IDS = { "sedan", "suv", "hatch", "pickup", "sport" };
    static final String[] BODY_NAMES = { "Sedán", "SUV", "Hatchback", "Pickup", "Deportivo" };
    static final String[] COLOR_IDS = { "silver", "white", "obsidian", "blue", "red", "emerald" };
    static final String[] COLOR_NAMES = { "Plata titanio", "Blanco perla", "Negro grafito", "Azul eléctrico",
            "Rojo carmesí", "Verde esmeralda" };

    static int glass(boolean l) {
        return l ? 0xFFF5F7FA : 0xFF12141A;

    static String body(String v) {
        if (v != null)
            for (String s : BODY_IDS)
                if (s.equals(v))
                    return s;
        return "sedan";
    }

    static int glassEdge(boolean l) {
        return l ? 0x22000000 : 0x18FFFFFF;

    static String color(String v) {
        if (v != null)
            for (String s : COLOR_IDS)
                if (s.equals(v))
                    return s;
        return "silver";
    }

    static int pill(boolean l) {
        return l ? 0xFFF4F6F9 : 0xFF13151C;
    }

    // ── colores (oscuro / claro) ──
    static int base(boolean l) {
        return l ? 0xFFE9ECF1 : 0xFF06080C;
    }

    static int glass(boolean l) {
        return l ? 0xFFF5F7FB : 0xFF11141B;
    }

    static int glassEdge(boolean l) {
        return l ? 0x22000000 : 0x1AFFFFFF;
    }

    static int pill(boolean l) {
        return l ? 0xFFF4F6FA : 0xFF12151D;
    }

    static int pillEdge(boolean l) {
        return l ? 0x20000000 : 0x1AFFFFFF;
    }

    static int pillIcon(boolean l) {
        return l ? 0xFF32363E : 0xFFC8CDD6;
    }

    static int soft(boolean l) {
        return l ? 0x10000000 : 0x16FFFFFF;
    }

    static int tile(boolean l) {
        return l ? 0xFFE3E7EE : 0xFF1B1F29;
    }

    static int pillEdge(boolean l) {
        return l ? 0x20000000 : 0x1AFFFFFF;
    }

    static int pillIcon(boolean l) {
        return l ? 0xFF32363E : 0xFFC8CCD4;
    }

    static int soft(boolean l) {
        return l ? 0x10000000 : 0x16FFFFFF;
    }

    static int tile(boolean l) {
        return l ? 0xFFE3E6EB : 0xFF1C1F27;
    }

    static void paint(Canvas c, float w, float h, boolean light, int accent) {
        c.drawColor(base(light));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        float u = Math.max(w, h);
        // Sutil brillo ambiental sobre la zona derecha (carretera) y un toque superior
        int glow = light ? 0xFFFFFFFF : 0xFF12232B;
        p.setShader(new RadialGradient(w * 0.72f, h * 0.56f, u * 0.52f,
                new int[] { Aurora.a(glow, light ? 0.55f : 0.45f), Aurora.a(glow, 0f) }, null, Shader.TileMode.CLAMP));
        // Atmósfera sutil en la zona de carretera (derecha) y horizonte
        int glow = light ? 0xFFFFFFFF : 0xFF0F2634;
        p.setShader(new RadialGradient(w * 0.72f, h * 0.42f, Math.max(1f, u * 0.56f),
                new int[] { Aurora.a(glow, light ? 0.62f : 0.52f), Aurora.a(glow, 0f) }, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.25f, h * 0.15f, u * 0.55f,
                new int[] { Aurora.a(accent, light ? 0.04f : 0.06f), Aurora.a(accent, 0f) }, null,
                Shader.TileMode.CLAMP));
        // Toque sutil inferior en la pista
        int floorGlow = light ? 0xFFDCE6F2 : 0xFF102A26;
        p.setShader(new RadialGradient(w * 0.72f, h * 0.78f, Math.max(1f, u * 0.36f),
                new int[] { Aurora.a(floorGlow, light ? 0.42f : 0.30f), Aurora.a(floorGlow, 0f) }, null,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        // Brillo muy discreto del acento del usuario arriba a la izquierda
        p.setShader(new RadialGradient(w * 0.22f, h * 0.14f, Math.max(1f, u * 0.52f),
                new int[] { Aurora.a(accent, light ? 0.04f : 0.06f), Aurora.a(accent, 0f) }, null,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
    }

    static int grain(boolean light) {
        return light ? 2 : 3;
    }

    static int grain(boolean light) {
        return light ? 2 : 3;
    }

    // ───────────────────────── Barra superior: ◀ P R N D ▶
    // ─────────────────────────
    // ───────────────────────── Barra superior: ◀ P R N D ▶
    // ─────────────────────────

    static final class GearBar extends View {
        private final float k;
        private final boolean light;
        private boolean moving;
        private int turnDir; // -1 izq, 0 recto, 1 der
        private int turnDir; // -1 izq, 0 recto, 1 der
        private float blinkVal; // 0..1 pulso suave de direccional
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ap = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private final RectF rf = new RectF();
        private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        private final Typeface norm = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
        private static final String[] GEARS = { "P", "R", "N", "D" };
        private static final String[] GEARS = { "P", "R", "N", "D" };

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
                if (turnDir == 0)
                    blinkVal = 0f;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {

        void setTurnPulse(int dir, float pulse) {
            float p = dir == 0 ? 0f : Math.max(0f, Math.min(1f, pulse));
            if (turnDir != dir || Math.abs(blinkVal - p) > 0.04f) {
                turnDir = dir;
                blinkVal = p;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0)
                return;
            if (w <= 0 || h <= 0)
                return;
            float cy = h * 0.5f;
            float textSz = Math.min(h * 0.50f, 15.5f * k);
            tp.setTextSize(textSz);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) * 0.5f;
            float step = Math.min(w * 0.12f, 22f * k);
            float step = Math.min(w * 0.125f, 23f * k);
            float x0 = w * 0.5f - step * 1.5f;
            int activeIdx = moving ? 3 : 0; // D si avanza, P si detenido
            int activeCol = light ? 0xFF14171E : 0xFFFFFFFF;
            int dimCol = light ? 0xFF9EA4AE : 0xFF474C57;
            int dimCol = light ? 0xFF9EA4AE : 0xFF454B58;

            // Píldora sutil detrás de la marcha activa
            float ax = x0 + activeIdx * step;
            float pr = Math.min(h * 0.36f, 12.5f * k);
            pillP.setColor(light ? 0x16000000 : 0x1CFFFFFF);
            rf.set(ax - pr, cy - pr, ax + pr, cy + pr);
            c.drawRoundRect(rf, pr * 0.55f, pr * 0.55f, pillP);

            for (int i = 0; i < 4; i++) {
                tp.setTypeface(i == activeIdx ? bold : norm);
                tp.setColor(i == activeIdx ? activeCol : dimCol);
                c.drawText(GEARS[i], x0 + i * step, ty, tp);
            }
            // Flechas direccionales izquierda / derecha
            float aw = 13f * k, ah = 10f * k;
            float lx = x0 - step * 1.45f;
            float rx = x0 + step * 4.45f;
            drawArrow(c, lx, cy, aw, ah, true, turnDir < 0);
            drawArrow(c, rx, cy, aw, ah, false, turnDir > 0);
            // Flechas direccionales izquierda / derecha con pulso suave sincronizado
            float aw = 14f * k, ah = 10.5f * k;
            float lx = x0 - step * 1.48f;
            float rx = x0 + step * 4.48f;
            drawArrow(c, lx, cy, aw, ah, true, turnDir < 0 ? (blinkVal > 0.05f ? blinkVal : 1f) : 0f);
            drawArrow(c, rx, cy, aw, ah, false, turnDir > 0 ? (blinkVal > 0.05f ? blinkVal : 1f) : 0f);
        }

        private void drawArrow(Canvas c, float cx, float cy, float w, float h, boolean left, boolean on) {

        private void drawArrow(Canvas c, float cx, float cy, float w, float h, boolean left, float glow) {
            if (glow > 0.05f) {
                ap.setStyle(Paint.Style.FILL);
                ap.setColor(Aurora.a(0xFF2FE673, 0.28f * glow));
                c.drawCircle(cx, cy, w * 0.72f, ap);
            }
            ap.setStyle(Paint.Style.FILL);
            ap.setColor(on ? 0xFF2FE673 : (light ? 0xFFBEC4CE : 0xFF283A2F));
            int offCol = light ? 0xFFBEC4CE : 0xFF25352B;
            ap.setColor(glow > 0.05f ? blendColor(offCol, 0xFF2FE673, glow) : offCol);
            float hw = w * 0.5f, hh = h * 0.5f, stemH = h * 0.24f;
            arrow.reset();
            if (left) {
                arrow.moveTo(cx - hw, cy);
                arrow.lineTo(cx, cy - hh);
                arrow.lineTo(cx, cy - stemH);
                arrow.lineTo(cx + hw, cy - stemH);
                arrow.lineTo(cx + hw, cy + stemH);
                arrow.lineTo(cx, cy + stemH);
                arrow.lineTo(cx, cy + hh);
            } else {
                arrow.moveTo(cx + hw, cy);
                arrow.lineTo(cx, cy - hh);
                arrow.lineTo(cx, cy - stemH);
                arrow.lineTo(cx - hw, cy - stemH);
                arrow.lineTo(cx - hw, cy + stemH);
                arrow.lineTo(cx, cy + stemH);
                arrow.lineTo(cx, cy + hh);
            }
            arrow.close();
            c.drawPath(arrow, ap);
        }
    }

    // ───────────────────────── Testigos verticales (borde izquierdo)
    // ─────────────────────────
    // ───────────────────────── Testigos verticales (borde izquierdo)
    // ─────────────────────────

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

        void setStates(boolean isParked, boolean hasGps, boolean isNight, boolean hasObd, boolean hasObdWarn,
                boolean isNav) {

        void setStates(boolean isParked, boolean hasGps, boolean isNight, boolean hasObd, boolean hasObdWarn,
                boolean isNav) {
            if (parked != isParked || gpsOk != hasGps || nightMode != isNight
                    || obdOk != hasObd || obdWarn != hasObdWarn || navOn != isNav) {
                parked = isParked;
                gpsOk = hasGps;
                nightMode = isNight;
                obdOk = hasObd;
                obdWarn = hasObdWarn;
                navOn = isNav;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0)
                return;
            if (w <= 0 || h <= 0)
                return;
            float cx = w * 0.5f;
            int n = 5;
            float step = Math.min(h / (n + 0.5f), 34f * k);
            float y0 = (h - step * (n - 1)) * 0.5f;
            float r = Math.min(w * 0.34f, 9.5f * k);
            int off = light ? 0xFFADB3BD : 0xFF3E444F;

            // 1. Freno / P (detenido)
            drawBrake(c, cx, y0, r, parked ? (light ? 0xFF555C68 : 0xFF9EA5B2) : off);
            // 2. Luces / Modo noche
            drawHeadlight(c, cx, y0 + step, r, nightMode ? 0xFF2FE673 : off);
            // 3. GPS / Satélite
            drawGps(c, cx, y0 + step * 2, r, gpsOk ? 0xFF3A9BFF : off);
            // 4. Ruta activa
            drawRoute(c, cx, y0 + step * 3, r, navOn ? 0xFF27D6C5 : off);
            // 5. Motor / OBD
            drawEngine(c, cx, y0 + step * 4, r, obdWarn ? 0xFFFF4D4F : obdOk ? 0xFFFFB22E : off);
        }

        private void drawBrake(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * k);
            p.setColor(col);
            c.drawCircle(cx, cy, r * 0.65f, p);
            rf.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rf, 145, 70, false, p);
            c.drawArc(rf, -35, 70, false, p);
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(r * 0.95f);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText("P", cx, cy - (fm.ascent + fm.descent) * 0.5f, p);
        }

        private void drawHeadlight(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * k);
            p.setColor(col);
            rf.set(cx - r * 0.25f, cy - r * 0.65f, cx + r * 0.95f, cy + r * 0.65f);
            c.drawArc(rf, -90, 180, true, p);
            for (int i = -1; i <= 1; i++) {
                float yy = cy + i * r * 0.42f;
                c.drawLine(cx - r * 0.95f, yy + r * 0.14f, cx - r * 0.35f, yy, p);
            }
        }

        private void drawGps(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * k);
            p.setColor(col);
            c.drawCircle(cx, cy, r * 0.65f, p);
            c.drawLine(cx, cy - r, cx, cy - r * 0.55f, p);
            c.drawLine(cx, cy + r * 0.55f, cx, cy + r, p);
            c.drawLine(cx - r, cy, cx - r * 0.55f, cy, p);
            c.drawLine(cx + r * 0.55f, cy, cx + r, cy, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, r * 0.24f, p);
        }

        private void drawRoute(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * k);
            p.setColor(col);
            c.drawLine(cx - r * 0.55f, cy + r * 0.75f, cx - r * 0.2f, cy - r * 0.75f, p);
            c.drawLine(cx + r * 0.55f, cy + r * 0.75f, cx + r * 0.2f, cy - r * 0.75f, p);
            c.drawLine(cx, cy + r * 0.55f, cx, cy + r * 0.15f, p);
            c.drawLine(cx, cy - r * 0.2f, cx, cy - r * 0.55f, p);
        }

        private void drawEngine(Canvas c, float cx, float cy, float r, int col) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * k);
            p.setColor(col);
            rf.set(cx - r * 0.75f, cy - r * 0.45f, cx + r * 0.75f, cy + r * 0.55f);
            c.drawRoundRect(rf, r * 0.22f, r * 0.22f, p);
            c.drawLine(cx - r * 0.35f, cy - r * 0.75f, cx + r * 0.35f, cy - r * 0.75f, p);
            c.drawLine(cx, cy - r * 0.75f, cx, cy - r * 0.45f, p);
        }
    }

    // ───────────────────────── Volante Autopilot + Señal de límite
    // ─────────────────────────
    // ───────────────────────── Volante Autopilot + Señal de límite
    // ─────────────────────────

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
            if (active != on) {
                active = on;
                invalidate();
            }
            if (active != on) {
                active = on;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {

        void setAngle(float deg) {
            float d = Math.max(-36f, Math.min(36f, deg));
            if (Math.abs(angleDeg - d) > 0.6f) {
                angleDeg = d;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2.5f * k;
            if (r <= 2)
                return;
            if (r <= 2)
                return;
            c.save();
            c.rotate(angleDeg, cx, cy);
            int col = active ? 0xFF3395FF : (light ? 0xFFA4AAB5 : 0xFF474E5B);
            if (active) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x1E3395FF);
                c.drawCircle(cx, cy, r, p);
                p.setStyle(Paint.Style.STROKE);
            }
            p.setColor(col);
            p.setStrokeWidth(2.6f * k);
            c.drawCircle(cx, cy, r, p);
            p.setStrokeWidth(2.1f * k);
            c.drawLine(cx - r * 0.85f, cy - r * 0.12f, cx + r * 0.85f, cy - r * 0.12f, p);
            c.drawLine(cx, cy, cx, cy + r * 0.88f, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, r * 0.22f, p);
            p.setStyle(Paint.Style.STROKE);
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
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(0xFFD92626);
            pulseP.setStyle(Paint.Style.STROKE);
            pulseP.setColor(0x88FF3B30);
            tp.setColor(0xFF14161A);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        }

        void setLimit(int kmhOrMph) {
            if (limit != kmhOrMph) {
            setLimit(kmhOrMph, false);
        }

        void setLimit(int kmhOrMph, boolean over) {
            if (limit != kmhOrMph || overspeed != over) {
                limit = kmhOrMph;
                overspeed = over && limit > 0;
                setVisibility(limit > 0 ? VISIBLE : INVISIBLE);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            if (limit <= 0)
                return;

        @Override
        protected void onDraw(Canvas c) {
            if (limit <= 0)
                return;
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 1.5f * k;
            if (r <= 2)
                return;
            float r = Math.min(cx, cy) - 2.5f * k;
            if (r <= 2)
                return;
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

    // ───────────────────────── Barra horizontal de potencia / velocidad / RPM
    // ─────────────────────────
    // ───────────────────────── Barra horizontal animada de potencia / regeneración
    // ─────────────────────────

    static final class PowerBar extends View {
        private final float k;
        private final boolean light;
        private float frac; // 0..1
        private float tgtFrac, dispFrac; // 0..1 potencia hacia la derecha
        private float tgtRegen, dispRegen; // 0..1 desaceleración/regeneración hacia la izquierda
        private boolean alert;
        private boolean animating;
        private long lastMs;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        private final Runnable tick=new Runnable(){public void run(){long now=SystemClock.uptimeMillis();float dt=lastMs>0?Math.min(0.08f,Math.max(0.005f,(now-lastMs)/1000f)):0.016f;lastMs=now;float a=Math.min(1f,dt*10f);dispFrac+=(tgtFrac-dispFrac)*a;dispRegen+=(tgtRegen-dispRegen)*a;boolean more=Math.abs(tgtFrac-dispFrac)>0.004f||Math.abs(tgtRegen-dispRegen)>0.004f;if(!more){dispFrac=tgtFrac;dispRegen=tgtRegen;animating=false;}invalidate();if(more){if(Build.VERSION.SDK_INT>=16)postOnAnimation(this);else postDelayed(this,16);}}};

        PowerBar(Context c, float scale, boolean light) {
            super(c);
            this.k = scale;
            this.light = light;
        }

        void setValue(float fraction, boolean highAlert) {
            setValue(fraction, 0f, highAlert);
        }

        void setValue(float fraction, float regenFraction, boolean highAlert) {
            float f = Math.max(0f, Math.min(1f, fraction));
            if (Math.abs(f - frac) > 0.005f || alert != highAlert) {
                frac = f;
            float rg = Math.max(0f, Math.min(1f, regenFraction));
            if (Math.abs(f - tgtFrac) > 0.005f || Math.abs(rg - tgtRegen) > 0.005f || alert != highAlert) {
                tgtFrac = f;
                tgtRegen = rg;
                alert = highAlert;
                invalidate();
                if (!animating) {
                    animating = true;
                    lastMs = SystemClock.uptimeMillis();
                    if (Build.VERSION.SDK_INT >= 16) postOnAnimation(tick);
                    else postDelayed(tick, 16);
                }
            }
        }

        @Override
        protected void onDraw(Canvas c) {

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0)
                return;
            float mid = w * 0.36f;
            fillP.setShader(new LinearGradient(mid, 0, w, 0,
                    light ? new int[] { 0xFF1F2733, 0xFF2874E8, 0xFFFF5A36 }
                            : new int[] { 0xFFF0F4FA, 0xFF5AB8FF, 0xFFFF5252 },
                    new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0)
                return;
            if (w <= 0 || h <= 0)
                return;
            float cy = h * 0.5f;
            float barH = Math.max(2.5f * k, h * 0.34f);
            float barH = Math.max(2.8f * k, h * 0.36f);
            float r = barH * 0.5f;
            // Fondo de la barra (línea fina completa como en el cluster Tesla)
            p.setColor(light ? 0x26000000 : 0x33FFFFFF);
            rf.set(0, cy - barH * 0.4f, w, cy + barH * 0.4f);
            // Fondo de la barra
            p.setColor(light ? 0x24000000 : 0x2EFFFFFF);
            rf.set(0, cy - barH * 0.42f, w, cy + barH * 0.42f);
            c.drawRoundRect(rf, r, r, p);
            // Marca divisoria al 40 % (zona regeneración / crucero)
            // Marca divisoria (izquierda = desaceleración/regen, derecha = potencia)
            float mid = w * 0.36f;
            p.setColor(light ? 0x44000000 : 0x55FFFFFF);
            c.drawRect(mid - 0.7f * k, cy - barH * 1.15f, mid + 0.7f * k, cy + barH * 1.15f, p);
            // Tramo activo desde la marca hacia la derecha
            float fillW = (w - mid) * frac;
            if (fillW > 1f) {
                p.setColor(alert ? 0xFFFF4D4F : (light ? 0xFF1A1E26 : 0xFFF2F4F8));
                rf.set(mid, cy - barH * 0.65f, mid + fillW, cy + barH * 0.65f);
                p.setColor(light ? 0x48000000 : 0x5AFFFFFF);
                c.drawRect(mid - 0.8f * k, cy - barH * 1.2f, mid + 0.8f * k, cy + barH * 1.2f, p);
                // Barra verde de desaceleración hacia la izquierda
                float regW = mid * dispRegen;
                if (regW > 1f) {
                    p.setColor(0xFF2FE673);
                    rf.set(mid - regW, cy - barH * 0.65f, mid, cy + barH * 0.65f);
                    c.drawRoundRect(rf, r, r, p);
                }
                // Barra de potencia hacia la derecha
                float fillW = (w - mid) * dispFrac;
                if (fillW > 1f) {
                    rf.set(mid, cy - barH * 0.68f, mid + fillW, cy + barH * 0.68f);
                    if (alert) {
                        p.setColor(0xFFFF4D4F);
                        c.drawRoundRect(rf, r, r, p);
                    } else {
                        c.drawRoundRect(rf, r, r, fillP);
                    }
                }
            }
        }

        // ───────────────────────── Vista 2.5D de Carretera + Vehículo en Tiempo Real
        // ─────────────────────────
        // ───────────────────────── Vista 2.5D de Carretera + Vehículo en Tiempo Real
        // (60 FPS) ─────────────────────────

        static final class RoadView extends View {
            interface OnRoadInfo {
                void onRoadInfo(int mapMaxSpeedKmh, String streetName);
            }

            private static final int SAMPLES = 24;
            private static final long FRAME_MS = 33L; // ~30 FPS solo en movimiento
            private static final float CAR_Z = 14.5f; // profundidad Z (m) exactamente bajo el vehículo en pantalla
            private static final int SAMPLES = 28;
            private static final float CAR_Z = 14.5f; // profundidad Z (m) exactamente bajo el vehículo
            private static final float NEAR_Z = 4.6f; // plano cercano (borde inferior del lienzo)
            private static final float FAR_Z = 185f; // horizonte
            private static final float FAR_Z = 190f; // horizonte

            // Caché estático en memoria para vías online (evita re-descargar al cambiar
            // claro/oscuro o volver de Ajustes)
            // Caché estático en memoria para vías online (evita re-descargar al cambiar
            // claro/oscuro o volver de Ajustes)
            private static volatile ArrayList<OfflineMap.RoadPoly> sOnlineRoads;
            private static volatile double sOnlineLat = Double.NaN, sOnlineLon = Double.NaN;
        private static final String[] OVERPASS_URLS = {
                "https://overpass-api.de/api/interpreter?data=",
                "https://overpass.kumi.systems/api/interpreter?data=",
                "https://maps.mail.ru/osm/tools/overpass/api/interpreter?data="
            "https://overpass-api.de/api/interpreter?data=",
            "https://overpass.kumi.systems/api/interpreter?data=",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter?data="
        };

            private final Context appCtx;
            private final float k;
            private final boolean light;
            private final int accent;
            private final OnRoadInfo infoCb;
            private final Handler handler = new Handler(Looper.getMainLooper());

            // Estado GPS e interpolación suave (con predicción ligera entre fixes de 1 Hz)
            // Referencias opcionales para sincronizar intermitentes y ángulo de volante con
            // el cluster
            private GearBar linkedGearBar;
            private SteerBadge linkedSteer;

            // Estado GPS e interpolación suavizada (filtro 1 Hz → 60 Hz)
            private boolean hasFix;
            private double tgtLat, tgtLon, dispLat, dispLon, prevLat, prevLon;
            private float tgtBearing, dispBearing;
            private float tgtKmh, dispKmh, prevKmh;
            private float yawRateDegPerSec; // curvatura reactiva cuando no hay ruta ni vías cargadas
            private float smoothYaw; // °/s suavizado (para giro, cámara y direccionales)
            private float smoothDecel; // km/h por segundo (positivo = frenando)
            private float camSpeedZoom; // 0..1 apertura sutil de cámara con la velocidad
            private float camAheadShift; // desplazamiento sutil de cámara hacia el lado del giro
            private long lastTickMs, lastGpsMs;
            private float scrollMeters;
            private boolean tickerOn;
            private boolean overspeed;
            private int navTurnDir;
            private int activeBlinkDir; // -1 izq, 0 apagado, 1 der

            // Geometría de vías cercanas (OfflineMap .map u online Overpass OSM en segundo
            // plano)
            // Geometría de vías cercanas (OfflineMap .map u online Overpass OSM + caché en
            // disco)
            private volatile ArrayList<OfflineMap.RoadPoly> cachedRoads;
            private volatile boolean roadsFromOnline;
            private volatile boolean roadsFromDisk;
            private double queryLat = Double.NaN, queryLon = Double.NaN;
            private volatile boolean querying;
            private volatile long lastOnlineErrMs;
            private int lastReportedLimit;
            private String lastReportedStreet = "";
            private String sourceTag = "GPS";
            private String roadLabel = "";
            private int currentLanes = 2;

            // Desfase GPS → eje de vía principal (en metros) para alinear con precisión las
            // intersecciones
            // Desfase GPS → eje de vía principal (en metros) para alinear con precisión las
            // intersecciones
            private double snapOffE, snapOffN;
            // Qué índices de cachedRoads conforman la vía principal encadenada (para no
            // duplicarlos en transversales)
            private boolean[] mainRoadFlags = new boolean[400];
            // Próxima calle transversal con nombre detectada adelante
            private boolean[] mainRoadFlags = new boolean[420];
            private String crossStreetName;
            private float crossLabelX, crossLabelY;
            private final float[] crosswalkZ = new float[3];
            private int crosswalkCount;

            // Imagen del carro (vista trasera Tesla por defecto o foto del vehículo del
            // usuario)
            // Imagen del carro (5 estilos × 6 acabados o foto del usuario)
            private Bitmap userCarBmp;
            private boolean userCarCutout;
            private boolean useUserPhoto;
            private final String bodyStyle;
            private final String carColor;
            private Bitmap builtInCar;
            private int builtInCarW, builtInCarH;

            // Objetos gráficos reutilizables (0 asignaciones en onDraw)
            private final Paint roadGlowP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            private final Paint crossFillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint roadWarnP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            private final Paint crossFillFarP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossFillMidP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossFillNearP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossEdgeFarP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossEdgeMidP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossEdgeNearP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossCenterP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crosswalkP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint edgeHaloP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint edgeLineP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint dashP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint laneDashP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fadeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint carP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final Paint shadowP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint brakeGlowP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint blinkGlowP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint beamP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tagBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tagTxP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossTagBgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossTagEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint crossTagTxP = new Paint(Paint.ANTI_ALIAS_FLAG);

            private final Path roadFill = new Path();
            private final Path leftEdge = new Path();
            private final Path rightEdge = new Path();
            private final Path crossFillPath = new Path();
            private final Path crossEdgePath = new Path();
            private final Path crossFillFar = new Path();
            private final Path crossFillMid = new Path();
            private final Path crossFillNear = new Path();
            private final Path crossEdgeFar = new Path();
            private final Path crossEdgeMid = new Path();
            private final Path crossEdgeNear = new Path();
            private final Path crossCenterPath = new Path();
            private final Path beamPath = new Path();
            private final RectF carDst = new RectF();
            private final RectF tagRect = new RectF();

            // Buffers pre-alocados para la proyección 2.5D de la vía principal
            private final float[] latX = new float[SAMPLES];
            private final float[] fwdZ = new float[SAMPLES];
            private final float[] sxL = new float[SAMPLES];
            private final float[] syL = new float[SAMPLES];
            private final float[] sxR = new float[SAMPLES];
            private final float[] syR = new float[SAMPLES];
            private final float[] sxC = new float[SAMPLES];
            private final float[] syC = new float[SAMPLES];

            // Buffers reutilizables para encadenar segmentos de vía principal y proyectar
            // transversales
            private final double[] chainPts = new double[192]; // hasta 96 pares (lat, lon)
            private final float[] rawX = new float[96];
            private final float[] rawZ = new float[96];
            // Buffers reutilizables para encadenamiento, Chaikin y transversales
            private final double[] chainPts = new double[200]; // hasta 100 pares (lat, lon)
            private final float[] rawX = new float[100];
            private final float[] rawZ = new float[100];
            private final float[] chX = new float[204];
            private final float[] chZ = new float[204];
            private final float[] sideX = new float[128];
            private final float[] sideZ = new float[128];
            private final float[] sideSmX = new float[256];
            private final float[] sideSmZ = new float[256];

            private final Runnable frameTick=new Runnable(){public void run(){if(!tickerOn)return;long now=SystemClock.uptimeMillis();float dt=lastTickMs>0?Math.min(0.12f,Math.max(0.008f,(now-lastTickMs)/1000f)):0.033f;lastTickMs=now;boolean needMore=stepAnimation(dt);invalidate();if(needMore&&isAttached()){handler.postDelayed(this,FRAME_MS);}else{tickerOn=false;}}};
            private final Runnable frameTick=new Runnable(){public void run(){if(!tickerOn)return;long now=SystemClock.uptimeMillis();float dt=lastTickMs>0?Math.min(0.08f,Math.max(0.005f,(now-lastTickMs)/1000f)):0.016f;lastTickMs=now;boolean needMore=stepAnimation(dt);invalidate();if(needMore&&isAttached()){scheduleNextFrame();}else{tickerOn=false;}}};

        RoadView(Context c, float scale, boolean light, int accent,
                Bitmap userCar, boolean userCutout, boolean preferUserPhoto, OnRoadInfo cb) {
                 Bitmap userCar, boolean userCutout, boolean preferUserPhoto,
                 String bodyStyle, String carColor, OnRoadInfo cb) {
            super(c);
            this.appCtx = c.getApplicationContext();
            this.k = scale > 0 ? scale : 1f;
            this.light = light;
            this.accent = accent;
            this.userCarBmp = userCar;
            this.userCarCutout = userCutout;
            this.useUserPhoto = preferUserPhoto && userCar != null;
            this.bodyStyle = body(bodyStyle);
            this.carColor = color(carColor);
            this.infoCb = cb;

            crossFillP.setStyle(Paint.Style.FILL);
            crossFillP.setColor(light ? 0xE8B8C3D2 : 0xE8283448);
            // 3 bandas de profundidad para calles transversales y derivaciones
            crossFillFarP.setStyle(Paint.Style.FILL);
            crossFillFarP.setColor(light ? 0x70B7C2D1 : 0x721C2535);
            crossFillMidP.setStyle(Paint.Style.FILL);
            crossFillMidP.setColor(light ? 0xC4B7C2D1 : 0xCC243044);
            crossFillNearP.setStyle(Paint.Style.FILL);
            crossFillNearP.setColor(light ? 0xF0B4C0D0 : 0xF22B3950);

            crossEdgeP.setStyle(Paint.Style.STROKE);
            crossEdgeP.setStrokeCap(Paint.Cap.ROUND);
            crossEdgeP.setStrokeJoin(Paint.Join.ROUND);
            crossEdgeP.setColor(light ? 0xCC586C86 : 0xCC7397C8);
            crossEdgeFarP.setStyle(Paint.Style.STROKE);
            crossEdgeFarP.setStrokeCap(Paint.Cap.ROUND);
            crossEdgeFarP.setColor(light ? 0x505E738E : 0x555E80AD);

            crossEdgeMidP.setStyle(Paint.Style.STROKE);
            crossEdgeMidP.setStrokeCap(Paint.Cap.ROUND);
            crossEdgeMidP.setColor(light ? 0xA8576D88 : 0xA86E95C7);

            crossEdgeNearP.setStyle(Paint.Style.STROKE);
            crossEdgeNearP.setStrokeCap(Paint.Cap.ROUND);
            crossEdgeNearP.setColor(light ? 0xE64B627E : 0xEB84B0E6);

            crossCenterP.setStyle(Paint.Style.STROKE);
            crossCenterP.setStrokeCap(Paint.Cap.ROUND);
            crossCenterP.setColor(light ? 0x66FFFFFF : 0x45B4CCE8);
            crossCenterP.setColor(light ? 0x6AFFFFFF : 0x4CBAD4F2);

            crosswalkP.setStyle(Paint.Style.FILL);
            crosswalkP.setColor(light ? 0x88FFFFFF : 0x62E6F2FF);

            edgeHaloP.setStyle(Paint.Style.STROKE);
            edgeHaloP.setStrokeCap(Paint.Cap.ROUND);
            edgeHaloP.setStrokeJoin(Paint.Join.ROUND);
            edgeHaloP.setColor(light ? 0x44217BF4 : 0x552988FF);

            edgeLineP.setStyle(Paint.Style.STROKE);
            edgeLineP.setStrokeCap(Paint.Cap.ROUND);
            edgeLineP.setStrokeJoin(Paint.Join.ROUND);
            edgeLineP.setColor(light ? 0xFF217BF4 : 0xFF4CA8FF);

            dashP.setStyle(Paint.Style.STROKE);
            dashP.setStrokeCap(Paint.Cap.ROUND);
            dashP.setColor(light ? 0x441B3146 : 0x45FFFFFF);
            dashP.setColor(light ? 0x461B3146 : 0x48FFFFFF);

            tagBgP.setColor(light ? 0xCCFFFFFF : 0xAA141820);
            laneDashP.setStyle(Paint.Style.STROKE);
            laneDashP.setStrokeCap(Paint.Cap.ROUND);
            laneDashP.setColor(light ? 0x80FFFFFF : 0x70FFFFFF);

            tagBgP.setColor(light ? 0xD8FFFFFF : 0xB8111620);
            tagTxP.setColor(light ? 0xFF3A414E : 0xFFB8C0CE);
            tagTxP.setTextSize(10.5f * k * Main.FONT);
            tagTxP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

            crossTagBgP.setColor(light ? 0xE0FFFFFF : 0xD8151C28);
            crossTagTxP.setColor(light ? 0xFF1F2733 : 0xFFDCE6F7);
            crossTagBgP.setColor(light ? 0xECFFFFFF : 0xE4121926);
            crossTagEdgeP.setStyle(Paint.Style.STROKE);
            crossTagEdgeP.setStrokeWidth(1f * k);
            crossTagEdgeP.setColor(light ? 0x26000000 : 0x3A7DA8E0);
            crossTagTxP.setColor(light ? 0xFF1C2430 : 0xFFE3ECFA);
            crossTagTxP.setTextSize(9.5f * k * Main.FONT);
            crossTagTxP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        }

            void bindCluster(GearBar gb, SteerBadge sb) {
                this.linkedGearBar = gb;
                this.linkedSteer = sb;
            }

            float getDecelFraction() {
                return Math.max(0f, Math.min(1f, smoothDecel / 12f));
            }

            private boolean isAttached() {
                return android.os.Build.VERSION.SDK_INT >= 19 ? isAttachedToWindow() : getWindowToken() != null;
                return Build.VERSION.SDK_INT >= 19 ? isAttachedToWindow() : getWindowToken() != null;
            }

        @Override
        protected void onAttachedToWindow() {

            private void scheduleNextFrame() {
                if (Build.VERSION.SDK_INT >= 16)
                    postOnAnimation(frameTick);
                else
                    handler.postDelayed(frameTick, 16L);
            }

            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (dispKmh >= 1.5f || tgtKmh >= 1.5f)
                    startTicker();
                if (dispKmh >= 1.5f || tgtKmh >= 1.5f || activeBlinkDir != 0)
                    startTicker();
            }

        @Override
        protected void onDetachedFromWindow() {

            @Override
            protected void onDetachedFromWindow() {
                stopTicker();
                super.onDetachedFromWindow();
            }

            void startTicker() {
                if (tickerOn || !isAttached())
                    return;
                if (tickerOn || !isAttached())
                    return;
                tickerOn = true;
                lastTickMs = SystemClock.uptimeMillis();
                removeCallbacks(frameTick);
                handler.removeCallbacks(frameTick);
                handler.postDelayed(frameTick, FRAME_MS);
                scheduleNextFrame();
            }

            void stopTicker() {
                tickerOn = false;
                removeCallbacks(frameTick);
                handler.removeCallbacks(frameTick);
            }

            void setSpeed(float kmh, boolean ok) {
                setDrivingState(kmh, ok, navTurnDir, overspeed);
            }

        void setDrivingState(float kmh, boolean ok, int navTurn, boolean isOverspeed) {
            float newTgt = ok ? Math.max(0f, kmh) : 0f;
            float delta = prevKmh - newTgt;
            if (delta > 0.6f) smoothDecel = smoothDecel * 0.45f + Math.min(18f, delta * 1.4f) * 0.55f;
            else smoothDecel *= 0.6f;
            prevKmh = tgtKmh;
            tgtKmh = ok ? Math.max(0f, kmh) : 0f;
            if (tgtKmh >= 1.5f || Math.abs(tgtKmh - dispKmh) > 0.4f) {
            tgtKmh = newTgt;
            navTurnDir = navTurn;
            overspeed = isOverspeed;
            if (tgtKmh >= 1.5f || Math.abs(tgtKmh - dispKmh) > 0.4f || navTurnDir != 0 || smoothDecel > 0.5f) {
                startTicker();
            } else {
                dispKmh = 0f;
                invalidate();
            }
        }

            void setPosition(double lat, double lon, float bearing, float kmh) {
                long now = SystemClock.uptimeMillis();
                float dtGps = lastGpsMs > 0 ? Math.max(0.2f, Math.min(5f, (now - lastGpsMs) / 1000f)) : 1f;
                float dtGps = lastGpsMs > 0 ? Math.max(0.2f, Math.min(4f, (now - lastGpsMs) / 1000f)) : 1f;
                lastGpsMs = now;

                if (!hasFix) {
                    hasFix = true;
                    dispLat = tgtLat = prevLat = lat;
                    dispLon = tgtLon = prevLon = lon;
                    if (!Float.isNaN(bearing))
                        dispBearing = tgtBearing = normDeg(bearing);
                    if (!Float.isNaN(bearing))
                        dispBearing = tgtBearing = normDeg(bearing);
                } else {
                    prevLat = tgtLat;
                    prevLon = tgtLon;
                    tgtLat = lat;
                    tgtLon = lon;
                    float newB = bearing;
                    if (Float.isNaN(newB)) {
                        double moved = haversineM(prevLat, prevLon, lat, lon);
                        if (moved > 2.2)
                            newB = (float) bearingDeg(prevLat, prevLon, lat, lon);
                        if (moved > 2.0)
                            newB = (float) bearingDeg(prevLat, prevLon, lat, lon);
                    }
                    if (!Float.isNaN(newB)) {
                        float nb = normDeg(newB);
                        float diff = angleDiff(tgtBearing, nb);
                        tgtBearing = nb;
                        float instYaw = Math.max(-35f, Math.min(35f, diff / dtGps));
                        yawRateDegPerSec = yawRateDegPerSec * 0.55f + instYaw * 0.45f;
                        float instYaw = Math.max(-42f, Math.min(42f, diff / dtGps));
                        smoothYaw = smoothYaw * 0.50f + instYaw * 0.50f;
                    } else {
                        yawRateDegPerSec *= 0.7f;
                        smoothYaw *= 0.65f;
                    }
                }
                if (kmh >= 0f) {
                    float delta = tgtKmh - kmh;
                    if (delta > 0.6f)
                        smoothDecel = smoothDecel * 0.5f + Math.min(18f, delta / dtGps) * 0.5f;
                    else
                        smoothDecel *= 0.65f;
                    prevKmh = tgtKmh;
                    tgtKmh = kmh;
                }
                maybeQueryRoads(lat, lon);
                startTicker();
                invalidate();
            }

            // ── Carga dual de vías: OfflineMap (.map) → Caché en memoria → Caché en disco
            // → Overpass OSM ──

            private void maybeQueryRoads(final double lat, final double lon) {
                final OfflineMap om = LiveMapView.fileMap;
                if (om != null) {
                    if (querying)
                        return;
                    if (!Double.isNaN(queryLat) && !roadsFromOnline && haversineM(queryLat, queryLon, lat, lon) < 85.0)
                        return;
                    querying = true;
                    queryLat = lat;
                    queryLon = lon;
                    new Thread(new Runnable() {
                        public void run() {
                            try {
                                ArrayList<OfflineMap.RoadPoly> list = om.nearbyRoads(lat, lon, 300.0);
                                if (list != null && !list.isEmpty()) {
                                    cachedRoads = list;
                                    roadsFromOnline = false;
                                    roadsFromDisk = false;
                                    postInvalidate();
                                    return;
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                querying = false;
                            }
                            // Si el archivo .map no cubre esta zona, usar consulta online OSM ligera
                            fetchOnlineRoads(lat, lon);
                            fetchOnlineOrDiskRoads(lat, lon);
                        }
                    }, "autopilot-roads").start();
                    return;
                }

                // Sin mapa offline .map: reutilizar caché en memoria o descargar vías cercanas
                // (radio 650 m cada 340 m)
                ArrayList<OfflineMap.RoadPoly> mem = sOnlineRoads;
                if (mem != null && !Double.isNaN(sOnlineLat) && haversineM(sOnlineLat, sOnlineLon, lat, lon) < 340.0) {
                    if (cachedRoads != mem) {
                        cachedRoads = mem;
                        roadsFromOnline = true;
                        queryLat = sOnlineLat;
                        queryLon = sOnlineLon;
                    }
                    return;
                }
                if (querying)
                    return;
                if (SystemClock.uptimeMillis() - lastOnlineErrMs < 15000L)
                    return;
                if (!Double.isNaN(queryLat) && roadsFromOnline && haversineM(queryLat, queryLon, lat, lon) < 340.0)
                    return;
                fetchOnlineRoads(lat, lon);
                fetchOnlineOrDiskRoads(lat, lon);
            }

        private void fetchOnlineRoads(final double lat, final double lon) {

            private void fetchOnlineOrDiskRoads(final double lat, final double lon) {
                if (querying)
                    return;
                querying = true;
                queryLat = lat;
                queryLon = lon;
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            // 1. Revisar caché local en disco (rutas diarias cargan en < 5 ms sin internet)
                            String cachedJson = readDiskCache(appCtx, lat, lon);
                            if (cachedJson != null) {
                                ArrayList<OfflineMap.RoadPoly> list = parseOverpassJson(cachedJson);
                                if (!list.isEmpty()) {
                                    sOnlineRoads = list;
                                    sOnlineLat = lat;
                                    sOnlineLon = lon;
                                    cachedRoads = list;
                                    roadsFromOnline = true;
                                    roadsFromDisk = true;
                                    postInvalidate();
                                    return;
                                }
                            }
                            // 2. Consultar Overpass OSM con backoff de 15 s si falló recientemente
                            if (SystemClock.uptimeMillis() - lastOnlineErrMs < 15000L)
                                return;
                            String q = String.format(Locale.US,
                                    "[out:json][timeout:10];way[\"highway\"~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$\"](around:650,%.5f,%.5f);out tags geom;",
                                    lat, lon);
                            String enc = URLEncoder.encode(q, "UTF-8");
                            byte[] raw = null;
                            for (int m = 0; m < OVERPASS_URLS.length && raw == null; m++) {
                                try {
                                    raw = Net.get(OVERPASS_URLS[m] + enc, 9500);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    raw = Net.get(OVERPASS_URLS[m] + enc, 9500);
                                } catch (Throwable ignored) {
                                }
                            }
                            if (raw == null || raw.length == 0) {
                                lastOnlineErrMs = SystemClock.uptimeMillis();
                                return;
                            }
                            ArrayList<OfflineMap.RoadPoly> list = parseOverpassJson(new String(raw, "UTF-8"));
                            String json = new String(raw, "UTF-8");
                            ArrayList<OfflineMap.RoadPoly> list = parseOverpassJson(json);
                            sOnlineRoads = list;
                            sOnlineLat = lat;
                            sOnlineLon = lon;
                            cachedRoads = list;
                            roadsFromOnline = true;
                            roadsFromDisk = false;
                            if (!list.isEmpty())
                                writeDiskCache(appCtx, lat, lon, raw);
                            postInvalidate();
                        } catch (Throwable ignored) {
                            lastOnlineErrMs = SystemClock.uptimeMillis();
                        } finally {
                            querying = false;
                        }
                    }
                }, "autopilot-osm").start();
            }
        },"autopilot-osm").start();
    }

    private static ArrayList<OfflineMap.RoadPoly> parseOverpassJson(String json) {
        ArrayList<OfflineMap.RoadPoly> out = new ArrayList<OfflineMap.RoadPoly>();
        try {
            JSONObject root = new JSONObject(json);
            JSONArray els = root.optJSONArray("elements");
            if (els == null)
                return out;
            int n = Math.min(els.length(), 420);
            for (int i = 0; i < n; i++) {
                JSONObject el = els.optJSONObject(i);
                if (el == null)
                    continue;
                JSONArray geom = el.optJSONArray("geometry");
                if (geom == null || geom.length() < 2)
                    continue;
                int gl = geom.length();
                double[] pts = new double[gl * 2];
                for (int g = 0; g < gl; g++) {
                    JSONObject pt = geom.optJSONObject(g);
                    if (pt == null) {
                        pts = null;
                        break;

    private static File diskCacheFile(Context c, double lat, double lon) {
        File dir = new File(c.getCacheDir(), "ap_roads");
        if (!dir.exists())
            dir.mkdirs();
        int gx = (int) Math.round(lat * 220.0); // celda ~500 m
        int gy = (int) Math.round(lon * 220.0);
        return new File(dir, "r_" + gx + "_" + gy + ".json");
    }

    private static String readDiskCache(Context c, double lat, double lon) {
        try {
            File f = diskCacheFile(c, lat, lon);
            if (!f.exists() || f.length() <= 16)
                return null;
            if (System.currentTimeMillis() - f.lastModified() > 14L * 86400000L)
                return null;
            byte[] buf = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            try {
                int off = 0, rd;
                while (off < buf.length && (rd = in.read(buf, off, buf.length - off)) > 0)
                    off += rd;
            } finally {
                in.close();
            }
            return new String(buf, "UTF-8");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeDiskCache(Context c, double lat, double lon, byte[] raw) {
            try {
                File f = diskCacheFile(c, lat, lon);
                FileOutputStream out = new FileOutputStream(f);
                try { out.write(raw); } finally { out.close(); }
                // Limita el caché en disco a 28 zonas más recientes (~2 MB máximo)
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
                    pts[g * 2] = pt.optDouble("lat", 0);
                    pts[g * 2 + 1] = pt.optDouble("lon", 0);
                }
                if (pts == null)
                    continue;
                JSONObject tags = el.optJSONObject("tags");
                int rc = 3;
                short maxSp = 0;
                String name = null;
                if (tags != null) {
                    String hw = tags.optString("highway", "");
                    int c = OfflineMap.roadClass(hw);
                    if (c >= 0)
                        rc = c;
                    name = tags.optString("name", null);
                    if (name == null || name.length() == 0)
                        name = tags.optString("ref", null);
                    String ms = tags.optString("maxspeed", null);
                    if (ms != null && ms.length() > 0)
                        maxSp = OfflineMap.parseMaxSpeedKmh(ms);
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
                    int rc = 3;
                    short maxSp = 0;
                    int lanes = 0;
                    String name = null;
                    if (tags != null) {
                        String hw = tags.optString("highway", "");
                        int c = OfflineMap.roadClass(hw);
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
                out.add(new OfflineMap.RoadPoly(pts, rc, maxSp, name));
            }
        }catch(

    Throwable ignored)
    {
    }catch(
    Throwable ignored)
    { }return out;
    }return out;}

    private boolean stepAnimation(float dt) {
        float lerp = Math.min(1f, dt * 6.5f);
        boolean moving = false;
        if (hasFix) {
            // Predicción suave entre fixes GPS (1 Hz) para que las calles transversales
            // fluyan a 30 FPS
            long ageMs = SystemClock.uptimeMillis() - lastGpsMs;
            if (dispKmh >= 2.0f && ageMs < 1400L) {
                double stepM = (dispKmh / 3.6) * dt;
                double rad = Math.toRadians(dispBearing);
                double cosLat = Math.max(0.15, Math.cos(Math.toRadians(tgtLat)));
                tgtLat += (Math.cos(rad) * stepM) / 111320.0;
                tgtLon += (Math.sin(rad) * stepM) / (111320.0 * cosLat);
        // ── Física suavizada a 60 FPS (predicción entre GPS de 1 Hz + cámara dinámica + direccionales) ──

    private boolean stepAnimation(float dt) {
            float lerp = Math.min(1f, dt * 7.5f);
            boolean moving = false;
            if (hasFix) {
                long ageMs = SystemClock.uptimeMillis() - lastGpsMs;
                if (dispKmh >= 2.0f && ageMs < 1350L) {
                    // Decaimiento suave si el GPS tarda un poco en enviar el siguiente fix
                    float decay = ageMs > 950L ? Math.max(0f, 1f - (ageMs - 950L) / 400f) : 1f;
                    double stepM = (dispKmh / 3.6) * dt * decay;
                    double rad = Math.toRadians(dispBearing);
                    double cosLat = Math.max(0.15, Math.cos(Math.toRadians(tgtLat)));
                    tgtLat += (Math.cos(rad) * stepM) / 111320.0;
                    tgtLon += (Math.sin(rad) * stepM) / (111320.0 * cosLat);
                    moving = true;
                }
                double dLa = tgtLat - dispLat, dLo = tgtLon - dispLon;
                if (Math.abs(dLa) > 1e-7 || Math.abs(dLo) > 1e-7) {
                    dispLat += dLa * lerp;
                    dispLon += dLo * lerp;
                    moving = true;
                } else {
                    dispLat = tgtLat;
                    dispLon = tgtLon;
                }
                float bDiff = angleDiff(dispBearing, tgtBearing);
                if (Math.abs(bDiff) > 0.12f) {
                    dispBearing = normDeg(dispBearing + bDiff * Math.min(1f, dt * 8.0f));
                    moving = true;
                } else {
                    dispBearing = tgtBearing;
                }
            }

            float kDiff = tgtKmh - dispKmh;
            if (Math.abs(kDiff) > 0.2f) {
                dispKmh += kDiff * Math.min(1f, dt * 5.5f);
                moving = true;
            } else {
                dispKmh = tgtKmh;
            }
            double dLa = tgtLat - dispLat, dLo = tgtLon - dispLon;
            if (Math.abs(dLa) > 1e-7 || Math.abs(dLo) > 1e-7) {
                dispLat += dLa * lerp;
                dispLon += dLo * lerp;

            // Zoom dinámico de cámara (se abre sutilmente con velocidad) y anticipación al giro
            float tgtZoom = Math.min(1f, dispKmh / 120f);
            if (Math.abs(tgtZoom - camSpeedZoom) > 0.004f) {
                camSpeedZoom += (tgtZoom - camSpeedZoom) * Math.min(1f, dt * 3.5f);
                moving = true;
            }
            float tgtShift = Math.max(-1f, Math.min(1f, smoothYaw / 24f));
            if (Math.abs(tgtShift - camAheadShift) > 0.004f) {
                camAheadShift += (tgtShift - camAheadShift) * Math.min(1f, dt * 4.5f);
                moving = true;
            }

            if (smoothDecel > 0.15f) {
                smoothDecel *= Math.max(0f, 1f - dt * 2.5f);
                moving = true;
            } else {
                dispLat = tgtLat;
                dispLon = tgtLon;
                smoothDecel = 0f;
            }
            float bDiff = angleDiff(dispBearing, tgtBearing);
            if (Math.abs(bDiff) > 0.15f) {
                dispBearing = normDeg(dispBearing + bDiff * Math.min(1f, dt * 7f));

            if (dispKmh >= 1.2f) {
                scrollMeters = (scrollMeters + (dispKmh / 3.6f) * dt) % 10000f;
                moving = true;
            } else {
                dispBearing = tgtBearing;
                smoothYaw *= Math.max(0f, 1f - dt * 4.5f);
                if (Math.abs(smoothYaw) > 0.25f) moving = true;
                else smoothYaw = 0f;
            }

            // Direccionales automáticas: por maniobra de ruta activa o giro pronunciado en movimiento
            int wantBlink = navTurnDir != 0 ? navTurnDir
                : (dispKmh >= 4.5f && Math.abs(smoothYaw) > 8.5f ? (smoothYaw > 0 ? 1 : -1) : 0);
            activeBlinkDir = wantBlink;
            float pulse = activeBlinkDir != 0 ? (float) (0.5 + 0.5 * Math.sin(SystemClock.uptimeMillis() * 0.0105)) : 0f;
            if (linkedGearBar != null) linkedGearBar.setTurnPulse(activeBlinkDir, pulse);
            if (linkedSteer != null) linkedSteer.setAngle(smoothYaw * 1.15f);
            if (activeBlinkDir != 0) moving = true;

            return moving;
        }
        float kDiff = tgtKmh - dispKmh;
        if (Math.abs(kDiff) > 0.25f) {
            dispKmh += kDiff * Math.min(1f, dt * 5f);
            moving = true;
        } else {
            dispKmh = tgtKmh;
        }
        if (dispKmh >= 1.2f) {
            scrollMeters = (scrollMeters + (dispKmh / 3.6f) * dt) % 10000f;
            moving = true;
        } else {
            yawRateDegPerSec *= (1f - Math.min(1f, dt * 4f));
            if (Math.abs(yawRateDegPerSec) > 0.3f)
                moving = true;
        }
        return moving;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0 || h <= 0) return;
            float horizonY = h * 0.14f;
            // Degradado luminoso del carril (amarillo-verde cerca del auto → cian hacia el horizonte)
            // Degradado luminoso principal (amarillo-verde cerca del auto → cian hacia el horizonte)
            if (light) {
                roadGlowP.setShader(new LinearGradient(0, h * 0.94f, 0, horizonY,
                    new int[]{0xDDBCE67C, 0xCC63D9A6, 0xB847C5E8, 0x0047C5E8},
                    new int[]{0xDDBCE67C, 0xCC5CD8A5, 0xB43EC2E8, 0x003EC2E8},
                    new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
                roadWarnP.setShader(new LinearGradient(0, h * 0.94f, 0, horizonY,
                    new int[]{0xDDFFB85C, 0xCCFF6F47, 0xB4FF4747, 0x00FF4747},
                    new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            } else {
                roadGlowP.setShader(new LinearGradient(0, h * 0.94f, 0, horizonY,
                    new int[]{0xDCE2F449, 0xC44FE07A, 0xA81DD4C6, 0x001DD4C6},
                    new int[]{0xE0E0F44A, 0xC64BE07A, 0xA81AD4CA, 0x001AD4CA},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
                roadWarnP.setShader(new LinearGradient(0, h * 0.94f, 0, horizonY,
                    new int[]{0xE0FFAE38, 0xC6FF5E3A, 0xA8FF3B30, 0x00FF3B30},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            }
            // Degradado superior e inferior para fundir la carretera suavemente con el fondo
            int bg = base(light);
            fadeP.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{bg, bg, 0x00000000, 0x00000000, bg},
                new float[]{0f, 0.13f, 0.28f, 0.89f, 1f}, Shader.TileMode.CLAMP));
            shadowP.setShader(new RadialGradient(0, 0, 1f,
                new int[]{light ? 0x44000000 : 0x99000000, 0x00000000}, null, Shader.TileMode.CLAMP));
                new int[]{light ? 0x52000000 : 0xB8000000, 0x00000000}, null, Shader.TileMode.CLAMP));
            brakeGlowP.setShader(new RadialGradient(0, 0, 1f,
                new int[]{0xCCFF2A2A, 0x00FF2A2A}, null, Shader.TileMode.CLAMP));
                new int[]{0xEEFF2222, 0x55FF1A1A, 0x00FF1A1A}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            blinkGlowP.setShader(new RadialGradient(0, 0, 1f,
                new int[]{0xFFFFAE00, 0x77FF9500, 0x00FF9500}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            beamP.setShader(new LinearGradient(0, 0, 0, -h * 0.34f,
                new int[]{0x4CEAF6FF, 0x1CC8EAFF, 0x00C8EAFF}, new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
        }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0)
            return;

    @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

        float cx = w * 0.50f;
        float horizonY = h * 0.13f;
        float focal = Math.min(w * 1.05f, h * 1.18f);
        float camH = 5.3f;
        float laneHalfW = 3.15f;
            // Cámara dinámica: desplaza sutilmente el horizonte al doblar y abre el campo visual a mayor velocidad
            float cx = w * 0.50f - camAheadShift * w * 0.045f;
            float horizonY = h * (0.13f - camSpeedZoom * 0.015f);
            float focal = Math.min(w * 1.05f, h * 1.18f) * (1f - camSpeedZoom * 0.075f);
            float camH = 5.3f + camSpeedZoom * 0.35f;
            float laneHalfW = currentLanes >= 3 ? 3.55f : 3.15f;

        // 1. Construye la línea central de la vía (Ruta → Vías Offline/Online → GPS
        // reactivo)
        boolean realGeom = buildCenterline();
            // 1. Construye y suaviza la línea central de la vía principal
            boolean realGeom = buildCenterline();

        // 2. Calles transversales, bifurcaciones y vías vecinas en perspectiva 2.5D
        // real
        crossStreetName = null;
        ArrayList<OfflineMap.RoadPoly> roads = cachedRoads;
        if (hasFix && roads != null && !roads.isEmpty()) {
            drawCrossRoads(c, roads, cx, horizonY, focal, camH, w, h);
        }
            // 2. Calles transversales, bifurcaciones y vías vecinas en 3 bandas de profundidad 2.5D
            crossStreetName = null;
            crosswalkCount = 0;
            ArrayList<OfflineMap.RoadPoly> roads = cachedRoads;
            if (hasFix && roads != null && !roads.isEmpty()) {
                drawCrossRoads(c, roads, cx, horizonY, focal, camH, w, h);
            }

        // 3. Proyecta la vía principal en perspectiva 2.5D
        int valid = 0;
        roadFill.reset();
        leftEdge.reset();
        rightEdge.reset();
        for (int i = 0; i < SAMPLES; i++) {
            float z = fwdZ[i];
            if (z < 3.2f)
                z = 3.2f;
            float lx = latX[i] - laneHalfW;
            float rx = latX[i] + laneHalfW;
            float sc = focal / z;
            float py = horizonY + camH * sc;
            float pl = cx + lx * sc;
            float pr = cx + rx * sc;
            float pc = cx + latX[i] * sc;
            sxL[valid] = pl;
            syL[valid] = py;
            sxR[valid] = pr;
            syR[valid] = py;
            sxC[valid] = pc;
            syC[valid] = py;
            valid++;
        }
            // 3. Proyecta la vía principal en perspectiva 2.5D
            int valid = 0;
            roadFill.reset();
            leftEdge.reset();
            rightEdge.reset();
            for (int i = 0; i < SAMPLES; i++) {
                float z = fwdZ[i];
                if (z < 3.2f) z = 3.2f;
                float lx = latX[i] - laneHalfW;
                float rx = latX[i] + laneHalfW;
                float sc = focal / z;
                float py = horizonY + camH * sc;
                sxL[valid] = cx + lx * sc; syL[valid] = py;
                sxR[valid] = cx + rx * sc; syR[valid] = py;
                valid++;
            }

        if (valid >= 2) {
            // Polígono relleno con brillo amarillo-verde-cian
            roadFill.moveTo(sxL[0], syL[0]);
            for (int i = 1; i < valid; i++)
                roadFill.lineTo(sxL[i], syL[i]);
            for (int i = valid - 1; i >= 0; i--)
                roadFill.lineTo(sxR[i], syR[i]);
            roadFill.close();
            c.drawPath(roadFill, roadGlowP);
            if (valid >= 2) {
                // Polígono relleno con brillo ADAS (o tono ámbar/rojo si excede límite)
                roadFill.moveTo(sxL[0], syL[0]);
                for (int i = 1; i < valid; i++) roadFill.lineTo(sxL[i], syL[i]);
                for (int i = valid - 1; i >= 0; i--) roadFill.lineTo(sxR[i], syR[i]);
                roadFill.close();
                c.drawPath(roadFill, overspeed ? roadWarnP : roadGlowP);

            // Marcas sutiles que avanzan proporcionalmente a la velocidad real
            drawMotionMarkers(c, cx, horizonY, focal, camH, laneHalfW);
                // Pasos peatonales y líneas de pare automáticos en las intersecciones detectadas adelante
                drawCrosswalks(c, cx, horizonY, focal, camH, laneHalfW);

            // Bordes azules luminosos (izquierdo y derecho)
            leftEdge.moveTo(sxL[0], syL[0]);
            rightEdge.moveTo(sxR[0], syR[0]);
            for (int i = 1; i < valid; i++) {
                leftEdge.lineTo(sxL[i], syL[i]);
                rightEdge.lineTo(sxR[i], syR[i]);
                // Marcas de carriles interiores (si la vía tiene 2+ carriles) y carriles vecinos en movimiento
                drawMotionMarkers(c, cx, horizonY, focal, camH, laneHalfW);

                // Bordes luminosos ADAS (azules en crucero, ámbar-rojo en exceso de velocidad)
                leftEdge.moveTo(sxL[0], syL[0]);
                rightEdge.moveTo(sxR[0], syR[0]);
                for (int i = 1; i < valid; i++) {
                    leftEdge.lineTo(sxL[i], syL[i]);
                    rightEdge.lineTo(sxR[i], syR[i]);
                }
                edgeHaloP.setColor(overspeed ? 0x55FF453A : (light ? 0x44217BF4 : 0x5A2B8CFF));
                edgeLineP.setColor(overspeed ? 0xFFFF5247 : (light ? 0xFF217BF4 : 0xFF52AEFF));
                edgeHaloP.setStrokeWidth(7.8f * k);
                c.drawPath(leftEdge, edgeHaloP);
                c.drawPath(rightEdge, edgeHaloP);
                edgeLineP.setStrokeWidth(3.0f * k);
                c.drawPath(leftEdge, edgeLineP);
                c.drawPath(rightEdge, edgeLineP);
            }
            edgeHaloP.setStrokeWidth(7.5f * k);
            c.drawPath(leftEdge, edgeHaloP);
            c.drawPath(rightEdge, edgeHaloP);
            edgeLineP.setStrokeWidth(3.0f * k);
            c.drawPath(leftEdge, edgeLineP);
            c.drawPath(rightEdge, edgeLineP);
        }

        // 4. Fundido suave en horizonte y borde inferior
        c.drawRect(0, 0, w, h, fadeP);
            // 4. Fundido atmosférico en horizonte y borde inferior
            c.drawRect(0, 0, w, h, fadeP);

        // 5. Imagen del vehículo al centro del carril
        drawVehicle(c, w, h, cx);
            // 5. Vehículo multicapa + faros nocturnos + luces de freno + direccionales LED
            drawVehicle(c, w, h, cx);

        // 6. Nombre discreto de la próxima calle transversal (si existe)
        if (crossStreetName != null) {
            drawCrossLabel(c, w, h, crossStreetName, crossLabelX, crossLabelY);
            // 6. Nombre discreto de la próxima calle transversal adelante
            if (crossStreetName != null) {
                drawCrossLabel(c, w, h, crossStreetName, crossLabelX, crossLabelY);
            }

            // 7. Etiqueta discreta arriba (calle actual o fuente GPS/Mapa/OSM/Ruta)
            drawSourceBadge(c, w, realGeom);
        }

        // 7. Etiqueta discreta arriba (calle actual o fuente GPS/Mapa/OSM/Ruta)
        drawSourceBadge(c, w, realGeom);
    }
    // ── Construcción, encadenamiento y suavizado Chaikin de la vía principal ──

    /**
     * Rellena latX[0..SAMPLES-1] y fwdZ[0..SAMPLES-1] en metros relativos al
     * vehículo.
     */
    private boolean buildCenterline() {
        snapOffE = 0;
        snapOffN = 0;
        currentLanes = 2;
        for (int i = 0; i < SAMPLES; i++) {
            float u = i / (float) (SAMPLES - 1);
            fwdZ[i] = 6.2f + 178f * (u * u * 0.72f + u * 0.28f);
            fwdZ[i] = 6.0f + 182f * (u * u * 0.72f + u * 0.28f);
            latX[i] = 0f;
        }
        ArrayList<OfflineMap.RoadPoly> roads = cachedRoads;
        int rCount = roads != null ? roads.size() : 0;
        if (rCount > mainRoadFlags.length)
            mainRoadFlags = new boolean[rCount + 64];
        for (int i = 0; i < rCount; i++)
            mainRoadFlags[i] = false;

        // Prioridad 1: Ruta activa (Nav.active)
        Nav.Route r = Nav.active;
        if (hasFix && r != null && r.pts != null && r.pts.length >= 4) {
            if (samplePolylineAhead(r.pts, r.pts.length / 2)) {
                sourceTag = "Ruta";
                roadLabel = r.destName != null ? r.destName : "";
                return true;
            }
        }
        // Prioridad 2: Vía real más cercana (OfflineMap .map o vías OSM online)
        // encadenando tramos continuos
        // Prioridad 2: Vía real más cercana (OfflineMap .map o OSM online/disco)
        // encadenando tramos
        if (hasFix && roads != null && !roads.isEmpty()) {
            int bestIdx = findMatchingRoadIndex(roads);
            if (bestIdx >= 0) {
                OfflineMap.RoadPoly best = roads.get(bestIdx);
                currentLanes = best.lanes > 0 ? best.lanes : (best.roadClass >= 8 ? 3 : best.roadClass >= 5 ? 2 : 1);
                if (best.maxSpeed != lastReportedLimit
                        || (best.name != null && !best.name.equals(lastReportedStreet))) {
                    lastReportedLimit = best.maxSpeed;
                    lastReportedStreet = best.name != null ? best.name : "";
                    if (infoCb != null) {
                        final int sp = lastReportedLimit;
                        final String nm = lastReportedStreet;
                        post(new Runnable() {
                            public void run() {
                                infoCb.onRoadInfo(sp, nm);
                            }
                        });
                    }
                }
                int chainedPts = buildChainedMainRoad(roads, bestIdx);
                if (chainedPts >= 2 && samplePolylineAhead(chainPts, chainedPts)) {
                    sourceTag = roadsFromOnline ? "OSM" : "Mapa";
                    sourceTag = roadsFromOnline ? (roadsFromDisk ? "OSM · Caché" : "OSM") : "Mapa";
                    roadLabel = best.name != null ? best.name : "";
                    return true;
                }
            }
        }
        // Prioridad 3: Carretera reactiva al rumbo GPS (curva suave proporcional al
        // giro)
        // Prioridad 3: Carretera predictiva al giro real (cuando aún no cargan las
        // vías)
        sourceTag = querying ? "Cargando…" : (hasFix ? "GPS" : "Listo");
        roadLabel = "";
        float speedMs = Math.max(4f, dispKmh / 3.6f);
        float radPerSec = (float) Math.toRadians(yawRateDegPerSec);
        float curv = Math.max(-0.012f, Math.min(0.012f, radPerSec / speedMs));
        float speedMs = Math.max(4.5f, dispKmh / 3.6f);
        float radPerSec = (float) Math.toRadians(smoothYaw);
        float curv = Math.max(-0.013f, Math.min(0.013f, radPerSec / speedMs));
        for (int i = 0; i < SAMPLES; i++) {
            float d = Math.max(0f, fwdZ[i] - CAR_Z);
            latX[i] = 0.5f * curv * d * d;
        }
        return false;
    }

    /**
     * Encadena la vía donde circula el vehículo con sus tramos consecutivos hacia
     * adelante (hasta ~185 m),
     * marcándolos en mainRoadFlags[] para que todas las demás vías (transversales y
     * derivaciones) queden separadas.
     */
    private int buildChainedMainRoad(ArrayList<OfflineMap.RoadPoly> roads, int startIdx) {
        OfflineMap.RoadPoly cur = roads.get(startIdx);
        double[] pts = cur.pts;
        int n = pts.length / 2;
        if (n < 2)
            return 0;

    private int buildChainedMainRoad(ArrayList<OfflineMap.RoadPoly> roads, int startIdx) {
            OfflineMap.RoadPoly cur = roads.get(startIdx);
            double[] pts = cur.pts;
            int n = pts.length / 2;
            if (n < 2) return 0;

        double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
        double rad = Math.toRadians(dispBearing);
        double sinH = Math.sin(rad), cosH = Math.cos(rad);
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
            double rad = Math.toRadians(dispBearing);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

        int bestSeg = 0;
        double bestDist2 = 1e9, bestT = 0;
        boolean forward = true;
        for (int i = 0; i < n - 1; i++) {
            double e0 = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat;
            double n0 = (pts[i * 2] - dispLat) * 111320.0;
            double e1 = (pts[(i + 1) * 2 + 1] - dispLon) * 111320.0 * cosLat;
            double n1 = (pts[(i + 1) * 2] - dispLat) * 111320.0;
            double dx = e1 - e0, dy = n1 - n0;
            double len2 = dx * dx + dy * dy;
            double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
            double px = e0 + t * dx, py = n0 + t * dy;
            double d2 = px * px + py * py;
            if (d2 < bestDist2) {
                bestDist2 = d2;
                bestSeg = i;
                bestT = t;
                forward = (dx * sinH + dy * cosH) >= 0;
            int bestSeg = 0;
            double bestDist2 = 1e9, bestT = 0;
            boolean forward = true;
            for (int i = 0; i < n - 1; i++) {
                double e0 = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n0 = (pts[i * 2] - dispLat) * 111320.0;
                double e1 = (pts[(i + 1) * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n1 = (pts[(i + 1) * 2] - dispLat) * 111320.0;
                double dx = e1 - e0, dy = n1 - n0;
                double len2 = dx * dx + dy * dy;
                double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
                double px = e0 + t * dx, py = n0 + t * dy;
                double d2 = px * px + py * py;
                if (d2 < bestDist2) {
                    bestDist2 = d2;
                    bestSeg = i;
                    bestT = t;
                    forward = (dx * sinH + dy * cosH) >= 0;
                }
            }
        }

        mainRoadFlags[startIdx] = true;
        int maxPairs = chainPts.length / 2;
        int outN = 0;
            mainRoadFlags[startIdx] = true;
            int maxPairs = chainPts.length / 2;
            int outN = 0;

        // Incluye un pequeño tramo hacia atrás (para continuidad bajo la parte trasera
        // del carro)
        int backIdx = forward ? bestSeg : bestSeg + 1;
        chainPts[outN * 2] = pts[backIdx * 2];
        chainPts[outN * 2 + 1] = pts[backIdx * 2 + 1];
        outN++;
            int backIdx = forward ? bestSeg : bestSeg + 1;
            chainPts[outN * 2] = pts[backIdx * 2];
            chainPts[outN * 2 + 1] = pts[backIdx * 2 + 1];
            outN++;

        double sLa = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
        double sLo = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
        chainPts[outN * 2] = sLa;
        chainPts[outN * 2 + 1] = sLo;
        outN++;

        int idx = forward ? bestSeg + 1 : bestSeg;
        int step = forward ? 1 : -1;
        double totalDist = 0;
        while (idx >= 0 && idx < n && outN < maxPairs) {
            double la = pts[idx * 2], lo = pts[idx * 2 + 1];
            totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
            chainPts[outN * 2] = la;
            chainPts[outN * 2 + 1] = lo;
            double sLa = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
            double sLo = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
            chainPts[outN * 2] = sLa;
            chainPts[outN * 2 + 1] = sLo;
            outN++;
            if (totalDist > 190.0)
                break;
            idx += step;
        }

        // Encadena tramos siguientes de la misma calle / continuación directa en las
        // intersecciones
        String curName = cur.name;
        int curClass = cur.roadClass;
        for (int hop = 0; hop < 6 && totalDist < 185.0 && outN < maxPairs - 2; hop++) {
            double tipLa = chainPts[(outN - 1) * 2], tipLo = chainPts[(outN - 1) * 2 + 1];
            double prvLa = chainPts[(outN - 2) * 2], prvLo = chainPts[(outN - 2) * 2 + 1];
            double dE = (tipLo - prvLo) * 111320.0 * cosLat;
            double dN = (tipLa - prvLa) * 111320.0;
            double dL = Math.sqrt(dE * dE + dN * dN);
            if (dL < 0.2)
                break;
            double ux = dE / dL, uy = dN / dL;
            int idx = forward ? bestSeg + 1 : bestSeg;
            int step = forward ? 1 : -1;
            double totalDist = 0;
            while (idx >= 0 && idx < n && outN < maxPairs) {
                double la = pts[idx * 2], lo = pts[idx * 2 + 1];
                totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
                chainPts[outN * 2] = la;
                chainPts[outN * 2 + 1] = lo;
                outN++;
                if (totalDist > 195.0) break;
                idx += step;
            }

            int nextIdx = -1;
            boolean nextFwd = true;
            double bestScore = 1e9;
            String curName = cur.name;
            int curClass = cur.roadClass;
            for (int hop = 0; hop < 6 && totalDist < 190.0 && outN < maxPairs - 2; hop++) {
                double tipLa = chainPts[(outN - 1) * 2], tipLo = chainPts[(outN - 1) * 2 + 1];
                double prvLa = chainPts[(outN - 2) * 2], prvLo = chainPts[(outN - 2) * 2 + 1];
                double dE = (tipLo - prvLo) * 111320.0 * cosLat;
                double dN = (tipLa - prvLa) * 111320.0;
                double dL = Math.sqrt(dE * dE + dN * dN);
                if (dL < 0.2) break;
                double ux = dE / dL, uy = dN / dL;

            for (int r = 0; r < roads.size(); r++) {
                if (mainRoadFlags[r])
                    continue;
                OfflineMap.RoadPoly cand = roads.get(r);
                double[] cp = cand.pts;
                int cn = cp.length / 2;
                if (cn < 2)
                    continue;

                // Comprobar extremo inicial (0) y final (cn-1)
                for (int end = 0; end < 2; end++) {
                    int a = end == 0 ? 0 : cn - 1;
                    int b = end == 0 ? 1 : cn - 2;
                    double gap = haversineM(tipLa, tipLo, cp[a * 2], cp[a * 2 + 1]);
                    if (gap > 9.0)
                        continue;
                    double ce = (cp[b * 2 + 1] - cp[a * 2 + 1]) * 111320.0 * cosLat;
                    double cn2 = (cp[b * 2] - cp[a * 2]) * 111320.0;
                    double cl = Math.sqrt(ce * ce + cn2 * cn2);
                    if (cl < 0.2)
                        continue;
                    double dot = (ce * ux + cn2 * uy) / cl;
                    if (dot < 0.55)
                        continue; // giro > ~56° es calle transversal/bifurcación, no continuación
                    double score = (1.0 - dot) * 40.0 + gap;
                    if (curName != null && curName.equals(cand.name))
                        score -= 12.0;
                    score += Math.abs(cand.roadClass - curClass) * 2.0;
                    if (score < bestScore) {
                        bestScore = score;
                        nextIdx = r;
                        nextFwd = (end == 0);
                int nextIdx = -1;
                boolean nextFwd = true;
                double bestScore = 1e9;
                for (int r = 0; r < roads.size(); r++) {
                    if (mainRoadFlags[r]) continue;
                    OfflineMap.RoadPoly cand = roads.get(r);
                    double[] cp = cand.pts;
                    int cn = cp.length / 2;
                    if (cn < 2) continue;
                    for (int end = 0; end < 2; end++) {
                        int a = end == 0 ? 0 : cn - 1;
                        int b = end == 0 ? 1 : cn - 2;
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
                        if (score < bestScore) {
                            bestScore = score;
                            nextIdx = r;
                            nextFwd = (end == 0);
                        }
                    }
                }
                if (nextIdx < 0) break;
                mainRoadFlags[nextIdx] = true;
                OfflineMap.RoadPoly nxt = roads.get(nextIdx);
                if (nxt.name != null && curName == null) curName = nxt.name;
                curClass = nxt.roadClass;
                double[] np = nxt.pts;
                int nn = np.length / 2;
                int k0 = nextFwd ? 1 : nn - 2;
                int ks = nextFwd ? 1 : -1;
                while (k0 >= 0 && k0 < nn && outN < maxPairs) {
                    double la = np[k0 * 2], lo = np[k0 * 2 + 1];
                    totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
                    chainPts[outN * 2] = la;
                    chainPts[outN * 2 + 1] = lo;
                    outN++;
                    if (totalDist > 195.0) break;
                    k0 += ks;
                }
            }
            if (nextIdx < 0)
                break;
            mainRoadFlags[nextIdx] = true;
            OfflineMap.RoadPoly nxt = roads.get(nextIdx);
            if (nxt.name != null && curName == null)
                curName = nxt.name;
            curClass = nxt.roadClass;
            double[] np = nxt.pts;
            int nn = np.length / 2;
            int k0 = nextFwd ? 1 : nn - 2;
            int ks = nextFwd ? 1 : -1;
            while (k0 >= 0 && k0 < nn && outN < maxPairs) {
                double la = np[k0 * 2], lo = np[k0 * 2 + 1];
                totalDist += haversineM(chainPts[(outN - 1) * 2], chainPts[(outN - 1) * 2 + 1], la, lo);
                chainPts[outN * 2] = la;
                chainPts[outN * 2 + 1] = lo;
                outN++;
                if (totalDist > 190.0)
                    break;
                k0 += ks;
            }
            return outN;
        }
        return outN;
    }

    /** Proyecta los puntos de una polilínea (lat,lon) en el marco del vehículo (lateralX, forwardZ). */

    private boolean samplePolylineAhead(double[] pts, int n) {

    private boolean samplePolylineAhead(double[] pts, int n) {
            if (n < 2) return false;
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
            double rad = Math.toRadians(dispBearing);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            // Encuentra el segmento más cercano al carro y determina dirección de avance (+1 o -1)
            int bestSeg = -1;
            double bestDist2 = 1e9;
            double bestT = 0;
            double bestDist2 = 1e9, bestT = 0;
            boolean forward = true;
            for (int i = 0; i < n - 1; i++) {
                double e0 = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n0 = (pts[i * 2] - dispLat) * 111320.0;
                double e1 = (pts[(i + 1) * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n1 = (pts[(i + 1) * 2] - dispLat) * 111320.0;
                double dx = e1 - e0, dy = n1 - n0;
                double len2 = dx * dx + dy * dy;
                double t = len2 > 1e-4 ? Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2)) : 0;
                double px = e0 + t * dx, py = n0 + t * dy;
                double d2 = px * px + py * py;
                if (d2 < bestDist2) {
                    bestDist2 = d2;
                    bestSeg = i;
                    bestT = t;
                    forward = (dx * sinH + dy * cosH) >= 0;
                }
            }
            if (bestSeg < 0 || bestDist2 > 45.0 * 45.0) return false;

            double sLa = pts[bestSeg * 2] + bestT * (pts[(bestSeg + 1) * 2] - pts[bestSeg * 2]);
            double sLo = pts[bestSeg * 2 + 1] + bestT * (pts[(bestSeg + 1) * 2 + 1] - pts[bestSeg * 2 + 1]);
            double baseE = (sLo - dispLon) * 111320.0 * cosLat;
            double baseN = (sLa - dispLat) * 111320.0;
            // Guarda este mismo ajuste para las transversales: así las esquinas calzan exactamente con el carril
            snapOffE = baseE;
            snapOffN = baseN;

            int count = 0;
            // Punto inicial en la parte inferior de pantalla (detrás del carro)
            rawX[count] = 0f;
            rawZ[count] = 5.0f;
            count++;
            // Punto exactamente bajo el vehículo
            rawX[count] = 0f;
            rawZ[count] = CAR_Z;
            count++;
            rawX[count] = 0f; rawZ[count] = 5.0f; count++;
            rawX[count] = 0f; rawZ[count] = CAR_Z; count++;

            int idx = forward ? bestSeg + 1 : bestSeg;
            int step = forward ? 1 : -1;
            while (idx >= 0 && idx < n && count < rawX.length) {
                double e = (pts[idx * 2 + 1] - dispLon) * 111320.0 * cosLat - baseE;
                double nn = (pts[idx * 2] - dispLat) * 111320.0 - baseN;
                float fz = (float) (e * sinH + nn * cosH) + CAR_Z;
                float lx = (float) (e * cosH - nn * sinH);
                if (fz > rawZ[count - 1] + 1.2f) {
                    rawX[count] = lx;
                    rawZ[count] = fz;
                    count++;
                    if (fz > FAR_Z) break;
                }
                idx += step;
            }
            if (count < 3) return false;

            // Remuestrea sobre fwdZ[0..SAMPLES-1] extrapolando suavemente si la vía termina antes del horizonte
            // Suavizado Chaikin en una pasada (elimina quiebres poligonales en curvas y rotondas)
            int smCount = chaikinSmooth(rawX, rawZ, count, chX, chZ);

            int cur = 0;
            for (int i = 0; i < SAMPLES; i++) {
                float z = fwdZ[i];
                while (cur < count - 2 && rawZ[cur + 1] < z) cur++;
                float z0 = rawZ[cur], z1 = rawZ[cur + 1];
                while (cur < smCount - 2 && chZ[cur + 1] < z) cur++;
                float z0 = chZ[cur], z1 = chZ[cur + 1];
                float dz = Math.max(0.1f, z1 - z0);
                float t = (z - z0) / dz;
                if (z > rawZ[count - 1]) {
                    float slope = Math.max(-1.1f, Math.min(1.1f, (rawX[count - 1] - rawX[count - 2]) / Math.max(1f, rawZ[count - 1] - rawZ[count - 2])));
                    latX[i] = rawX[count - 1] + slope * (z - rawZ[count - 1]);
                if (z > chZ[smCount - 1]) {
                    float slope = Math.max(-1.1f, Math.min(1.1f, (chX[smCount - 1] - chX[smCount - 2]) / Math.max(1f, chZ[smCount - 1] - chZ[smCount - 2])));
                    latX[i] = chX[smCount - 1] + slope * (z - chZ[smCount - 1]);
                } else {
                    t = Math.max(0f, Math.min(1f, t));
                    latX[i] = rawX[cur] + (rawX[cur + 1] - rawX[cur]) * t;
                    latX[i] = chX[cur] + (chX[cur + 1] - chX[cur]) * t;
                }
            }
            return true;
        }

    private int findMatchingRoadIndex(ArrayList<OfflineMap.RoadPoly> roads) {
        double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
        double rad = Math.toRadians(dispBearing);
        double sinH = Math.sin(rad), cosH = Math.cos(rad);
        int bestIdx = -1;
        double bestScore = 1e9;
        for (int r = 0; r < roads.size(); r++) {
            OfflineMap.RoadPoly rp = roads.get(r);
            double[] pts = rp.pts;
            int n = pts.length / 2;

    /**
     * Subdivisión Chaikin de 1 pasada sin asignaciones de memoria (preserva inicio
     * y fin).
     */
    private static int chaikinSmooth(float[] inX, float[] inZ, int n, float[] outX, float[] outZ) {
        if (n < 3 || n * 2 > outX.length) {
            for (int i = 0; i < n; i++) {
                outX[i] = inX[i];
                outZ[i] = inZ[i];
            }
            return n;
        }
        int m = 0;
        outX[m] = inX[0];
        outZ[m] = inZ[0];
        m++;
        for (int i = 0; i < n - 1; i++) {
            double e0 = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat;
            double n0 = (pts[i * 2] - dispLat) * 111320.0;
            double e1 = (pts[(i + 1) * 2 + 1] - dispLon) * 111320.0 * cosLat;
            double n1 = (pts[(i + 1) * 2] - dispLat) * 111320.0;
            double dx = e1 - e0, dy = n1 - n0;
            double len2 = dx * dx + dy * dy;
            if (len2 < 1.0)
                continue;
            double t = Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2));
            double px = e0 + t * dx, py = n0 + t * dy;
            double dist = Math.sqrt(px * px + py * py);
            if (dist > 36.0)
                continue;
            double align = Math.abs((dx * sinH + dy * cosH) / Math.sqrt(len2)); // 1 = paralelo al rumbo
            double score = dist + (1.0 - align) * 24.0 - rp.roadClass * 0.8;
            if (score < bestScore) {
                bestScore = score;
                bestIdx = r;
                float ax = inX[i], az = inZ[i], bx = inX[i + 1], bz = inZ[i + 1];
                if (i > 0) {
                    outX[m] = ax * 0.75f + bx * 0.25f;
                    outZ[m] = az * 0.75f + bz * 0.25f;
                    m++;
                }
                if (i < n - 2) {
                    outX[m] = ax * 0.25f + bx * 0.75f;
                    outZ[m] = az * 0.25f + bz * 0.75f;
                    m++;
                }
            }
            outX[m] = inX[n - 1];
            outZ[m] = inZ[n - 1];
            m++;
            return m;
        }
        return bestIdx;
    }

    /**
     * Dibuja TODAS las calles transversales, bifurcaciones, salidas y vías vecinas
     * como cintas 2.5D en perspectiva real,
     * con recorte limpio en el plano cercano (NEAR_Z) para que las esquinas nunca
     * desaparezcan al acercarse el auto.
     */
    private int findMatchingRoadIndex(ArrayList<OfflineMap.RoadPoly> roads) {
        double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
        double rad = Math.toRadians(dispBearing);
        double sinH = Math.sin(rad), cosH = Math.cos(rad);
        int bestIdx = -1;
        double bestScore = 1e9;
        for (int r = 0; r < roads.size(); r++) {
            OfflineMap.RoadPoly rp = roads.get(r);
            double[] pts = rp.pts;
            int n = pts.length / 2;
            for (int i = 0; i < n - 1; i++) {
                double e0 = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n0 = (pts[i * 2] - dispLat) * 111320.0;
                double e1 = (pts[(i + 1) * 2 + 1] - dispLon) * 111320.0 * cosLat;
                double n1 = (pts[(i + 1) * 2] - dispLat) * 111320.0;
                double dx = e1 - e0, dy = n1 - n0;
                double len2 = dx * dx + dy * dy;
                if (len2 < 1.0)
                    continue;
                double t = Math.max(0, Math.min(1, -(e0 * dx + n0 * dy) / len2));
                double px = e0 + t * dx, py = n0 + t * dy;
                double dist = Math.sqrt(px * px + py * py);
                if (dist > 36.0)
                    continue;
                double align = Math.abs((dx * sinH + dy * cosH) / Math.sqrt(len2));
                double score = dist + (1.0 - align) * 24.0 - rp.roadClass * 0.8;
                if (score < bestScore) {
                    bestScore = score;
                    bestIdx = r;
                }
            }
        }
        return bestIdx;
    }

    // ── Calles transversales y derivaciones en 3 bandas de profundidad + remates
    // curvos ──

    private void drawCrossRoads(Canvas c, ArrayList<OfflineMap.RoadPoly> roads,
                                    float cx, float horizonY, float focal, float camH, float w, float h) {
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(dispLat)));
            double rad = Math.toRadians(dispBearing);
            double sinH = Math.sin(rad), cosH = Math.cos(rad);

            crossFillPath.reset();
            crossEdgePath.reset();
            crossFillFar.reset();  crossEdgeFar.reset();
            crossFillMid.reset();  crossEdgeMid.reset();
            crossFillNear.reset(); crossEdgeNear.reset();
            crossCenterPath.reset();

            float bestLabelZ = 1e9f;
            int segBudget = 0;

            for (int r = 0; r < roads.size() && segBudget < 260; r++) {
            for (int r = 0; r < roads.size() && segBudget < 320; r++) {
                if (r < mainRoadFlags.length && mainRoadFlags[r]) continue;
                OfflineMap.RoadPoly rp = roads.get(r);
                double[] pts = rp.pts;
                int n = Math.min(pts.length / 2, sideX.length);
                if (n < 2) continue;

                float minZ = 1e9f, maxZ = -1e9f, minAbsX = 1e9f;
                for (int i = 0; i < n; i++) {
                    double e = (pts[i * 2 + 1] - dispLon) * 111320.0 * cosLat - snapOffE;
                    double nn = (pts[i * 2] - dispLat) * 111320.0 - snapOffN;
                    float fz = (float) (e * sinH + nn * cosH) + CAR_Z;
                    float lx = (float) (e * cosH - nn * sinH);
                    sideX[i] = lx;
                    sideZ[i] = fz;
                    if (fz < minZ) minZ = fz;
                    if (fz > maxZ) maxZ = fz;
                    float ax = Math.abs(lx);
                    if (ax < minAbsX) minAbsX = ax;
                }
                // Descarta vías completamente detrás de cámara, más allá del horizonte o demasiado lejos lateralmente
                if (maxZ < NEAR_Z || minZ > FAR_Z || minAbsX > 180f) continue;
                if (maxZ < NEAR_Z || minZ > FAR_Z || minAbsX > 185f) continue;

                // Ancho físico real en metros según jerarquía de la vía
                float hw = rp.roadClass >= 8 ? 4.3f : rp.roadClass >= 6 ? 3.4f : rp.roadClass >= 3 ? 2.75f : 2.1f;
                boolean hasCenter = rp.roadClass >= 5;
                // Suaviza calles transversales con curvas mediante Chaikin
                int sn = n >= 3 ? chaikinSmooth(sideX, sideZ, n, sideSmX, sideSmZ) : n;
                float[] sxArr = n >= 3 ? sideSmX : sideX;
                float[] szArr = n >= 3 ? sideSmZ : sideZ;

                for (int i = 0; i < n - 1 && segBudget < 260; i++) {
                    float ax = sideX[i], az = sideZ[i];
                    float bx = sideX[i + 1], bz = sideZ[i + 1];
                float hw = rp.lanes >= 3 ? 4.4f
                    : rp.roadClass >= 8 ? 4.2f : rp.roadClass >= 6 ? 3.4f : rp.roadClass >= 3 ? 2.75f : 2.1f;
                boolean hasCenter = rp.roadClass >= 5 || rp.lanes >= 2;

                for (int i = 0; i < sn - 1 && segBudget < 320; i++) {
                    float ax = sxArr[i], az = szArr[i];
                    float bx = sxArr[i + 1], bz = szArr[i + 1];
                    if ((az < NEAR_Z && bz < NEAR_Z) || (az > FAR_Z && bz > FAR_Z)) continue;

                    // Recorte exacto contra NEAR_Z (plano cercano) y FAR_Z (horizonte)
                    if (az < NEAR_Z) {
                        float t = (NEAR_Z - az) / (bz - az);
                        ax = ax + t * (bx - ax);
                        az = NEAR_Z;
                    } else if (bz < NEAR_Z) {
                        float t = (NEAR_Z - bz) / (az - bz);
                        bx = bx + t * (ax - bx);
                        bz = NEAR_Z;
                    }
                    if (az > FAR_Z) {
                        float t = (FAR_Z - az) / (bz - az);
                        ax = ax + t * (bx - ax);
                        az = FAR_Z;
                    } else if (bz > FAR_Z) {
                        float t = (FAR_Z - bz) / (az - bz);
                        bx = bx + t * (ax - bx);
                        bz = FAR_Z;
                    }

                    // Culling horizontal aproximado según frustum
                    float limA = az * 1.45f + 22f, limB = bz * 1.45f + 22f;
                    float limA = az * 1.48f + 22f, limB = bz * 1.48f + 22f;
                    if ((ax < -limA && bx < -limB) || (ax > limA && bx > limB)) continue;

                    float dx = bx - ax, dz = bz - az;
                    float len = (float) Math.sqrt(dx * dx + dz * dz);
                    if (len < 0.35f) continue;
                    // Normal perpendicular en el plano del suelo (X, Z)
                    float nx = -dz / len;
                    float nz = dx / len;

                    // 4 esquinas de la cinta vial en el suelo (con Z acotada para proyección estable)
                    float x0L = ax + nx * hw, z0L = Math.max(3.2f, az + nz * hw);
                    float x0R = ax - nx * hw, z0R = Math.max(3.2f, az - nz * hw);
                    float x1L = bx + nx * hw, z1L = Math.max(3.2f, bz + nz * hw);
                    float x1R = bx - nx * hw, z1R = Math.max(3.2f, bz - nz * hw);

                    float s0L = focal / z0L, s0R = focal / z0R, s1L = focal / z1L, s1R = focal / z1R;
                    float p0Lx = cx + x0L * s0L, p0Ly = horizonY + camH * s0L;
                    float p0Rx = cx + x0R * s0R, p0Ry = horizonY + camH * s0R;
                    float p1Rx = cx + x1R * s1R, p1Ry = horizonY + camH * s1R;
                    float p1Lx = cx + x1L * s1L, p1Ly = horizonY + camH * s1L;

                    crossFillPath.moveTo(p0Lx, p0Ly);
                    crossFillPath.lineTo(p0Rx, p0Ry);
                    crossFillPath.lineTo(p1Rx, p1Ry);
                    crossFillPath.lineTo(p1Lx, p1Ly);
                    crossFillPath.close();
                    float midZ = (az + bz) * 0.5f;
                    Path fillTarget = midZ < 38f ? crossFillNear : midZ < 92f ? crossFillMid : crossFillFar;
                    Path edgeTarget = midZ < 38f ? crossEdgeNear : midZ < 92f ? crossEdgeMid : crossEdgeFar;

                    // Bordes de acera / calzada de la calle transversal o derivada
                    crossEdgePath.moveTo(p0Lx, p0Ly);
                    crossEdgePath.lineTo(p1Lx, p1Ly);
                    crossEdgePath.moveTo(p0Rx, p0Ry);
                    crossEdgePath.lineTo(p1Rx, p1Ry);
                    fillTarget.moveTo(p0Lx, p0Ly);
                    fillTarget.lineTo(p0Rx, p0Ry);
                    fillTarget.lineTo(p1Rx, p1Ry);
                    fillTarget.lineTo(p1Lx, p1Ly);
                    fillTarget.close();

                    if (hasCenter) {
                    // Remate circular suave en vértices internos (cierra grietas en V en curvas cerradas)
                    if (i > 0 && midZ < 85f) {
                        float scV = focal / az;
                        float radPx = Math.min(24f * k, hw * scV * 0.92f);
                        if (radPx > 1.5f) fillTarget.addCircle(cx + ax * scV, horizonY + camH * scV, radPx, Path.Direction.CW);
                    }

                    edgeTarget.moveTo(p0Lx, p0Ly);
                    edgeTarget.lineTo(p1Lx, p1Ly);
                    edgeTarget.moveTo(p0Rx, p0Ry);
                    edgeTarget.lineTo(p1Rx, p1Ry);

                    if (hasCenter && midZ < 95f) {
                        float sA = focal / az, sB = focal / bz;
                        crossCenterPath.moveTo(cx + ax * sA, horizonY + camH * sA);
                        crossCenterPath.lineTo(cx + bx * sB, horizonY + camH * sB);
                    }

                    // Detectar próxima calle transversal/bifurcación con nombre delante del auto
                    if (rp.name != null && rp.name.length() > 0 && !rp.name.equals(roadLabel)) {
                        float midZ = (az + bz) * 0.5f;
                        float midX = (ax + bx) * 0.5f;
                        if (midZ > CAR_Z + 6f && midZ < 108f && midZ < bestLabelZ) {
                            float egoX = interpLat(midZ);
                            if (Math.abs(midX - egoX) < 28f || (ax - egoX) * (bx - egoX) <= 0f) {
                    // Detectar intersección con la vía principal para paso peatonal y etiqueta de calle
                    float midX = (ax + bx) * 0.5f;
                    if (midZ > CAR_Z + 5f && midZ < 105f) {
                        float egoX = interpLat(midZ);
                        boolean crosses = (ax - egoX) * (bx - egoX) <= 0f || Math.abs(midX - egoX) < 7.5f;
                        // Ángulo transversal suficiente (evita calles paralelas)
                        if (crosses && Math.abs(dx) > len * 0.52f && midZ < 90f) {
                            recordCrosswalk(midZ);
                        }
                        if (rp.name != null && rp.name.length() > 0 && !rp.name.equals(roadLabel) && midZ < bestLabelZ) {
                            if (crosses || Math.abs(midX - egoX) < 26f) {
                                bestLabelZ = midZ;
                                float scM = focal / midZ;
                                float lxPos = (ax - egoX) * (bx - egoX) <= 0f ? egoX + 9f : midX;
                                float lxPos = crosses ? egoX + 9.5f : midX;
                                crossStreetName = rp.name;
                                crossLabelX = cx + lxPos * scM;
                                crossLabelY = horizonY + camH * scM;
                            }
                        }
                    }
                    segBudget++;
                }
            }

            if (segBudget > 0) {
                // Capa 1: superficie de asfalto unificada de todas las calles transversales y derivadas
                c.drawPath(crossFillPath, crossFillP);
                // Capa 2: bordes nítidos de las calles transversales y derivadas
                crossEdgeP.setStrokeWidth(1.65f * k);
                c.drawPath(crossEdgePath, crossEdgeP);
                // Capa 3: eje central suave en avenidas / calles principales transversales
                // Dibuja de lejos hacia cerca: perspectiva atmosférica auténtica
                c.drawPath(crossFillFar, crossFillFarP);
                crossEdgeFarP.setStrokeWidth(0.95f * k);
                c.drawPath(crossEdgeFar, crossEdgeFarP);

                c.drawPath(crossFillMid, crossFillMidP);
                crossEdgeMidP.setStrokeWidth(1.5f * k);
                c.drawPath(crossEdgeMid, crossEdgeMidP);

                c.drawPath(crossFillNear, crossFillNearP);
                crossEdgeNearP.setStrokeWidth(2.2f * k);
                c.drawPath(crossEdgeNear, crossEdgeNearP);

                crossCenterP.setStrokeWidth(1.1f * k);
                c.drawPath(crossCenterPath, crossCenterP);
            }
        }

    private void drawCrossLabel(Canvas c, float w, float h, String name, float px, float py) {
        String txt = name.length() > 22 ? name.substring(0, 21) + "…" : name;
        float tw = crossTagTxP.measureText(txt);
        float ph = 18f * k, pw = tw + 12f * k;
        float rx = Math.max(8f * k, Math.min(w - pw - 8f * k, px - pw * 0.5f));
        float ry = Math.max(h * 0.18f, Math.min(h * 0.78f, py - ph - 4f * k));
        tagRect.set(rx, ry, rx + pw, ry + ph);
        c.drawRoundRect(tagRect, ph * 0.5f, ph * 0.5f, crossTagBgP);
        Paint.FontMetrics fm = crossTagTxP.getFontMetrics();
        float ty = ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(txt, rx + 6f * k, ty, crossTagTxP);
    }

    private void recordCrosswalk(float z) {
        for (int i = 0; i < crosswalkCount; i++) {
            if (Math.abs(crosswalkZ[i] - z) < 18f)
                return;
        }
        if (crosswalkCount < crosswalkZ.length)
            crosswalkZ[crosswalkCount++] = z;
    }

    private void drawMotionMarkers(Canvas c, float cx, float horizonY, float focal, float camH, float laneHalfW) {
        // Guiones suaves en los carriles vecinos que fluyen a la velocidad real
        float spacing = 18f;
        float dashLen = 6.5f;
        float offset = scrollMeters % spacing;
        float outerX = laneHalfW * 2.35f;
        for (float z0 = 6f + (spacing - offset); z0 < 145f; z0 += spacing) {
            float z1 = z0 + dashLen;
            float lat0 = interpLat(z0), lat1 = interpLat(z1);
            float sc0 = focal / z0, sc1 = focal / z1;
            float y0 = horizonY + camH * sc0, y1 = horizonY + camH * sc1;
            float alpha = Math.max(0f, Math.min(1f, 1f - z0 / 145f));
            dashP.setAlpha(Math.round((light ? 70 : 85) * alpha));
            dashP.setStrokeWidth(Math.max(1f, 2.2f * k * alpha));
            // Carril auxiliar izquierdo y derecho
            c.drawLine(cx + (lat0 - outerX) * sc0, y0, cx + (lat1 - outerX) * sc1, y1, dashP);
            c.drawLine(cx + (lat0 + outerX) * sc0, y0, cx + (lat1 + outerX) * sc1, y1, dashP);

    /**
     * Dibuja líneas de pare y franjas peatonales 2.5D sutiles justo antes de cada
     * cruce detectado.
     */
    private void drawCrosswalks(Canvas c, float cx, float horizonY, float focal, float camH, float laneHalfW) {
        for (int i = 0; i < crosswalkCount; i++) {
            float cz = crosswalkZ[i] - 3.6f;
            if (cz < CAR_Z + 1.5f || cz > 88f)
                continue;
            float alpha = Math.max(0.15f, Math.min(1f, 1f - (cz - CAR_Z) / 80f));
            crosswalkP.setAlpha(Math.round((light ? 135 : 96) * alpha));

            float z0 = cz, z1 = cz + 2.2f;
            float lat0 = interpLat(z0), lat1 = interpLat(z1);
            float sc0 = focal / z0, sc1 = focal / z1;
            float y0 = horizonY + camH * sc0, y1 = horizonY + camH * sc1;
            // 5 franjas peatonales distribuidas en el ancho del carril
            int stripes = 5;
            float span = laneHalfW * 1.72f;
            float step = span / stripes;
            float sw = step * 0.48f;
            for (int s = 0; s < stripes; s++) {
                float xL = -span * 0.5f + s * step + (step - sw) * 0.5f;
                float xR = xL + sw;
                beamPath.reset();
                beamPath.moveTo(cx + (lat0 + xL) * sc0, y0);
                beamPath.lineTo(cx + (lat0 + xR) * sc0, y0);
                beamPath.lineTo(cx + (lat1 + xR) * sc1, y1);
                beamPath.lineTo(cx + (lat1 + xL) * sc1, y1);
                beamPath.close();
                c.drawPath(beamPath, crosswalkP);
            }
        }
    }

    }

    private float interpLat(float z) {
        for (int i = 0; i < SAMPLES - 1; i++) {
            if (fwdZ[i + 1] >= z) {
                float t = (z - fwdZ[i]) / Math.max(0.01f, fwdZ[i + 1] - fwdZ[i]);
                return latX[i] + (latX[i + 1] - latX[i]) * Math.max(0f, Math.min(1f, t));

    private void drawCrossLabel(Canvas c, float w, float h, String name, float px, float py) {
        String txt = name.length() > 22 ? name.substring(0, 21) + "…" : name;
        float tw = crossTagTxP.measureText(txt);
        float ph = 18.5f * k, pw = tw + 14f * k;
        float rx = Math.max(8f * k, Math.min(w - pw - 8f * k, px - pw * 0.5f));
        float ry = Math.max(h * 0.18f, Math.min(h * 0.78f, py - ph - 5f * k));
        tagRect.set(rx, ry, rx + pw, ry + ph);
        c.drawRoundRect(tagRect, ph * 0.5f, ph * 0.5f, crossTagBgP);
        c.drawRoundRect(tagRect, ph * 0.5f, ph * 0.5f, crossTagEdgeP);
        Paint.FontMetrics fm = crossTagTxP.getFontMetrics();
        float ty = ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(txt, rx + 7f * k, ty, crossTagTxP);
    }

    private void drawMotionMarkers(Canvas c, float cx, float horizonY, float focal, float camH, float laneHalfW) {
            float spacing = 16f;
            float dashLen = 6.0f;
            float offset = scrollMeters % spacing;
            float outerX = laneHalfW * 2.28f;
            for (float z0 = 6f + (spacing - offset); z0 < 150f; z0 += spacing) {
                float z1 = z0 + dashLen;
                float lat0 = interpLat(z0), lat1 = interpLat(z1);
                float sc0 = focal / z0, sc1 = focal / z1;
                float y0 = horizonY + camH * sc0, y1 = horizonY + camH * sc1;
                float alpha = Math.max(0f, Math.min(1f, 1f - z0 / 150f));
                dashP.setAlpha(Math.round((light ? 72 : 90) * alpha));
                dashP.setStrokeWidth(Math.max(1f, 2.2f * k * alpha));
                c.drawLine(cx + (lat0 - outerX) * sc0, y0, cx + (lat1 - outerX) * sc1, y1, dashP);
                c.drawLine(cx + (lat0 + outerX) * sc0, y0, cx + (lat1 + outerX) * sc1, y1, dashP);

                // Guiones interiores de múltiples carriles cuando la vía tiene 3+ carriles
                if (currentLanes >= 3 && z0 > CAR_Z + 1f && z0 < 120f) {
                    laneDashP.setAlpha(Math.round((light ? 95 : 75) * alpha));
                    laneDashP.setStrokeWidth(Math.max(1f, 1.5f * k * alpha));
                    float inX = laneHalfW * 0.44f;
                    c.drawLine(cx + (lat0 - inX) * sc0, y0, cx + (lat1 - inX) * sc1, y1, laneDashP);
                    c.drawLine(cx + (lat0 + inX) * sc0, y0, cx + (lat1 + inX) * sc1, y1, laneDashP);
                }
            }
        }return latX[SAMPLES-1];

    }

    private void drawVehicle(Canvas c, float w, float h, float cx) {
        float carW = Math.min(w * 0.28f, h * 0.30f);
        float carH = carW * 1.38f;
        float cy = h * 0.54f;
        // Leve desplazamiento lateral y micro-inclinación al tomar curva
        float sway = Math.max(-w * 0.04f, Math.min(w * 0.04f, yawRateDegPerSec * 0.45f * k));
        float tilt = Math.max(-3.5f, Math.min(3.5f, yawRateDegPerSec * 0.12f));

    private float interpLat(float z) {
            for (int i = 0; i < SAMPLES - 1; i++) {
                if (fwdZ[i + 1] >= z) {
                    float t = (z - fwdZ[i]) / Math.max(0.01f, fwdZ[i + 1] - fwdZ[i]);
                    return latX[i] + (latX[i + 1] - latX[i]) * Math.max(0f, Math.min(1f, t));
                }
            }
            return latX[SAMPLES - 1];
        }

    c.save();c.translate(cx+sway,cy);c.rotate(tilt);
    // ── Vehículo HD multicapa + faros nocturnos + luces de freno + direccionales
    // LED ──

    // Sombra de contacto suave debajo del carro
    c.save();c.translate(0,carH*0.08f);c.scale(carW*0.62f,carH*0.56f);c.drawCircle(0,0,1f,shadowP);c.restore();

    private void drawVehicle(Canvas c, float w, float h, float cx) {
            float carW = Math.min(w * 0.28f, h * 0.31f);
            float carH = carW * 1.40f;
            // Micro-avance al acelerar / ligero cabeceo hacia abajo al frenar
            float pitchY = (smoothDecel > 1f ? Math.min(5f * k, smoothDecel * 0.35f * k) : -camSpeedZoom * 4f * k);
            float cy = h * 0.545f + pitchY;
            // Desplazamiento lateral suave y roll natural al doblar
            float sway = Math.max(-w * 0.045f, Math.min(w * 0.045f, smoothYaw * 0.55f * k));
            float tilt = Math.max(-5.5f, Math.min(5.5f, smoothYaw * 0.19f));

        if (useUserPhoto && userCarBmp != null && !userCarBmp.isRecycled()) {
            float bw = userCarBmp.getWidth(), bh = userCarBmp.getHeight();
            float maxW = carW * 1.45f, maxH = carH * 1.15f;
            float sc = Math.min(maxW / Math.max(1f, bw), maxH / Math.max(1f, bh));
            float dw = bw * sc, dh = bh * sc;
            carDst.set(-dw * 0.5f, -dh * 0.5f, dw * 0.5f, dh * 0.5f);
            c.drawBitmap(userCarBmp, null, carDst, carP);
        } else {
            Bitmap car = ensureBuiltInCar(Math.round(carW), Math.round(carH));
            carDst.set(-carW * 0.5f, -carH * 0.5f, carW * 0.5f, carH * 0.5f);
            c.drawBitmap(car, null, carDst, carP);
            // Luces de freno suaves si está detenido o desacelerando
            boolean braking = dispKmh < 1.5f || (prevKmh - dispKmh) > 3.5f;
            if (braking) {
                float ly = carH * 0.36f, lx = carW * 0.30f;
                c.save();
                c.translate(-lx, ly);
                c.scale(carW * 0.22f, carH * 0.08f);
                c.drawCircle(0, 0, 1f, brakeGlowP);
                c.restore();
                c.save();
                c.translate(lx, ly);
                c.scale(carW * 0.22f, carH * 0.08f);
                c.drawCircle(0, 0, 1f, brakeGlowP);
                c.restore();
            c.save();
            c.translate(cx + sway, cy);
            c.rotate(tilt);

            // 1. Faros delanteros volumétricos proyectados sobre la carretera en modo noche
            if (!light) {
                float headY = -carH * 0.44f;
                float spread = carW * 0.92f;
                float reach = h * 0.34f;
                beamPath.reset();
                beamPath.moveTo(-carW * 0.34f, headY);
                beamPath.lineTo(-carW * 0.12f, headY);
                beamPath.lineTo(-carW * 0.05f, headY - reach);
                beamPath.lineTo(-spread, headY - reach);
                beamPath.close();
                c.drawPath(beamPath, beamP);

                beamPath.reset();
                beamPath.moveTo(carW * 0.12f, headY);
                beamPath.lineTo(carW * 0.34f, headY);
                beamPath.lineTo(spread, headY - reach);
                beamPath.lineTo(carW * 0.05f, headY - reach);
                beamPath.close();
                c.drawPath(beamPath, beamP);
            }

            // 2. Sombra de oclusión ambiental realista bajo el chasis
            c.save();
            c.translate(0, carH * 0.07f);
            c.scale(carW * 0.64f, carH * 0.58f);
            c.drawCircle(0, 0, 1f, shadowP);
            c.restore();

            // 3. Carrocería (foto propia del usuario o modelo HD multicapa elegido)
            if (useUserPhoto && userCarBmp != null && !userCarBmp.isRecycled()) {
                float bw = userCarBmp.getWidth(), bh = userCarBmp.getHeight();
                float maxW = carW * 1.48f, maxH = carH * 1.18f;
                float sc = Math.min(maxW / Math.max(1f, bw), maxH / Math.max(1f, bh));
                float dw = bw * sc, dh = bh * sc;
                carDst.set(-dw * 0.5f, -dh * 0.5f, dw * 0.5f, dh * 0.5f);
                c.drawBitmap(userCarBmp, null, carDst, carP);
            } else {
                Bitmap car = ensureBuiltInCar(Math.round(carW * 1.5f), Math.round(carH * 1.5f));
                carDst.set(-carW * 0.5f, -carH * 0.5f, carW * 0.5f, carH * 0.5f);
                c.drawBitmap(car, null, carDst, carP);

                // 4. Luces de freno LED activas + reflejo rojo sobre el asfalto
                boolean braking = dispKmh < 1.5f || smoothDecel > 1.8f;
                if (braking) {
                    float ly = carH * 0.35f, lx = carW * 0.31f;
                    // Reflejo en el asfalto detrás del parachoques
                    c.save();
                    c.translate(0, carH * 0.49f);
                    c.scale(carW * 0.58f, carH * 0.14f);
                    brakeGlowP.setAlpha(135);
                    c.drawCircle(0, 0, 1f, brakeGlowP);
                    c.restore();
                    // Focos izquierdo, derecho y tercer stop central
                    brakeGlowP.setAlpha(235);
                    drawRadialSpot(c, -lx, ly, carW * 0.23f, carH * 0.085f, brakeGlowP);
                    drawRadialSpot(c, lx, ly, carW * 0.23f, carH * 0.085f, brakeGlowP);
                    drawRadialSpot(c, 0, carH * 0.24f, carW * 0.16f, carH * 0.035f, brakeGlowP);
                }

                // 5. Direccionales LED ámbar parpadeantes sincronizadas al girar
                if (activeBlinkDir != 0) {
                    float pulse = (float) (0.5 + 0.5 * Math.sin(SystemClock.uptimeMillis() * 0.0105));
                    if (pulse > 0.15f) {
                        blinkGlowP.setAlpha(Math.round(255 * pulse));
                        float side = activeBlinkDir > 0 ? 1f : -1f;
                        drawRadialSpot(c, side * carW * 0.36f, carH * 0.35f, carW * 0.22f, carH * 0.095f, blinkGlowP);
                        // Repetidor lateral en el espejo
                        drawRadialSpot(c, side * carW * 0.47f, -carH * 0.18f, carW * 0.10f, carH * 0.055f, blinkGlowP);
                    }
                }
            }
            c.restore();
        }
        c.restore();
    }

    private void drawSourceBadge(Canvas c, float w, boolean realGeom) {
        String txt = roadLabel.length() > 0 ? roadLabel : ("Vía · " + sourceTag);
        if (txt.length() > 26)
            txt = txt.substring(0, 25) + "…";
        float tw = tagTxP.measureText(txt);
        float ph = 20f * k, pw = tw + 16f * k;
        float rx = w - pw - 10f * k, ry = 8f * k;
        tagRect.set(rx, ry, rx + pw, ry + ph);
        c.drawRoundRect(tagRect, ph * 0.5f, ph * 0.5f, tagBgP);
        Paint.FontMetrics fm = tagTxP.getFontMetrics();
        float ty = ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        tagTxP.setColor(realGeom ? (light ? 0xFF157A4F : 0xFF53E69D) : (light ? 0xFF5A6270 : 0xFF9EA6B5));
        c.drawText(txt, rx + 8f * k, ty, tagTxP);
    }

    private static void drawRadialSpot(Canvas c, float x, float y, float sx, float sy, Paint p) {
            c.save();
            c.translate(x, y);
            c.scale(sx, sy);
            c.drawCircle(0, 0, 1f, p);
            c.restore();
        }

    /**
     * Genera una sola vez el bitmap estilizado del vehículo visto desde
     * atrás/arriba (estilo Tesla).
     */
    private Bitmap ensureBuiltInCar(int bw, int bh) {
        bw = Math.max(48, Math.min(260, bw));
        bh = Math.max(64, Math.min(360, bh));
        if (builtInCar != null && !builtInCar.isRecycled() && builtInCarW == bw && builtInCarH == bh) {
            return builtInCar;

    private void drawSourceBadge(Canvas c, float w, boolean realGeom) {
            String txt = roadLabel.length() > 0 ? roadLabel : ("Vía · " + sourceTag);
            if (txt.length() > 26) txt = txt.substring(0, 25) + "…";
            float tw = tagTxP.measureText(txt);
            float ph = 20.5f * k, pw = tw + 16f * k;
            float rx = w - pw - 10f * k, ry = 8f * k;
            tagRect.set(rx, ry, rx + pw, ry + ph);
            c.drawRoundRect(tagRect, ph * 0.5f, ph * 0.5f, tagBgP);
            Paint.FontMetrics fm = tagTxP.getFontMetrics();
            float ty = ry + ph * 0.5f - (fm.ascent + fm.descent) * 0.5f;
            tagTxP.setColor(realGeom ? (light ? 0xFF157A4F : 0xFF53E69D) : (light ? 0xFF5A6270 : 0xFF9EA6B5));
            c.drawText(txt, rx + 8f * k, ty, tagTxP);
        }

    Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
    Canvas cv = new Canvas(b);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    float w = bw, h = bh;

    // Espejos laterales
    p.setColor(0xFF9AA1AC);cv.drawRoundRect(new RectF(w*0.02f,h*0.28f,w*0.14f,h*0.35f),w*0.04f,w*0.04f,p);cv.drawRoundRect(new RectF(w*0.86f,h*0.28f,w*0.98f,h*0.35f),w*0.04f,w*0.04f,p);
    // ── Generador prerrenderizado HD de 5 estilos de carro × 6 acabados metálicos
    // (1 sola vez) ──

    // Ruedas traseras sutiles
    p.setColor(0xFF16181D);cv.drawRoundRect(new RectF(w*0.09f,h*0.72f,w*0.20f,h*0.94f),w*0.04f,w*0.04f,p);cv.drawRoundRect(new RectF(w*0.80f,h*0.72f,w*0.91f,h*0.94f),w*0.04f,w*0.04f,p);

    private Bitmap ensureBuiltInCar(int bw, int bh) {
            bw = Math.max(72, Math.min(320, bw));
            bh = Math.max(96, Math.min(440, bh));
            if (builtInCar != null && !builtInCar.isRecycled() && builtInCarW == bw && builtInCarH == bh) {
                return builtInCar;
            }
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            float w = bw, h = bh;

        // Carrocería principal (perfil aerodinámico con degradado metálico)
        Path body = new Path();
        body.moveTo(w * 0.20f, h * 0.06f);
        body.quadTo(w * 0.50f, h * 0.01f, w * 0.80f, h * 0.06f);
        body.cubicTo(w * 0.92f, h * 0.14f, w * 0.93f, h * 0.65f, w * 0.89f, h * 0.84f);
        body.quadTo(w * 0.86f, h * 0.94f, w * 0.74f, h * 0.95f);
        body.lineTo(w * 0.26f, h * 0.95f);
        body.quadTo(w * 0.14f, h * 0.94f, w * 0.11f, h * 0.84f);
        body.cubicTo(w * 0.07f, h * 0.65f, w * 0.08f, h * 0.14f, w * 0.20f, h * 0.06f);
        body.close();
        p.setShader(new LinearGradient(0, h * 0.04f, w, h * 0.95f,
                new int[] { 0xFFD6DCE4, 0xFFB0B8C3, 0xFF7B8390 }, null, Shader.TileMode.CLAMP));
        cv.drawPath(body, p);
        p.setShader(null);
            int[] pal = colorPalette(carColor); // {highlight, mid, shadow, mirror}
            boolean isSuv = "suv".equals(bodyStyle);
            boolean isHatch = "hatch".equals(bodyStyle);
            boolean isPickup = "pickup".equals(bodyStyle);
            boolean isSport = "sport".equals(bodyStyle);

        // Techo panorámico y vidrio trasero oscuro
        Path glass = new Path();
        glass.moveTo(w * 0.25f, h * 0.16f);
        glass.quadTo(w * 0.50f, h * 0.12f, w * 0.75f, h * 0.16f);
        glass.lineTo(w * 0.79f, h * 0.66f);
        glass.quadTo(w * 0.50f, h * 0.71f, w * 0.21f, h * 0.66f);
        glass.close();
        p.setShader(new LinearGradient(0, h * 0.14f, 0, h * 0.70f,
                new int[] { 0xFF282E38, 0xFF12151C, 0xFF1F242E }, null, Shader.TileMode.CLAMP));
        cv.drawPath(glass, p);
        p.setShader(null);
            // Ruedas traseras (más anchas en SUV / Pickup / Deportivo)
            float wheelW = isSport || isSuv ? 0.13f : 0.11f;
            p.setColor(0xFF12151B);
            cv.drawRoundRect(new RectF(w * 0.08f, h * 0.72f, w * (0.08f + wheelW), h * 0.945f), w * 0.04f, w * 0.04f, p);
            cv.drawRoundRect(new RectF(w * (0.92f - wheelW), h * 0.72f, w * 0.92f, h * 0.945f), w * 0.04f, w * 0.04f, p);

        // Reflejo diagonal sutil sobre el vidrio
        p.setColor(0x22FFFFFF);
        Path ref = new Path();
        ref.moveTo(w * 0.27f, h * 0.20f);
        ref.lineTo(w * 0.55f, h * 0.18f);
        ref.lineTo(w * 0.36f, h * 0.56f);
        ref.lineTo(w * 0.24f, h * 0.52f);
        ref.close();
        cv.drawPath(ref, p);
            // Espejos laterales aerodinámicos
            p.setColor(pal[3]);
            float mirY = isPickup ? 0.25f : 0.27f;
            cv.drawRoundRect(new RectF(w * 0.015f, h * mirY, w * 0.145f, h * (mirY + 0.068f)), w * 0.04f, w * 0.04f, p);
            cv.drawRoundRect(new RectF(w * 0.855f, h * mirY, w * 0.985f, h * (mirY + 0.068f)), w * 0.04f, w * 0.04f, p);

        // Línea de baúl y parachoques trasero
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.014f));
        p.setColor(0x55303642);
        cv.drawLine(w * 0.18f, h * 0.77f, w * 0.82f, h * 0.77f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF2A2E37);
        cv.drawRoundRect(new RectF(w * 0.24f, h * 0.88f, w * 0.76f, h * 0.94f), w * 0.04f, w * 0.04f, p);
            // Silueta principal de carrocería adaptada al tipo de vehículo
            Path body = new Path();
            float noseW = isSuv || isPickup ? 0.16f : isSport ? 0.21f : 0.19f;
            float hipX = isSport ? 0.95f : isSuv || isPickup ? 0.925f : 0.92f;
            float tailY = isHatch ? 0.92f : 0.95f;
            body.moveTo(w * noseW, h * 0.055f);
            body.quadTo(w * 0.50f, h * 0.012f, w * (1f - noseW), h * 0.055f);
            body.cubicTo(w * hipX, h * 0.14f, w * hipX, h * 0.64f, w * 0.90f, h * (tailY - 0.10f));
            body.quadTo(w * 0.87f, h * tailY, w * 0.74f, h * (tailY + 0.008f));
            body.lineTo(w * 0.26f, h * (tailY + 0.008f));
            body.quadTo(w * 0.13f, h * tailY, w * 0.10f, h * (tailY - 0.10f));
            body.cubicTo(w * (1f - hipX), h * 0.64f, w * (1f - hipX), h * 0.14f, w * noseW, h * 0.055f);
            body.close();

        // Luces traseras LED rojas
        p.setColor(0xFFE53935);
        cv.drawRoundRect(new RectF(w * 0.14f, h * 0.79f, w * 0.32f, h * 0.835f), w * 0.03f, w * 0.03f, p);
        cv.drawRoundRect(new RectF(w * 0.68f, h * 0.79f, w * 0.86f, h * 0.835f), w * 0.03f, w * 0.03f, p);
            // Sombreado metálico horizontal + vertical (efecto 3D real en hombros y techo)
            p.setShader(new LinearGradient(0, h * 0.04f, w, h * 0.94f,
                new int[]{pal[0], pal[1], pal[2]}, new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            cv.drawPath(body, p);
            p.setShader(null);

        // Borde sutil de contorno
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.012f));
        p.setColor(0x55FFFFFF);
        cv.drawPath(body, p);
            // Brillos especulares esculpidos en ambos hombros laterales
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w * 0.032f);
            p.setColor(0x38FFFFFF);
            cv.drawLine(w * 0.145f, h * 0.18f, w * 0.135f, h * 0.74f, p);
            cv.drawLine(w * 0.855f, h * 0.18f, w * 0.865f, h * 0.74f, p);
            p.setStyle(Paint.Style.FILL);

        builtInCar = b;
        builtInCarW = bw;
        builtInCarH = bh;
        return b;
    }
    // Cabina / Techo panorámico / Platón según estilo
    if(isPickup){

    // Cabina delantera oscura
    Path cab = new Path();cab.moveTo(w*0.23f,h*0.14f);cab.quadTo(w*0.50f,h*0.11f,w*0.77f,h*0.14f);cab.lineTo(w*0.80f,h*0.48f);cab.lineTo(w*0.20f,h*0.48f);cab.close();p.setShader(new LinearGradient(0,h*0.12f,0,h*0.49f,new int[]{0xFF2B313C,0xFF141820,0xFF202631},null,Shader.TileMode.CLAMP));cv.drawPath(cab,p);p.setShader(null);
    // Techo metálico sobre cabina
    p.setColor(pal[1]);cv.drawRoundRect(new RectF(w*0.24f,h*0.24f,w*0.76f,h*0.42f),w*0.05f,w*0.05f,p);
    // Platón de carga trasero oscuro con nervaduras
    p.setColor(0xFF181C24);cv.drawRoundRect(new RectF(w*0.17f,h*0.51f,w*0.83f,h*0.84f),w*0.04f,w*0.04f,p);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1f,w*0.014f));p.setColor(0x36FFFFFF);for(
    int ri = 1;ri<=4;ri++){
    float rx = w * (0.17f + 0.66f * ri / 5f);cv.drawLine(rx,h*0.53f,rx,h*0.82f,p);}p.setStyle(Paint.Style.FILL);}else{
    // Techo panorámico y vidrio trasero continuo (Sedán / SUV / Hatch / Deportivo)
    float gBot = isSuv ? 0.72f : isHatch ? 0.73f : isSport ? 0.63f : 0.67f;
    float gTop = isSport ? 0.18f : 0.145f;
    Path glass = new Path();glass.moveTo(w*0.24f,h*gTop);glass.quadTo(w*0.50f,h*(gTop-0.035f),w*0.76f,h*gTop);glass.lineTo(w*(isSuv?0.82f:0.79f),h*gBot);glass.quadTo(w*0.50f,h*(gBot+0.048f),w*(isSuv?0.18f:0.21f),h*gBot);glass.close();p.setShader(new LinearGradient(0,h*gTop,0,h*(gBot+0.05f),new int[]{0xFF2D3542,0xFF11151C,0xFF1C222D},null,Shader.TileMode.CLAMP));cv.drawPath(glass,p);p.setShader(null);

    private static float normDeg(float d) {
        d %= 360f;
        return d < 0 ? d + 360f : d;
    }
    // Reflejo diagonal cristalino sobre el techo panorámico
    p.setColor(0x28FFFFFF);

    Path ref = new Path();ref.moveTo(w*0.26f,h*(gTop+0.04f));ref.lineTo(w*0.54f,h*(gTop+0.02f));ref.lineTo(w*0.36f,h*(gBot-0.08f));ref.lineTo(w*0.23f,h*(gBot-0.12f));ref.close();cv.drawPath(ref,p);

    private static float angleDiff(float from, float to) {
        float d = (to - from) % 360f;
        if (d > 180f)
            d -= 360f;
        if (d < -180f)
            d += 360f;
        return d;
    }
    // Barras de techo plateadas en SUV
    if(isSuv){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1.5f,w*0.022f));p.setColor(0xB8DDE3EC);cv.drawLine(w*0.21f,h*0.22f,w*0.19f,h*0.68f,p);cv.drawLine(w*0.79f,h*0.22f,w*0.81f,h*0.68f,p);p.setStyle(Paint.Style.FILL);}
    // Alerón deportivo / hatchback
    if(isSport||isHatch){p.setColor(0xFF1A1F28);

    float spY = isSport ? 0.71f
            : 0.69f;cv.drawRoundRect(new RectF(w*0.13f,h*spY,w*0.87f,h*(spY+0.042f)),w*0.025f,w*0.025f,p);
    }}

    private static double haversineM(double la1, double lo1, double la2, double lo2) {
        double dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double a = Math.sin(dLa / 2) * Math.sin(dLa / 2)
            // Línea de compuerta/baúl y parachoques trasero con difusor
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.013f));
            p.setColor(0x55222833);
            cv.drawLine(w * 0.16f, h * 0.77f, w * 0.84f, h * 0.77f, p);
            p.setStyle(Paint.Style.FILL);

            // Difusor inferior y hueco de placa
            p.setColor(0xFF1F242D);
            cv.drawRoundRect(new RectF(w * 0.22f, h * 0.885f, w * 0.78f, h * 0.945f), w * 0.04f, w * 0.04f, p);
            p.setColor(0x38000000);
            cv.drawRoundRect(new RectF(w * 0.37f, h * 0.835f, w * 0.63f, h * 0.875f), w * 0.02f, w * 0.02f, p);

            // Barra LED trasera moderna + faros LED rojos laterales
            p.setColor(0xFFE6322E);
            cv.drawRoundRect(new RectF(w * 0.13f, h * 0.785f, w * 0.33f, h * 0.832f), w * 0.03f, w * 0.03f, p);
            cv.drawRoundRect(new RectF(w * 0.67f, h * 0.785f, w * 0.87f, h * 0.832f), w * 0.03f, w * 0.03f, p);
            if (isSport || !isPickup) {
                p.setColor(0x99FF3B30);
                cv.drawRoundRect(new RectF(w * 0.28f, h * 0.800f, w * 0.72f, h * 0.818f), w * 0.015f, w * 0.015f, p);
            }
            // Centro brillante de cada foco LED
            p.setColor(0xFFFF8A80);
            cv.drawRoundRect(new RectF(w * 0.155f, h * 0.798f, w * 0.29f, h * 0.818f), w * 0.015f, w * 0.015f, p);
            cv.drawRoundRect(new RectF(w * 0.71f, h * 0.798f, w * 0.845f, h * 0.818f), w * 0.015f, w * 0.015f, p);

            // Borde sutil metálico de contorno
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.012f));
            p.setColor(0x66FFFFFF);
            cv.drawPath(body, p);

            builtInCar = b;
            builtInCarW = bw;
            builtInCarH = bh;
            return b;
        }

    private static int[] colorPalette(String id) {
            if ("white".equals(id))    return new int[]{0xFFF7F9FC, 0xFFE1E6EE, 0xFFB0B8C5, 0xFFD5DCE6};
            if ("obsidian".equals(id)) return new int[]{0xFF565E6B, 0xFF2B303A, 0xFF141820, 0xFF3A404D};
            if ("blue".equals(id))     return new int[]{0xFF6BB2FF, 0xFF2772D6, 0xFF15438A, 0xFF3E8BE6};
            if ("red".equals(id))      return new int[]{0xFFFF7A7A, 0xFFD62B32, 0xFF82151C, 0xFFE6484E};
            if ("emerald".equals(id))  return new int[]{0xFF58D9A6, 0xFF1E9B70, 0xFF0E5C43, 0xFF32B588};
            return new int[]{0xFFE0E6EE, 0xFFB3BCC8, 0xFF7A8392, 0xFF9EA6B3}; // silver
        }

    private static float normDeg(float d) {
            d %= 360f;
            return d < 0 ? d + 360f : d;
        }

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
                * Math.sin(dLo / 2) * Math.sin(dLo / 2);
            return 6371000.0 * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        }

    private static double bearingDeg(double la1, double lo1, double la2, double lo2) {
            double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2);
            double dl = Math.toRadians(lo2 - lo1);
            double y = Math.sin(dl) * Math.cos(p2);
            double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
            return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
        }

    }

    private static double bearingDeg(double la1, double lo1, double la2, double lo2) {
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2);
        double dl = Math.toRadians(lo2 - lo1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;

    private static int blendColor(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int aa = (a >>> 24) & 255, ar = (a >>> 16) & 255, ag = (a >>> 8) & 255, ab = a & 255;
        int ba = (b >>> 24) & 255, br = (b >>> 16) & 255, bg = (b >>> 8) & 255, bb = b & 255;
        return ((Math.round(aa + (ba - aa) * t)) << 24)
            | ((Math.round(ar + (br - ar) * t)) << 16)
            | ((Math.round(ag + (bg - ag) * t)) << 8)
            | Math.round(ab + (bb - ab) * t);
    }
}

// ───────────────────────── Miniatura para la galería de Temas
// ─────────────────────────
// ───────────────────────── Miniatura para la galería de Temas
// ─────────────────────────

static final class Thumb extends View {
    boolean selected;
    private final float k;
    private final boolean portrait, light;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path road = new Path();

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

        Thumb(Context c, float scale, boolean portrait, boolean light) {
            super(c);
            this.k = scale;
            this.portrait = portrait;
            this.light = light;
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            int h = Math.round(w * (portrait ? 1.42f : 0.586f));
            setMeasuredDimension(w, Math.max(40, h));
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            int h = Math.round(w * (portrait ? 1.42f : 0.586f));
            setMeasuredDimension(w, Math.max(40, h));
        }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0)
            return;
        float rad = 11f * k;
        p.setStyle(Paint.Style.FILL);
        p.setColor(base(light));
        rf.set(0, 0, w, h);
        c.drawRoundRect(rf, rad, rad, p);

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0)
                return;
            float rad = 11f * k;
            p.setStyle(Paint.Style.FILL);
            p.setColor(base(light));
            rf.set(0, 0, w, h);
            c.drawRoundRect(rf, rad, rad, p);

            // Carretera 2.5D en la mitad derecha (o abajo en vertical)
            float rx = portrait ? w * 0.5f : w * 0.72f;
            float rt = portrait ? h * 0.44f : h * 0.18f;
            float rb = h * 0.84f;
            float rwTop = w * (portrait ? 0.14f : 0.08f);
            float rwBot = w * (portrait ? 0.42f : 0.24f);
            road.reset();
            road.moveTo(rx - rwTop, rt);
            road.lineTo(rx + rwTop, rt);
            road.lineTo(rx + rwBot, rb);
            road.lineTo(rx - rwBot, rb);
            road.close();
            p.setShader(new LinearGradient(0, rb, 0, rt,
                    light ? new int[] { 0xFFBCE67C, 0xFF47C5E8, 0x0047C5E8 }
                            : new int[] { 0xDDE2F449, 0xAA1DD4C6, 0x001DD4C6 },
                    null, Shader.TileMode.CLAMP));
            c.drawPath(road, p);
            p.setShader(null);
            // Calles transversales sutiles en la miniatura
            float rx = portrait ? w * 0.5f : w * 0.72f;
            float rt = portrait ? h * 0.44f : h * 0.18f;
            float rb = h * 0.84f;
            float rwTop = w * (portrait ? 0.14f : 0.08f);
            float rwBot = w * (portrait ? 0.42f : 0.24f);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * k);
            p.setColor(0xFF4CA8FF);
            c.drawLine(rx - rwTop, rt, rx - rwBot, rb, p);
            c.drawLine(rx + rwTop, rt, rx + rwBot, rb, p);
            p.setColor(light ? 0xCCB8C3D2 : 0xCC263348);
            float crossY = rt + (rb - rt) * 0.36f;
            c.drawRect(portrait ? w * 0.06f : w * 0.46f, crossY - 3 * k, w * 0.96f, crossY + 3 * k, p);

            // Silueta del auto al centro de la vía
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFB5BDC8);
            float cw = w * (portrait ? 0.16f : 0.10f), ch = cw * 1.35f;
            float cy = (rt + rb) * 0.54f;
            rf.set(rx - cw * 0.5f, cy - ch * 0.5f, rx + cw * 0.5f, cy + ch * 0.5f);
            c.drawRoundRect(rf, cw * 0.25f, cw * 0.25f, p);
            p.setColor(0xFF1A1E26);
            rf.set(rx - cw * 0.34f, cy - ch * 0.30f, rx + cw * 0.34f, cy + ch * 0.14f);
            c.drawRoundRect(rf, cw * 0.12f, cw * 0.12f, p);
            // Carretera principal 2.5D
            road.reset();
            road.moveTo(rx - rwTop, rt);
            road.lineTo(rx + rwTop, rt);
            road.lineTo(rx + rwBot, rb);
            road.lineTo(rx - rwBot, rb);
            road.close();
            p.setShader(new LinearGradient(0, rb, 0, rt,
                    light ? new int[] { 0xFFBCE67C, 0xFF47C5E8, 0x0047C5E8 }
                            : new int[] { 0xDDE2F449, 0xAA1DD4C6, 0x001DD4C6 },
                    null, Shader.TileMode.CLAMP));
            c.drawPath(road, p);
            p.setShader(null);

            // Velocímetro digital a la izquierda (o arriba en vertical)
            float lx = portrait ? w * 0.50f : w * 0.28f;
            float ly = portrait ? h * 0.28f : h * 0.52f;
            p.setColor(light ? 0xFF14171E : 0xFFFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            p.setTextSize(h * (portrait ? 0.18f : 0.32f));
            c.drawText("100", lx, ly, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * k);
            p.setColor(0xFF4CA8FF);
            c.drawLine(rx - rwTop, rt, rx - rwBot, rb, p);
            c.drawLine(rx + rwTop, rt, rx + rwBot, rb, p);

            // Barra de potencia
            p.setColor(light ? 0x33000000 : 0x44FFFFFF);
            float bw = w * (portrait ? 0.50f : 0.34f);
            rf.set(lx - bw * 0.5f, ly + h * 0.08f, lx + bw * 0.5f, ly + h * 0.105f);
            c.drawRoundRect(rf, 2 * k, 2 * k, p);
            p.setColor(light ? 0xFF14171E : 0xFFFFFFFF);
            rf.set(lx - bw * 0.1f, ly + h * 0.08f, lx + bw * 0.28f, ly + h * 0.105f);
            c.drawRoundRect(rf, 2 * k, 2 * k, p);
            // Silueta del auto al centro de la vía
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFB5BDC8);
            float cw = w * (portrait ? 0.16f : 0.10f), ch = cw * 1.35f;
            float cy = (rt + rb) * 0.54f;
            rf.set(rx - cw * 0.5f, cy - ch * 0.5f, rx + cw * 0.5f, cy + ch * 0.5f);
            c.drawRoundRect(rf, cw * 0.25f, cw * 0.25f, p);
            p.setColor(0xFF1A1E26);
            rf.set(rx - cw * 0.34f, cy - ch * 0.30f, rx + cw * 0.34f, cy + ch * 0.14f);
            c.drawRoundRect(rf, cw * 0.12f, cw * 0.12f, p);

            // Señal 120
            float sr = Math.min(w, h) * 0.07f;
            float sx = portrait ? w * 0.78f : w * 0.42f, sy = portrait ? h * 0.16f : h * 0.24f;
            p.setColor(0xFFFFFFFF);
            c.drawCircle(sx, sy, sr, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.4f * k);
            p.setColor(0xFFD92626);
            c.drawCircle(sx, sy, sr, p);
            // Velocímetro digital a la izquierda (o arriba en vertical)
            float lx = portrait ? w * 0.50f : w * 0.28f;
            float ly = portrait ? h * 0.28f : h * 0.52f;
            p.setColor(light ? 0xFF14171E : 0xFFFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            p.setTextSize(h * (portrait ? 0.18f : 0.32f));
            c.drawText("100", lx, ly, p);

            // Borde seleccionado
            if (selected) {
                // Barra de potencia
                p.setColor(light ? 0x33000000 : 0x44FFFFFF);
                float bw = w * (portrait ? 0.50f : 0.34f);
                rf.set(lx - bw * 0.5f, ly + h * 0.08f, lx + bw * 0.5f, ly + h * 0.105f);
                c.drawRoundRect(rf, 2 * k, 2 * k, p);
                p.setColor(light ? 0xFF14171E : 0xFFFFFFFF);
                rf.set(lx - bw * 0.1f, ly + h * 0.08f, lx + bw * 0.28f, ly + h * 0.105f);
                c.drawRoundRect(rf, 2 * k, 2 * k, p);

                // Señal 120
                float sr = Math.min(w, h) * 0.07f;
                float sx = portrait ? w * 0.78f : w * 0.42f, sy = portrait ? h * 0.16f : h * 0.24f;
                p.setColor(0xFFFFFFFF);
                c.drawCircle(sx, sy, sr, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.4f * k);
                p.setColor(Main.RED);
                rf.set(1.2f * k, 1.2f * k, w - 1.2f * k, h - 1.2f * k);
                c.drawRoundRect(rf, rad, rad, p);
                p.setStrokeWidth(1.4f * k);
                p.setColor(0xFFD92626);
                c.drawCircle(sx, sy, sr, p);

                // Borde seleccionado
                if (selected) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2.4f * k);
                    p.setColor(Main.RED);
                    rf.set(1.2f * k, 1.2f * k, w - 1.2f * k, h - 1.2f * k);
                    c.drawRoundRect(rf, rad, rad, p);
                }
            }
        }
    }
}}
