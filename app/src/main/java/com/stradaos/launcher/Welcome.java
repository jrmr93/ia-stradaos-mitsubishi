package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;

/**
 * 2.38 (#80 de Audex-ia, saludo por voz #48): bienvenida al encender, unos 7
 * segundos.
 *
 * Fondo negro; el logo oficial (assets/logo.png, tal cual) queda fijo en el
 * centro, encima del nombre y separado de él.
 * Por detrás de todo pasa una luz suave, de un lado a otro y despacio: el logo,
 * las letras de «StradaOS» y el saludo
 * se iluminan solo donde la luz queda detrás de ellos. La segunda pasada
 * termina en el centro, la luz se abre y todo
 * queda iluminado por completo; luego se desvanece hacia el launcher. Si suena
 * la voz, el final la espera (hasta unos
 * segundos más) para que el nombre se diga entero.
 *
 * Se dibuja en código (sin video ni librerías) y solo con lo que el dibujo
 * acelerado de Android 4.1 ya soporta: texto
 * y rectángulos con degradado y el mapa de bits del logo. Cada degradado tiene
 * su propio objeto (en Android 4.x el
 * dibujo acelerado guarda una sola matriz por degradado y por cuadro). Tocar la
 * pantalla o Atrás la salta.
 */
final class Welcome extends View {

    static final long DUR = 7600;
    static final String CUSTOM_FILE = "welcome_logo.png";
    // tiempos (ms)
    private static final long FADE_IN = 700, P1A = 400, P1B = 3200, P2B = 5200, REV_A = 4900, REV_B = 6100,
            HOLD = 6900, OUT = 700, VOICE_MAX = 5000;

    private static Bitmap cachedCustom;
    private static long cachedCustomStamp = -1;

    static synchronized void clearCache() {
        cachedCustom = null;
        cachedCustomStamp = -1;
    }

    static File customLogoFile(Context c) {
        return new File(c.getFilesDir(), CUSTOM_FILE);
    }

    static boolean hasCustomLogo(Context c) {
        File f = customLogoFile(c);
        return f.exists() && f.length() > 0;
    }


