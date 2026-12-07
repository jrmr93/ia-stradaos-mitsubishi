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
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Imagen a pantalla completa al iniciar el launcher y cada vez que se apaga y
 * vuelve a encender o desbloquear
 * la pantalla. Conserva la transparencia PNG y aplica los mismos efectos de luz
 * que {@link Welcome},
 * escalados dinámicamente a la duración configurada por el usuario.
 */
final class WakeSplash {
    private WakeSplash() {
    }

    static final String FILE = "wake_splash.png";
    static final String LEGACY_FILE = "wake_splash.jpg";
    static final long DEFAULT_MS = 1000L;

    private static Bitmap cached;
    private static String cachedName;
    private static long cachedStamp = -1;

    static synchronized void clearCache() {
        cached = null;
        cachedName = null;
        cachedStamp = -1;
    }

    static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE);
    }

    private static File existingFile(Context ctx) {
        File png = file(ctx);
        if (png.exists() && png.length() > 0)
            return png;
        File jpg = new File(ctx.getFilesDir(), LEGACY_FILE);
        if (jpg.exists() && jpg.length() > 0)
            return jpg;
        return null;
    }

    static boolean exists(Context ctx) {
        return existingFile(ctx) != null;
    }

    /**
     * Decodifica la imagen elegida en alta resolución conservando transparencia PNG
     * y orientación EXIF.
     */
    static Bitmap decode(Context ctx, CarPhoto.Opener o) throws Exception {
        return Welcome.decodeCustomLogo(ctx, o);
    }

    static synchronized boolean save(Context ctx, Bitmap bmp) {
        if (bmp == null)
            return false;
        File f = file(ctx);
        FileOutputStream os = null;
        try {
            Bitmap opt = CarPhoto.scaled(bmp, 1024);
            os = new FileOutputStream(f);
            boolean ok = opt.compress(Bitmap.CompressFormat.PNG, 95, os);
            os.flush();
            os.close();
            os = null;
            if (!ok) {
                f.delete();
                return false;
            }
            new File(ctx.getFilesDir(), LEGACY_FILE).delete();
            cached = opt;
            cachedName = f.getName();
            cachedStamp = f.lastModified();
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

    static synchronized Bitmap load(Context ctx) {
        File f = existingFile(ctx);
        if (f == null) {
            cached = null;
            cachedName = null;
            cachedStamp = -1;
            return null;
        }
        long stamp = f.lastModified();
        String name = f.getName();
        if (cached != null && !cached.isRecycled() && stamp == cachedStamp && name.equals(cachedName))
            return cached;
        try {
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int maxSide = Math.max(640, Math.min(1024, Math.max(dm.widthPixels, dm.heightPixels)));
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), b);
            int sample = 1;
            while (b.outWidth / sample > maxSide || b.outHeight / sample > maxSide)
                sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (bmp != null) {
                cached = bmp;
                cachedName = name;
                cachedStamp = stamp;
            }
            return bmp;
        } catch (Throwable e) {
            return null;
        }
    }

    static void preloadAsync(final Context ctx) {
        if (ctx == null || !exists(ctx))
            return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    load(app);
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    static synchronized void delete(Context ctx) {
        file(ctx).delete();
        new File(ctx.getFilesDir(), LEGACY_FILE).delete();
        cached = null;
        cachedName = null;
        cachedStamp = -1;
    }

    /**
     * Vista a pantalla completa con los mismos efectos de luz de {@link Welcome},
     * adaptados al tiempo elegido.
     * En estado «armado» (pantalla apagada/bloqueada) dibuja el primer cuadro sin
     * consumir CPU; al encender
     * se llama a {@link #start(long)} para reproducir las luces durante el tiempo
     * configurado.
     */
    static final class SplashView extends View {
        private static final float GR = 100f;
        private static final long BASE_FADE_IN = 700, BASE_P1A = 400, BASE_P1B = 3200, BASE_P2B = 5200,
                BASE_REV_A = 4900, BASE_REV_B = 6100, BASE_HOLD = 6900, BASE_OUT = 700;

        Runnable onEnd;
        private Bitmap src;
        private boolean armed = true, ended;
        private long t0 = -1;
        private long fadeIn = 86, p1a = 49, p1b = 394, p2b = 641, revA = 604, revB = 751, holdDur = 850, outDur = 150;

        private final Paint backP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint imgP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private RadialGradient backG, glowG;
        private final Matrix mx = new Matrix();
        private final android.graphics.RectF imgDst = new android.graphics.RectF();
        private float W, H, ts;

        SplashView(Context c, Bitmap bmp) {
            super(c);
            this.src = bmp;
            setClickable(true);
            setFocusable(true);
            if (Build.VERSION.SDK_INT >= 21)
                setElevation(1000f);
        }

        void setSource(Bitmap bmp) {
            if (bmp == src)
                return;
            src = bmp;
            if (W > 0 && H > 0)
                fitBitmap();
            invalidate();
        }

        /**
         * Deja la imagen lista encima de todo sin animar (0% CPU mientras la pantalla
         * está apagada).
         */
        void arm() {
            armed = true;
            ended = false;
            t0 = -1;
            setAlpha(1f);
            setVisibility(VISIBLE);
            invalidate();
        }

        /**
         * Arranca la animación de luces escalada a totalMs y llama a onEnd al terminar.
         */
        void start(long totalMs) {
            long dur = Math.max(500L, totalMs);
            outDur = Math.max(150L, Math.min(BASE_OUT, Math.round(dur * 0.12f)));
            holdDur = Math.max(300L, dur - outDur);
            float r = holdDur / (float) BASE_HOLD;
            fadeIn = Math.max(1L, Math.round(BASE_FADE_IN * r));
            p1a = Math.round(BASE_P1A * r);
            p1b = Math.max(p1a + 1L, Math.round(BASE_P1B * r));
            p2b = Math.max(p1b + 1L, Math.round(BASE_P2B * r));
            revA = Math.round(BASE_REV_A * r);
            revB = Math.max(revA + 1L, Math.round(BASE_REV_B * r));
            armed = false;
            ended = false;
            t0 = -1;
            setAlpha(1f);
            setVisibility(VISIBLE);
            invalidate();
        }

        void skip() {
            if (armed || ended)
                return;
            long now = SystemClock.uptimeMillis();
            long t = t0 < 0 ? 0 : now - t0;
            if (t >= holdDur)
                return;
            t0 = now - holdDur;
            invalidate();
        }

        boolean isArmed() {
            return armed;
        }

        private void fitBitmap() {
            if (src == null || src.isRecycled() || W <= 0 || H <= 0) {
                imgDst.setEmpty();
                return;
            }
            float k = Math.min(W / Math.max(1, src.getWidth()), H / Math.max(1, src.getHeight()));
            float lw = Math.max(16f, src.getWidth() * k);
            float lh = Math.max(16f, src.getHeight() * k);
            imgDst.set((W - lw) * 0.5f, (H - lh) * 0.5f, (W + lw) * 0.5f, (H + lh) * 0.5f);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w <= 0 || h <= 0)
                return;
            W = w;
            H = h;
            ts = 124f * Math.min(w / 1024f, h / 600f);
            fitBitmap();
            // degradados de 3 colores (compatibles con Android 4.1+ y el dibujo por
            // software de Android 14)
            backG = new RadialGradient(0, 0, GR, new int[] { 0x3CFFF3EE, 0x18FE5A3C, 0x00FE3211 },
                    new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP);
            backP.setShader(backG);
            glowG = new RadialGradient(0, 0, GR, new int[] { 0x46FE3211, 0x1AFE3211, 0x00FE3211 },
                    new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP);
            glowP.setShader(glowG);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            return true; // absorbe toques accidentales durante el encendido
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

        private void place(Shader g, float x, float y, float rx, float ry) {
            mx.setScale(rx / GR, ry / GR);
            mx.postTranslate(x, y);
            g.setLocalMatrix(mx);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (W <= 0 || H <= 0) return;
            float cx = W / 2f, cy = H / 2f;

            if (armed) {
                c.drawColor(Color.BLACK);
                if (src != null && !src.isRecycled() && !imgDst.isEmpty()) {
                    imgP.setAlpha(a(0.24f));
                    c.drawBitmap(src, null, imgDst, imgP);
                }
                return;
            }

            long now = SystemClock.uptimeMillis();
            if (t0 < 0) t0 = now;
            float t = now - t0;

            float ga = t < holdDur ? 1f : 1f - clamp((t - holdDur) / (float) outDur);
            float dimA = clamp(t / (float) fadeIn);

            float lx;
            if (t < p1b) lx = -0.25f * W + 1.5f * W * easeInOut(clamp((t - p1a) / (float) (p1b - p1a)));
            else lx = 1.25f * W - 0.75f * W * (1 - (1 - clamp((t - p1b) / (float) (p2b - p1b))) * (1 - clamp((t - p1b) / (float) (p2b - p1b))));
            float full = easeInOut(clamp((t - revA) / (float) (revB - revA)));

            c.drawColor(Color.argb(a(ga), 0, 0, 0));

            if (backG != null && full < 1) {
                float rx = Math.max(ts * 2.3f, W * 0.42f) * (1 + 1.2f * full);
                float ry = Math.max(ts * 1.7f, H * 0.55f) * (1 + 0.8f * full);
                place(backG, lx, cy, rx, ry);
                backP.setAlpha(a(ga * dimA * (1 - full)));
                c.drawRect(Math.max(0, lx - rx), Math.max(0, cy - ry), Math.min(W, lx + rx), Math.min(H, cy + ry), backP);
            }
            if (glowG != null && full > 0) {
                float rx = W * 0.72f, ry = H * 0.68f;
                place(glowG, cx, cy, rx, ry);
                glowP.setAlpha(a(ga * full));
                c.drawRect(Math.max(0, cx - rx), Math.max(0, cy - ry), Math.min(W, cx + rx), Math.min(H, cy + ry), glowP);
            }
            if (src != null && !src.isRecycled() && !imgDst.isEmpty()) {
                float span = Math.max(ts * 1.6f, W * 0.35f);
                float d = (lx - cx) / span;
                float lit = Math.max(full, (float) Math.exp(-d * d));
                imgP.setAlpha(a(ga * Math.max(0.24f * (1 - dimA) + dimA * 0.18f, lit)));
                c.drawBitmap(src, null, imgDst, imgP);
            }

            if (t >= holdDur + outDur) {
                if (!ended) {
                    ended = true;
                    post(new Runnable() { public void run() { if (onEnd != null) onEnd.run(); } });
                }
                return;
            }
            postInvalidateDelayed(25);
        }
    }
}