    static synchronized boolean saveCustomLogo(Context c, Bitmap b) {
        if (b == null)
            return false;
        File f = customLogoFile(c);
        FileOutputStream os = null;
        try {
            Bitmap opt = CarPhoto.scaled(b, 1024);
            os = new FileOutputStream(f);
            boolean ok = opt.compress(Bitmap.CompressFormat.PNG, 95, os);
            os.flush();
            os.close();
            os = null;
            if (!ok) {
                f.delete();
                return false;
            }
            cachedCustom = opt;
            cachedCustomStamp = f.lastModified();
            return true;
        } catch (Throwable e) {
            try {
                if (os != null)
                    os.close();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }


    static synchronized Bitmap loadCustomLogo(Context c) {
        File f = customLogoFile(c);
        if (!f.exists() || f.length() == 0) {
            cachedCustom = null;
            cachedCustomStamp = -1;
            return null;
        }
        long st = f.lastModified();
        if (cachedCustom != null && !cachedCustom.isRecycled() && st == cachedCustomStamp)
            return cachedCustom;
        try {
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            int maxSide = Math.max(640, Math.min(1024, Math.max(dm.widthPixels, dm.heightPixels)));
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), b);
            int sample = 1;
            while (b.outWidth / sample > maxSide || b.outHeight / sample > maxSide)
                sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), d);
            if (bmp != null) {
                cachedCustom = bmp;
                cachedCustomStamp = st;
            }
            return bmp;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Precarga la imagen de bienvenida en un hilo secundario para que al despertar
     * de ACC no bloquee la UI.
     */
    static void preloadAsync(final Context c) {
        if (c == null || !hasCustomLogo(c))
            return;
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    loadCustomLogo(app);
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    /**
     * Decodifica la imagen de bienvenida en alta resolución (hasta 1920 px)
     * conservando transparencia PNG y EXIF.
     */
    static Bitmap decodeCustomLogo(Context c, CarPhoto.Opener o) throws Exception {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int maxSide = Math.max(1280, Math.min(1920, Math.max(dm.widthPixels, dm.heightPixels)));
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        InputStream in = o.open();
        BitmapFactory.decodeStream(in, null, b);
        in.close();
        if (b.outWidth <= 0 || b.outHeight <= 0)
            throw new Exception("No es una imagen válida");
        int sample = 1;
        while (b.outWidth / sample > maxSide * 2 || b.outHeight / sample > maxSide * 2)
            sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        in = o.open();
        Bitmap bmp = BitmapFactory.decodeStream(in, null, d);
        in.close();
        if (bmp == null)
            throw new Exception("No es una imagen válida");
        int deg = 0;
        try {
            in = o.open();
            deg = CarPhoto.exifRotation(in);
            in.close();
        } catch (Throwable ignored) {
        }
        if (deg != 0) {
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (r != bmp)
                bmp.recycle();
            bmp = r;
        }
        Bitmap scaled = CarPhoto.scaled(bmp, maxSide);
        if (scaled != bmp)
            bmp.recycle();
        return scaled.isMutable() && scaled.getConfig() == Bitmap.Config.ARGB_8888
                ? scaled
                : scaled.copy(Bitmap.Config.ARGB_8888, true);
    }


    static synchronized void deleteCustomLogo(Context c) {
        customLogoFile(c).delete();
        cachedCustom = null;
        cachedCustomStamp = -1;
    }

    /** Cuando empieza a iluminarse todo (cuando suena la voz). */
    Runnable onImpact;
    /** Al terminar (quien la puso la quita). */
    Runnable onEnd;
    /** La voz, si hay: el final la espera. */
    Voice voice;
    /** Solo pruebas: la animación queda quieta en ese instante (ms). */
    long freezeAt = -1;

    private final String word = "StradaOS", greet;
    private final long fadeIn, p1a, p1b, p2b, revA, revB, holdDur, outDur;
    private Bitmap src, logo;
    private boolean customLogo;
    private long t0 = -1, outA;
    private boolean armed, impacted, ended;

    /** Deja la vista en negro absoluto encima del launcher (0 % CPU) hasta sincronizar con el audio/encendido. */
    void setArmed(boolean on) {
        armed = on;
        if (on) {
            t0 = -1;
            ended = false;
            impacted = false;
            outA = holdDur;
        }
        invalidate();
    }

    boolean isArmed() { return armed; }
    boolean isEnded() { return ended; }

    /** Arranca el cronómetro exacto (t0 = ahora) sincronizado con el inicio real del audio. */
    void startAnimation() {
        armed = false;
        ended = false;
        impacted = false;
        outA = holdDur;
        t0 = SystemClock.uptimeMillis();
        setVisibility(VISIBLE);
        invalidate();
    }

    private final Paint dimP = text(0xFF202227), litP = text(Color.WHITE), fullP = text(Color.WHITE);
    private final Paint gDimP = text(0xFF1F2126), gLitP = text(Color.WHITE), gFullP = text(0xFFD3D6DD);
    private final Paint backP = new Paint(Paint.ANTI_ALIAS_FLAG), glowP = new Paint(Paint.ANTI_ALIAS_FLAG),
            logoP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private RadialGradient litG, gLitG, backG, glowG;
    private final Matrix mx = new Matrix();
    private final android.graphics.RectF logoDst = new android.graphics.RectF();

    // medidas (px de la pantalla)
    private float W, H, u, ts, gs, by, gy, midY, gMidY, L, logoY, wordW, blockMid;

    private static final float GR = 100f; // radio base de los degradados (se escalan con la matriz)

    Welcome(Context c, String greet) {
        this(c, greet, DUR);
    }

    Welcome(Context c, String greet, long totalMs) {
        super(c);
        this.greet = greet == null ? "" : greet;
        long dur = Math.max(500L, totalMs);
        outDur = Math.max(150L, Math.min(OUT, Math.round(dur * 0.12f)));
        holdDur = Math.max(300L, dur - outDur);
        float r = holdDur / (float) HOLD;
        fadeIn = Math.max(1L, Math.round(FADE_IN * r));
        p1a = Math.round(P1A * r);
        p1b = Math.max(p1a + 1L, Math.round(P1B * r));
        p2b = Math.max(p1b + 1L, Math.round(P2B * r));
        revA = Math.round(REV_A * r);
        revB = Math.max(revA + 1L, Math.round(REV_B * r));
        outA = holdDur;
        src = loadCustomLogo(c);
        customLogo = src != null;
        if (src == null) {
            try {
                InputStream in = c.getAssets().open("logo.png");
                src = BitmapFactory.decodeStream(in);
                in.close();
            } catch (Throwable ignored) {
            }
        }
        setClickable(true);
        setFocusable(true);
        if (android.os.Build.VERSION.SDK_INT >= 21) setElevation(1000f);
        Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        for (Paint p : new Paint[] { dimP, litP, fullP })
            p.setTypeface(bold);
    }

    private static Paint text(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0)
            return;
        W = w;
        H = h;
        u = Math.min(w / 1024f, h / 600f);
        ts = 124 * u;
        dimP.setTextSize(ts);
        wordW = dimP.measureText(word);
        if (wordW > W * 0.8f) {
            ts *= W * 0.8f / wordW;
            dimP.setTextSize(ts);
            wordW = dimP.measureText(word);
        }
        litP.setTextSize(ts);
        fullP.setTextSize(ts);
        gs = 30 * u;
        gDimP.setTextSize(gs);
        float gw = gDimP.measureText(greet);
        if (gw > W * 0.9f)
            gs *= W * 0.9f / gw;
        gDimP.setTextSize(gs);
        gLitP.setTextSize(gs);
        gFullP.setTextSize(gs);
        L = 96 * u;
        logo = src;
        if (customLogo) {
            logoY = H / 2f;
            blockMid = H / 2f;
        } else {
            // bloque centrado en la pantalla: logo, espacio, nombre y saludo (medidas desde
            // la línea base del nombre)
            float gap = 38 * u;
            float top = ts * 0.74f + gap + L; // del renglón del nombre hacia arriba
            float bottom = ts * 0.62f + gs * 0.3f; // hacia abajo, hasta el pie del saludo
            by = H / 2f + (top - bottom) / 2f;
            midY = by - ts * 0.36f;
            gy = by + ts * 0.62f;
            gMidY = gy - gs * 0.35f;
            logoY = by - ts * 0.74f - gap - L / 2f;
            blockMid = (logoY + gMidY) / 2f;
        }
        if (src != null) {
            if (customLogo) {
                float k = Math.min(W / Math.max(1, src.getWidth()), H / Math.max(1, src.getHeight()));
                float lw = Math.max(16f, src.getWidth() * k);
                float lh = Math.max(16f, src.getHeight() * k);
                logoDst.set((W - lw) * 0.5f, logoY - lh * 0.5f, (W + lw) * 0.5f, logoY + lh * 0.5f);
            } else {
                float half = Math.max(8f, L * 0.5f);
                logoDst.set(W * 0.5f - half, logoY - half, W * 0.5f + half, logoY + half);
            }
        }
        // luz de las letras: blanca en el centro, un poco rosada en el borde (el rojo
        // del logo) y transparente afuera
        int[] lc = { 0xFFFFFFFF, 0xFFFFDDD4, 0x00FE3211 };
        float[] lp = { 0f, 0.5f, 1f };
        litG = new RadialGradient(0, 0, GR, lc, lp, Shader.TileMode.CLAMP);
        gLitG = new RadialGradient(0, 0, GR, lc, lp, Shader.TileMode.CLAMP);
        litP.setShader(litG);
        gLitP.setShader(gLitG);
        // la luz de atrás: blanca cálida en el centro que se vuelve roja y se apaga
        // (solo 3 colores, como todos los degradados de aquí: con 4 el dibujo por
        // software de Android 14 tumbaba el emulador)
        backG = new RadialGradient(0, 0, GR, new int[] { 0x3CFFF3EE, 0x18FE5A3C, 0x00FE3211 },
                new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP);
        backP.setShader(backG);
        // brillo rojo final detrás de todo el bloque
        glowG = new RadialGradient(0, 0, GR, new int[] { 0x46FE3211, 0x1AFE3211, 0x00FE3211 },
                new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP);
        glowP.setShader(glowG);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // Absorbe toques accidentales (o el toque de despertar pantalla) para respetar siempre el tiempo configurado
        return true;
    }

    /**
     * Salta al final (se desvanece). Si aún no había empezado la voz, tampoco
     * suena.
     */
    void skip() {
        if (armed || ended) return;
        long now = SystemClock.uptimeMillis();
        if (freezeAt >= 0) {
            freezeAt = -1;
            impacted = true;
            outA = holdDur;
            t0 = now - holdDur;
            invalidate();
            return;
        }
        long t = t0 < 0 ? 0 : now - t0;
        if (t >= outA)
            return;
        impacted = true;
        outA = Math.max(t, revB);
        t0 = now - outA;
        invalidate();
    }

    /** Milisegundos que le faltan (para no abrir otras cosas encima). */
    long remaining() {
        if (ended)
            return 0;
        if (armed)
            return holdDur + outDur + 1200L;
        long t = t0 < 0 ? 0 : SystemClock.uptimeMillis() - t0;
        return Math.max(0, outA + outDur - t);
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    private static float easeInOut(float p) {
        return (float) (0.5 - 0.5 * Math.cos(Math.PI * p));
    }

    private static int a(float f) {
        return Math.max(0, Math.min(255, Math.round(255 * f)));
    }

    /** Pone el degradado centrado en (x, y) con radios rx, ry. */
    private void place(Shader g, float x, float y, float rx, float ry) {
        mx.setScale(rx / GR, ry / GR);
        mx.postTranslate(x, y);
        g.setLocalMatrix(mx);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (W <= 0) return;
        if (armed && freezeAt < 0) {
            c.drawColor(Color.BLACK);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (t0 < 0) t0 = now;
        float t = freezeAt >= 0 ? freezeAt : now - t0;
        // el final espera a que termine la voz (como mucho VOICE_MAX más)
        if (freezeAt < 0 && t >= outA && t < holdDur + VOICE_MAX && voice != null && voice.busy()) outA = (long) t + 1;

        float ga = t < outA ? 1f : 1f - clamp((t - outA) / (float) outDur);
        float dimA = clamp(t / (float) fadeIn);
        float cx = W / 2;

        // la luz de atrás: entra por la izquierda, cruza despacio, vuelve y se queda en el centro
        float lx;
        if (t < p1b) lx = -0.25f * W + 1.5f * W * easeInOut(clamp((t - p1a) / (float) (p1b - p1a)));
        else lx = 1.25f * W - 0.75f * W * (1 - (1 - clamp((t - p1b) / (float) (p2b - p1b))) * (1 - clamp((t - p1b) / (float) (p2b - p1b))));
        float full = easeInOut(clamp((t - revA) / (float) (revB - revA)));
        float gShift = Math.round(300f * holdDur / (float) HOLD);
        float gFull = easeInOut(clamp((t - revA - gShift) / (float) (revB - revA)));
        if (t >= revA && !impacted && freezeAt < 0) {
            impacted = true;
            if (onImpact != null) try { onImpact.run(); } catch (Throwable ignored) { }
        }

        c.drawColor(Color.argb(a(ga), 0, 0, 0));

        // 1) la luz detrás de todo; al final se abre y deja un brillo rojo detrás del bloque (recortado a la pantalla para bajo consumo GPU)
        if (full < 1) {
            float rx = (customLogo ? Math.max(ts * 2.3f, W * 0.42f) : ts * 2.3f) * (1 + 1.2f * full);
            float ry = (customLogo ? Math.max(ts * 1.7f, H * 0.55f) : ts * 1.7f) * (1 + 0.8f * full);
            place(backG, lx, blockMid, rx, ry);
            backP.setAlpha(a(ga * dimA * (1 - full)));
            c.drawRect(Math.max(0, lx - rx), Math.max(0, blockMid - ry), Math.min(W, lx + rx), Math.min(H, blockMid + ry), backP);
        }
        if (full > 0) {
            float rx = customLogo ? W * 0.72f : Math.max(wordW * 0.85f, L * 2);
            float ry = customLogo ? H * 0.68f : ts * 1.9f;
            place(glowG, cx, blockMid, rx, ry);
            glowP.setAlpha(a(ga * full));
            c.drawRect(Math.max(0, cx - rx), Math.max(0, blockMid - ry), Math.min(W, cx + rx), Math.min(H, blockMid + ry), glowP);
        }

        // 2) el logo (o imagen PNG a pantalla completa): apagado, se enciende cuando la luz pasa detrás, y entero al final
        if (logo != null && !logo.isRecycled()) {
            float span = customLogo ? Math.max(ts * 1.6f, W * 0.35f) : ts * 1.6f;
            float d = (lx - cx) / span;
            float lit = Math.max(full, (float) Math.exp(-d * d));
            logoP.setAlpha(a(ga * Math.max(dimA * 0.16f, lit)));
            c.drawBitmap(logo, null, logoDst, logoP);
        }

        if (!customLogo) {
            // 3) el nombre: apagado, iluminado donde la luz queda detrás, y entero al final
            dimP.setAlpha(a(dimA * ga * (1 - full)));
            c.drawText(word, cx, by, dimP);
            if (full < 1) {
                place(litG, lx, midY, ts * 1.6f, ts * 1.2f);
                litP.setAlpha(a(ga * dimA * (1 - full)));
                c.drawText(word, cx, by, litP);
            }
            if (full > 0) {
                fullP.setAlpha(a(ga * full));
                c.drawText(word, cx, by, fullP);
            }

            // 4) el saludo, igual (un poco menos de luz)
            if (greet.length() > 0) {
                gDimP.setAlpha(a(dimA * ga * (1 - gFull)));
                c.drawText(greet, cx, gy, gDimP);
                if (gFull < 1) {
                    place(gLitG, lx, gMidY, ts * 1.5f, ts * 1.0f);
                    gLitP.setAlpha(a(ga * dimA * 0.85f * (1 - gFull)));
                    c.drawText(greet, cx, gy, gLitP);
                }
                if (gFull > 0) {
                    gFullP.setAlpha(a(ga * gFull));
                    c.drawText(greet, cx, gy, gFullP);
                }
            }
        }

        if (freezeAt >= 0) return;
        if (t >= outA + outDur) {
            if (!ended) {
                ended = true;
                post(new Runnable() { public void run() { if (onEnd != null) onEnd.run(); } });
            }
            return;
        }
        postInvalidateDelayed(25);
    }

    // ───────────────────────── voz ─────────────────────────

    /** Estado de la última voz (para Ajustes): null = bien o sin probar. */
    static volatile String voiceNote;

    /**
     * Saludo por voz con el motor de voz del sistema (sin internet). Arranca al
     * empezar la bienvenida (el motor tarda
     * en cargar en las radios lentas) y habla cuando se le pide, si ya está listo;
     * si llega tarde, habla al estar listo
     * dentro de unos segundos o no habla. Si no hay voz para el idioma, solo queda
     * el texto.
     */
    static final class Voice implements TextToSpeech.OnInitListener {
        private final Handler h = new Handler(Looper.getMainLooper());
        private final String text;
        private final Locale loc;
        private TextToSpeech tts;
        private boolean ready, want, done;
        private long wantAt, saidAt;

        Voice(Context c, String text, Locale loc) {
            this.text = text;
            this.loc = loc;
            try {
                tts = new TextToSpeech(c.getApplicationContext(), this);
            } catch (Throwable e) {
                voiceNote = "No se encontró una voz en esta pantalla";
                tts = null;
            }
            h.postDelayed(new Runnable() {
                public void run() {
                    shutdown();
                }
            }, 30000);
        }

        public void onInit(final int status) {
            // en algunas versiones llega dentro del propio constructor (sin motor de voz):
            // se atiende después
            h.post(new Runnable() {
                public void run() {
                    init(status);
                }
            });
        }

        private void init(int status) {
            if (done || tts == null)
                return;
            if (status != TextToSpeech.SUCCESS) {
                voiceNote = "No se encontró una voz en esta pantalla";
                shutdown();
                return;
            }
            try {
                Locale use = loc;
                if (tts.isLanguageAvailable(use) < TextToSpeech.LANG_AVAILABLE) {
                    use = new Locale(loc.getLanguage());
                    if (tts.isLanguageAvailable(use) < TextToSpeech.LANG_AVAILABLE)
                        use = null;
                }
                if (use == null) {
                    voiceNote = "No hay voz para este idioma en esta pantalla: solo se muestra el texto";
                    shutdown();
                    return;
                }
                tts.setLanguage(use);
                ready = true;
                voiceNote = null;
                if (want && SystemClock.uptimeMillis() - wantAt < 6000)
                    say();
            } catch (Throwable e) {
                voiceNote = "No se encontró una voz en esta pantalla";
                shutdown();
            }
        }

        void speak() {
            want = true;
            wantAt = SystemClock.uptimeMillis();
            if (ready)
                say();
        }

        @SuppressWarnings("deprecation")
        private void say() {
            if (done || tts == null)
                return;
            try {
                HashMap<String, String> p = new HashMap<String, String>();
                p.put(TextToSpeech.Engine.KEY_PARAM_STREAM, String.valueOf(AudioManager.STREAM_MUSIC));
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, p);
                // un silencio detrás: en algunas radios el sonido se corta al terminar y se
                // comía el final del nombre
                tts.playSilence(900, TextToSpeech.QUEUE_ADD, p);
            } catch (Throwable ignored) {
            }
            want = false;
            saidAt = SystemClock.uptimeMillis();
            h.postDelayed(new Runnable() {
                public void run() {
                    shutdown();
                }
            }, 15000);
        }

        private long lastSpeakChk;
        private boolean lastSpeakVal;

        /**
         * Todavía va a hablar o está hablando (cacheado 200 ms para no saturar Binder
         * en onDraw).
         */
        boolean busy() {
            if (done || tts == null)
                return false;
            long now = SystemClock.uptimeMillis();
            if (want)
                return now - wantAt < 6000;
            if (saidAt > 0 && now - saidAt < 1500)
                return true; // el motor tarda un momento en empezar
            if (now - lastSpeakChk < 200)
                return lastSpeakVal;
            lastSpeakChk = now;
            try {
                lastSpeakVal = tts.isSpeaking();
            } catch (Throwable e) {
                lastSpeakVal = false;
            }
            return lastSpeakVal;
        }

        void shutdown() {
            if (done)
                return;
            done = true;
            try {
                if (tts != null)
                    tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
        }
    }
}
