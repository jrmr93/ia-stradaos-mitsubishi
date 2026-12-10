package com.stradaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Video en lugar del mapa (Ajustes → Mapa y clima → «Tarjeta del centro:
 * Video», opción nueva; de fábrica sigue el mapa):
 * reproduce los videos de la memoria y de las USB con el reproductor de Android
 * (MP4/H.264 y la mayoría de los MKV, según
 * lo que decodifique la radio), pasa al siguiente al terminar y salta los que
 * no puede leer. «Pantalla completa» abre el
 * mismo video en VLC (u otra app de video) desde donde iba.
 *
 * Se dibuja en un TextureView (no en un VideoView, que va en una capa aparte y
 * no admite transparencia): el video se ajusta
 * a la tarjeta sin deformarse y sus bordes se desvanecen hacia el fondo del
 * tema ({@link Feather}), sin cortes rectos.
 *
 * En movimiento (más de 5 km/h por el GPS o el escáner) la imagen se tapa y el
 * audio sigue. La tapa es oscura y deja
 * ver el video muy difuminado detrás (Android 12+: difuminado en vivo; Android
 * 4–11: copias chiquitas unas 8 veces por
 * segundo con fundido). Según «video_moving»:
 * «ask» (de fábrica): pregunta «¿Quieres seguir viendo el video?» con Sí / No.
 * «Sí» abre un aviso de cuidado al
 * manejar (Main, {@link Host#confirmMoving}) y solo si el conductor lo confirma
 * se ve el video, hasta la próxima
 * detención. «No» deja la tapa (tocarla vuelve a preguntar). Así la decisión es
 * del conductor, avisado.
 * «cover»: tapa siempre, sin pregunta.
 * («warn», de la Prueba anterior, cuenta como «ask».) Sin datos de velocidad
 * (sin GPS ni escáner) cuenta como en
 * movimiento. La pregunta vuelve a salir cada vez que el carro arranca después
 * de estar detenido 5 s. Abrir el video
 * en VLC (mantener ⛶) solo funciona detenido.
 *
 * 2.35 (carrusel del centro): la tarjeta empieza inactiva y no busca videos
 * hasta que se muestra por primera vez
 * ({@link #setActive}). Al pasar al mapa se guarda el segundo y se suelta el
 * reproductor.
 */
public class VideoCard extends FrameLayout {

    /** La velocidad de ahora en km/h (GPS o escáner); NaN si no se sabe. */
    public interface Speed {
        float kmh();
    }

    /**
     * Quien muestra la tarjeta: la agranda dentro de StradaOS (0 en su lugar, 1
     * «Solo video», 2 pantalla completa).
     */
    public interface Host {
        void videoMode(VideoCard v, int mode);

        /** Lista para elegir un video ({@link #files()}, {@link #playAt}). */
        void pickVideo(VideoCard v);

        /** Cambió el estado de reproducción (pausa / reproducción) para actualizar el carrusel. */
        void onVideoStateChanged();
    }

    static final String[] EXT = { ".mp4", ".m4v", ".mkv", ".webm", ".3gp", ".mov", ".avi", ".ts" };

    private final SharedPreferences prefs;
    private final Speed speed;
    private final Host host;
    private final AudioManager audioMgr;
    private Object audioFocusReq;
    private boolean hasAudioFocus, pausedByTransientFocus, ducked;
    private TextView fullBtn;
    /**
     * Íconos de pausa/reproducir y de pantalla completa/cerrar (cambian según el
     * estado).
     */
    private CtlIcon playIco, fullIco;
    /**
     * «Solo video»: el ícono de cuatro esquinas del «Solo mapa» de Aurora (hacia
     * afuera agranda, hacia adentro vuelve).
     */
    private Aurora.Corners bigIcon;
    /** 0 en su tarjeta, 1 «Solo video», 2 pantalla completa. */
    int mode;
    /**
     * Si es true, en modo tarjeta (mode == 0) el video se ajusta de forma expansiva
     * cubriendo toda la tarjeta sin deformarse.
     */
    private boolean expansive;
    private final float s;
    /**
     * Donde se dibuja el video. 2.35 r5: se cambia por uno nuevo en cada video y en
     * cada reintento. En la radio del
     * Picanto (Android 4.2), después de un video que no abrió, la misma superficie
     * ya no recibía el siguiente (no se veía
     * nada hasta cambiar de tema, que la recreaba) y el último cuadro del video
     * anterior se quedaba a la vista.
     */
    private TextureView tex;
    /**
     * La transformación de {@link #fit} (se aplica también al TextureView nuevo).
     */
    private android.graphics.Matrix texMatrix;
    /**
     * Cuadros que llegaron desde que se abrió el video de ahora (0 = todavía no se
     * ve nada).
     */
    private int frames;
    /**
     * El reproductor ya está listo: antes, en las radios MediaTek,
     * getDuration/getCurrentPosition dan basura.
     */
    private boolean prepared;
    /** Reintentos del video de ahora (se reinician al cambiar de video). */
    private int tries;
    /**
     * Videos seguidos que no se pudieron abrir (si son todos los de la lista, se
     * deja de saltar).
     */
    private int failStreak;
    /**
     * Lo que se sabe del archivo de ahora (códec, tamaño), para los avisos y el
     * diagnóstico.
     */
    private VideoLog.Info info;
    private long openAt;
    /** Archivo esperando a que terminen las miniaturas para abrirse. */
    private File pending;
    private long waitSince;

    /**
     * 2.35 r5: en muchas radios hay un solo decodificador de video. Si el selector
     * está sacando una miniatura cuando se
     * abre un video, el reproductor no consigue el decodificador y el video «no se
     * puede reproducir» (o suena sin
     * imagen). Por eso: el reproductor espera a que terminen las miniaturas en
     * curso ({@link #extracting}) y las
     * miniaturas no empiezan mientras un video está abriendo
     * ({@link #openingUntil}).
     */
    static final java.util.concurrent.atomic.AtomicInteger extracting = new java.util.concurrent.atomic.AtomicInteger();
    static volatile long openingUntil;
    /**
     * Hay un reproductor abierto (las miniaturas que fallen ahora se reintentan
     * después).
     */
    static volatile boolean playerBusy;
    /**
     * El video, del tamaño que le toca para no deformarse, con los bordes
     * desvanecidos.
     */
    private final Feather videoBox;
    /**
     * La línea iluminada alrededor del video, como las tarjetas del tema Cobalto.
     */
    private final GlowEdge edge;
    private MediaPlayer mp;
    private Surface surface;
    private File current;
    private int vw, vh;
    private final TextView title, empty, playBtn;
    private final LinearLayout bar;
    /**
     * 2.35: barra de línea de tiempo (posición / duración; arrastrar para adelantar
     * o retroceder).
     */
    private final Timeline line;
    /** Capa del tamaño del video con el título y los controles. */
    private final FrameLayout ui;
    private final Handler h = new Handler(Looper.getMainLooper());
    private List<File> list = new ArrayList<File>();
    private int at = -1, resumeMs;
    private boolean paused, scanning, active, visiblePage, loaded;

    private final AudioManager.OnAudioFocusChangeListener focusListener = new AudioManager.OnAudioFocusChangeListener() {
        public void onAudioFocusChange(final int change) {
            h.post(new Runnable() {
                public void run() {
                    if (change == AudioManager.AUDIOFOCUS_LOSS) {
                        pauseForExternalMedia();
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        if (!paused && mp != null && prepared) {
                            try {
                                if (mp.isPlaying()) {
                                    mp.pause();
                                    pausedByTransientFocus = true;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        if (mp != null && prepared) {
                            try {
                                mp.setVolume(0.25f, 0.25f);
                                ducked = true;
                            } catch (Throwable ignored) {
                            }
                        }
                    } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                        if (ducked && mp != null && prepared) {
                            try {
                                mp.setVolume(1f, 1f);
                            } catch (Throwable ignored) {
                            }
                            ducked = false;
                        }
                        if (pausedByTransientFocus) {
                            pausedByTransientFocus = false;
                            if (active && !paused && mp != null && prepared) {
                                try {
                                    mp.start();
                                    if (visiblePage && line.dur > 0) {
                                        h.removeCallbacks(timeTick);
                                        h.post(timeTick);
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                }
            });
        }
    };

    public VideoCard(Context c, float scale, SharedPreferences p, Speed sp, Host hs) {
        super(c);
        s = scale;
        prefs = p;
        speed = sp;
        host = hs;
        audioMgr = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        tex = makeTexture();
        videoBox = new Feather(c, 14f * scale);
        videoBox.addView(tex, new LayoutParams(-1, -1));
        addView(videoBox, new LayoutParams(-1, -1, Gravity.CENTER));
        edge = new GlowEdge(c, Main.LIGHT, scale);
        if (android.os.Build.VERSION.SDK_INT >= 16)
            edge.setLayerType(LAYER_TYPE_HARDWARE, null);
        addView(edge, new LayoutParams(-1, -1, Gravity.CENTER));

        // Controles dentro del video (título arriba, botones abajo al centro), no en el
        // borde de la tarjeta: cada tema
        // pone ahí sus propios botones (Faro: búsqueda, navegación y zoom) y los
        // tapaban. Aparecen al tocar el video y
        // se esconden solos a los 4 s mientras reproduce; en pausa quedan a la vista.
        ui = new FrameLayout(c);
        ui.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                controls(bar.getVisibility() != VISIBLE);
            }
        });
        title = text(13, Color.WHITE, true);
        title.setShadowLayer(4 * s, 0, 0, Color.BLACK);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LayoutParams tl = new LayoutParams(-1, -2, Gravity.TOP);
        tl.setMargins(Math.round(16 * s), Math.round(12 * s), Math.round(16 * s), 0);
        ui.addView(title, tl);
        bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER);
        // íconos dibujados en código: Android 4.1/4.2 no tienen ⏮ ⏭ ☰ ⛶ ▶ en su letra
        // (salían cuadros vacíos)
        playBtn = button("");
        TextView prev = button(""), nxt = button(""), big = button(""), fb = button(""), pick = button("");
        playIco = new CtlIcon(c, CtlIcon.PAUSE);
        fullIco = new CtlIcon(c, CtlIcon.FULL);
        pick.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null && !list.isEmpty())
                    host.pickVideo(VideoCard.this);
                controls(true);
            }
        });
        title.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null && !list.isEmpty())
                    host.pickVideo(VideoCard.this);
                controls(true);
            }
        });
        FrameLayout bigBox = new FrameLayout(c);
        bigIcon = new Aurora.Corners(c, Color.WHITE, 1.8f * s);
        LayoutParams il = new LayoutParams(Math.round(22 * s), Math.round(22 * s), Gravity.CENTER);
        bigBox.addView(big, new LayoutParams(-1, -1));
        bigBox.addView(bigIcon, il);
        prev.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                prev();
                controls(true);
            }
        });
        playBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                toggle();
                controls(true);
            }
        });
        nxt.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                next();
                controls(true);
            }
        });
        fullBtn = fb;
        // «Solo video»: ocupa el inicio entre la hora y el dock, en todos los temas
        // (como el «Solo mapa» de Aurora)
        big.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null)
                    host.videoMode(VideoCard.this, mode == 1 ? 0 : 1);
                controls(true);
            }
        });
        // toque: pantalla completa dentro de StradaOS; mantener: abrir en VLC u otra app
        fb.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null)
                    host.videoMode(VideoCard.this, mode == 2 ? 0 : 2);
                else
                    fullscreen();
                controls(true);
            }
        });
        fb.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) {
                fullscreen();
                return true;
            }
        });
        for (View b : new View[] { iconBox(pick, new CtlIcon(c, CtlIcon.LIST)),
                iconBox(prev, new CtlIcon(c, CtlIcon.PREV)), iconBox(playBtn, playIco),
                iconBox(nxt, new CtlIcon(c, CtlIcon.NEXT)), bigBox, iconBox(fb, fullIco) }) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Math.round(46 * s), Math.round(40 * s));
            l.setMargins(Math.round(4 * s), 0, Math.round(4 * s), 0);
            bar.addView(b, l);
        }
        LayoutParams bl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bl.bottomMargin = Math.round(14 * s);
        ui.addView(bar, bl);
        bar.setVisibility(INVISIBLE); // aparecen con el primer video (sin videos no hay controles vacíos)
        line = new Timeline(c, s, new Timeline.L() {
            public void seek(int ms, boolean done) {
                seekVideo(ms, done);
                if (done)
                    controls(true);
            }

            public void touching() {
                h.removeCallbacks(hideControls);
            }
        });
        LayoutParams ll = new LayoutParams(-1, Math.round(56 * s), Gravity.BOTTOM);
        ll.setMargins(Math.round(14 * s), 0, Math.round(14 * s), Math.round(58 * s));
        ui.addView(line, ll);
        line.setVisibility(INVISIBLE);
        addView(ui, new LayoutParams(-1, -1, Gravity.CENTER));

        empty = text(15, 0xFFB8BEC6, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Math.round(24 * s), 0, Math.round(24 * s), 0);
        addView(empty, new LayoutParams(-1, -1, Gravity.CENTER));
        empty.setVisibility(GONE);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!visiblePage && mode == 0)
            return false;
        return super.dispatchTouchEvent(ev);
    }

    private void requestAudioFocus() {
        if (audioMgr == null)
            return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                if (audioFocusReq == null) {
                    AudioAttributes aa = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build();
                    audioFocusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(aa)
                            .setAcceptsDelayedFocusGain(false)
                            .setOnAudioFocusChangeListener(focusListener, h)
                            .build();
                }
                int r = audioMgr.requestAudioFocus((AudioFocusRequest) audioFocusReq);
                hasAudioFocus = (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            } else {
                int r = audioMgr.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
                hasAudioFocus = (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            }
            pausedByTransientFocus = false;
            ducked = false;
        } catch (Throwable ignored) {
        }
    }

    private void abandonAudioFocus() {
        if (audioMgr == null || !hasAudioFocus)
            return;
        hasAudioFocus = false;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26 && audioFocusReq != null) {
                audioMgr.abandonAudioFocusRequest((AudioFocusRequest) audioFocusReq);
            } else {
                audioMgr.abandonAudioFocus(focusListener);
            }
        } catch (Throwable ignored) {
        }
    }

    private void notifyHostState() {
        if (host != null) {
            try {
                host.onVideoStateChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Un TextureView con su escucha: solo el que está puesto ({@link #tex}) abre y
     * cierra el reproductor.
     */
    private TextureView makeTexture() {
        final TextureView t = new TextureView(getContext());
        t.setOpaque(true);
        t.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            private Surface mine;

            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int hh) {
                if (t != tex)
                    return;
                mine = new Surface(st);
                surface = mine;
                if (current != null && active && !paused)
                    open(current);
            }

            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int hh) {
            }

            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (t == tex) {
                    if (mp != null) {
                        resumeMs = position();
                        closePlayer();
                    }
                    surface = null;
                }
                if (mine != null) {
                    mine.release();
                    mine = null;
                }
                return true;
            }

            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                if (t != tex)
                    return;
                if (frames == 0) {
                    frames = 1;
                    firstFrame();
                } else if (frames < 10) {
                    frames++;
                }
            }
        });
        if (texMatrix != null)
            t.setTransform(texMatrix);
        return t;
    }

    /**
     * Cambia el TextureView por uno nuevo (sin el último cuadro del video anterior
     * y con una superficie limpia).
     */
    private void newTexture() {
        closePlayer();
        TextureView old = tex;
        tex = makeTexture();
        surface = null;
        hdrOn = null;
        videoBox.addView(tex, 0, new LayoutParams(-1, -1));
        if (old != null)
            videoBox.removeView(old); // su escucha suelta su superficie
    }

    /**
     * Página visible del carrusel: la primera vez busca y arranca los videos; al cambiar a otro
     * menú del inicio, el video sigue reproduciéndose sin pausa ni recarga (solo se detiene la
     * actualización visual de la barra de tiempo para ahorrar CPU).
     */
    void setActive(boolean on) {
        visiblePage = on;
        if (on) {
            active = true;
            if (!loaded) {
                loaded = true;
                load();
            } else if (mp == null && current != null && surface != null && !held && !paused) {
                open(current);
            } else if (mp != null && prepared) {
                int d = videoDuration(mp);
                if (d > 0) {
                    line.set(position(), d);
                    updateTimelineLayout(bar.getVisibility() == VISIBLE);
                    line.setVisibility(VISIBLE);
                    h.removeCallbacks(timeTick);
                    if (!paused)
                        h.post(timeTick);
                }
            }
            if (vw > 0 && vh > 0)
                fit(vw, vh);
        } else {
            if (at >= 0 && mp != null && prepared) {
                resumeMs = position();
                prefs.edit().putInt("video_pos", resumeMs).apply();
            }
            h.removeCallbacks(hideControls);
            h.removeCallbacks(timeTick);
            h.removeCallbacks(grabThumb);
        }
        notifyHostState();
    }

    boolean isActive() {
        return active;
    }

    boolean isKeepAlivePlaying() {
        return active && loaded && !paused && current != null && (mp != null || pending != null);
    }

    boolean isPlayingNow() {
        try {
            return mp != null && prepared && mp.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Pausa el video porque se abrió o comenzó a sonar otra app (Spotify, Android Auto, CarPlay, Radio, etc.). */
    void pauseForExternalMedia() {
        if (at >= 0 && mp != null && prepared) {
            resumeMs = position();
            prefs.edit().putInt("video_pos", resumeMs).apply();
        }
        paused = true;
        pausedByTransientFocus = false;
        try {
            if (mp != null && prepared && mp.isPlaying())
                mp.pause();
        } catch (Throwable ignored) {
        }
        playIco.set(CtlIcon.PLAY);
        h.removeCallbacks(timeTick);
        abandonAudioFocus();
        notifyHostState();
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setTextSize(0, sp * s);
        t.setTextColor(color);
        if (bold)
            t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /**
     * El botón con su ícono encima, centrado (el ícono no toma los toques: van al
     * botón).
     */
    private View iconBox(TextView b, View icon) {
        FrameLayout box = new FrameLayout(getContext());
        box.addView(b, new LayoutParams(-1, -1));
        box.addView(icon, new LayoutParams(Math.round(22 * s), Math.round(22 * s), Gravity.CENTER));
        return box;
    }

    /**
     * Íconos de los controles del video, dibujados (iguales en Android 4.1 y en
     * Android 15).
     */
    static class CtlIcon extends View {
        static final int PREV = 0, NEXT = 1, LIST = 2, PLAY = 3, PAUSE = 4, FULL = 5, CLOSE = 6;
        private int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), st = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();

        CtlIcon(Context c, int kind) {
            super(c);
            this.kind = kind;
            p.setColor(Color.WHITE);
            st.setColor(Color.WHITE);
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeCap(Paint.Cap.ROUND);
            st.setStrokeJoin(Paint.Join.ROUND);
        }

        void set(int k) {
            if (k != kind) {
                kind = k;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), hh = getHeight(), u = Math.min(w, hh) / 22f, cx = w / 2, cy = hh / 2;
            st.setStrokeWidth(2.2f * u);
            path.reset();
            switch (kind) {
                case PREV:
                case NEXT: {
                    float d = kind == PREV ? -1 : 1;
                    c.drawRect(cx + d * 6 * u - u, cy - 7 * u, cx + d * 6 * u + u, cy + 7 * u, p);
                    path.moveTo(cx + d * 4 * u, cy);
                    path.lineTo(cx - d * 7 * u, cy - 7 * u);
                    path.lineTo(cx - d * 7 * u, cy + 7 * u);
                    path.close();
                    c.drawPath(path, p);
                    break;
                }
                case LIST:
                    for (int i = -1; i <= 1; i++)
                        c.drawLine(cx - 7 * u, cy + i * 6 * u, cx + 7 * u, cy + i * 6 * u, st);
                    break;
                case PLAY:
                    path.moveTo(cx - 5 * u, cy - 8 * u);
                    path.lineTo(cx + 8 * u, cy);
                    path.lineTo(cx - 5 * u, cy + 8 * u);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE:
                    c.drawRect(cx - 6 * u, cy - 7 * u, cx - 2 * u, cy + 7 * u, p);
                    c.drawRect(cx + 2 * u, cy - 7 * u, cx + 6 * u, cy + 7 * u, p);
                    break;
                case FULL: {
                    float a = 8 * u, b = 3.5f * u;
                    for (int sx = -1; sx <= 1; sx += 2)
                        for (int sy = -1; sy <= 1; sy += 2) {
                            path.moveTo(cx + sx * a, cy + sy * (a - b));
                            path.lineTo(cx + sx * a, cy + sy * a);
                            path.lineTo(cx + sx * (a - b), cy + sy * a);
                        }
                    c.drawPath(path, st);
                    break;
                }
                case CLOSE:
                    c.drawLine(cx - 6 * u, cy - 6 * u, cx + 6 * u, cy + 6 * u, st);
                    c.drawLine(cx + 6 * u, cy - 6 * u, cx - 6 * u, cy + 6 * u, st);
                    break;
            }
        }
    }

    private TextView button(String label) {
        TextView b = text(18, Color.WHITE, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xB0202428);
        g.setCornerRadius(12 * s);
        b.setBackgroundDrawable(g);
        return b;
    }

    // ───────────────────────── lista de videos ─────────────────────────

    /**
     * Busca los videos en otro hilo (en una USB grande tarda unos segundos) y
     * arranca donde había quedado.
     */
    void load() {
        if (scanning)
            return;
        scanning = true;
        empty.setText(I18n.t("Buscando videos en la memoria y las USB…"));
        empty.setVisibility(VISIBLE);
        final String dir = prefs.getString("video_dir", "");
        final boolean flat = prefs.getBoolean("video_flat", false);
        new Thread(new Runnable() {
            public void run() {
                // lo que decodifica la pantalla, una sola vez y antes del primer video (en
                // Android 4.x leerlo abre los
                // decodificadores: con un video sonando podría trabarlo)
                try {
                    VideoLog.ensureDecoders();
                } catch (Throwable ignored) {
                }
                List<File> f0 = flat ? folder(new File(dir)) : find(dir);
                // la carpeta elegida en «Elegir video» ya no está (USB quitada): se buscan
                // todos
                if (flat && f0.isEmpty())
                    f0 = find("");
                final List<File> found = f0;
                h.post(new Runnable() {
                    public void run() {
                        scanning = false;
                        list = found;
                        if (list.isEmpty()) {
                            empty.setText(I18n.t(
                                    "No hay videos. Copia videos (MP4 o MKV) a la memoria o a una USB, o elige la carpeta en Ajustes → Mapa y clima."));
                            empty.setVisibility(VISIBLE);
                            title.setText("");
                            h.removeCallbacks(hideControls);
                            bar.setVisibility(INVISIBLE);
                            return;
                        }
                        empty.setVisibility(GONE);
                        // «Elegir video» abre al instante: su búsqueda se arma unos segundos después
                        // (sin estorbar al video)
                        h.postDelayed(new Runnable() {
                            public void run() {
                                try {
                                    VideoPicker.prewarm(getContext());
                                } catch (Throwable ignored) {
                                }
                            }
                        }, 4000);
                        String last = prefs.getString("video_last", "");
                        int i = 0;
                        for (int k = 0; k < list.size(); k++)
                            if (list.get(k).getAbsolutePath().equals(last))
                                i = k;
                        resumeMs = last.length() > 0 && list.get(i).getAbsolutePath().equals(last)
                                ? prefs.getInt("video_pos", 0)
                                : 0;
                        play(i);
                    }
                });
            }
        }, "StradaVideos").start();
    }

    /**
     * Videos de una carpeta (o de toda la memoria y las USB si «dir» está vacía),
     * ordenados por carpeta y nombre.
     */
    static List<File> find(String dir) {
        java.util.LinkedHashSet<String> roots = new java.util.LinkedHashSet<String>();
        if (dir != null && dir.length() > 0)
            roots.add(dir);
        else {
            roots.add(android.os.Environment.getExternalStorageDirectory().getAbsolutePath());
            String sec = System.getenv("SECONDARY_STORAGE");
            if (sec != null)
                for (String r : sec.split(":"))
                    if (r.length() > 0)
                        roots.add(r);
            roots.add("/storage");
            roots.add("/mnt");
        }
        List<File> out = new ArrayList<File>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        int[] budget = { 6000 };
        for (String r : roots)
            scan(new File(r), 0, out, seen, budget);
        Collections.sort(out, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath());
            }
        });
        return out;
    }

    static void scan(File d, int depth, List<File> out, java.util.Set<String> seen, int[] budget) {
        if (depth > 5 || budget[0]-- <= 0 || out.size() >= 1000)
            return;
        String canon;
        try {
            canon = d.getCanonicalPath();
        } catch (Throwable e) {
            return;
        }
        if (!seen.add(canon))
            return;
        File[] fs;
        try {
            fs = d.listFiles();
        } catch (Throwable e) {
            return;
        }
        if (fs == null)
            return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith("."))
                continue;
            if (f.isDirectory()) {
                if (n.equals("Android") || n.equals("obb") || n.equals("asec") || n.equals("secure")
                        || n.equals("runtime"))
                    continue;
                scan(f, depth + 1, out, seen, budget);
            } else if (isVideo(n) && f.length() > 100 * 1024) {
                String c;
                try {
                    c = f.getCanonicalPath();
                } catch (Throwable e) {
                    continue;
                }
                if (seen.add(c))
                    out.add(f);
            }
        }
    }

    /**
     * 2.35: los videos de una sola carpeta (sin subcarpetas), por nombre: la lista
     * que se eligió en «Elegir video».
     */
    static List<File> folder(File d) {
        List<File> out = new ArrayList<File>();
        File[] fs;
        try {
            fs = d.listFiles();
        } catch (Throwable e) {
            fs = null;
        }
        if (fs != null)
            for (File f : fs)
                if (!f.getName().startsWith(".") && f.isFile() && isVideo(f.getName()) && f.length() > 100 * 1024)
                    out.add(f);
        Collections.sort(out, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return out;
    }

    static boolean isVideo(String name) {
        String n = name.toLowerCase(Locale.US);
        for (String e : EXT)
            if (n.endsWith(e))
                return true;
        return false;
    }

    // ───────────────────────── reproducción ─────────────────────────

    private String name() {
        return at >= 0 && at < list.size() ? list.get(at).getName() : "";
    }

    private void play(int i) {
        if (list.isEmpty())
            return;
        at = (i + list.size()) % list.size();
        File f = list.get(at);
        title.setText((at + 1) + "/" + list.size() + " · " + f.getName());
        controls(true);
        prefs.edit().putString("video_last", f.getAbsolutePath()).putInt("video_pos", 0).apply();
        tries = 0;
        h.removeCallbacks(pictureCheck);
        empty.setVisibility(GONE);
        // En Android 5+ se reutiliza la misma superficie si sigue válida (transición más rápida y sin fugas EGL).
        // En Android 4.x o si no hay superficie válida, se crea una nueva.
        if (android.os.Build.VERSION.SDK_INT < 21 || surface == null || !surface.isValid()) {
            if (frames > 0 || current != null)
                newTexture();
        }
        open(f);
    }

    /**
     * Abre el video en el TextureView; si todavía no hay superficie, se abre cuando
     * aparezca.
     */
    private void open(final File f) {
        if (current != f) {
            info = null;
            tries = 0;
            probing = null;
        }
        current = f;
        closePlayer();
        h.removeCallbacks(pendingOpen);
        line.set(0, 0);
        if (surface == null || !active || held)
            return;
        long now = android.os.SystemClock.uptimeMillis();
        // las miniaturas no empiezan mientras abre; si hay una en curso, se espera a
        // que suelte el decodificador (hasta 3 s)
        openingUntil = now + 6000;
        if (extracting.get() > 0) {
            if (pending != f) {
                pending = f;
                waitSince = now;
            }
            if (now - waitSince < 3000) {
                h.postDelayed(pendingOpen, 120);
                return;
            }
            VideoLog.log(I18n.t("Miniatura en curso: se abre igual") + " · " + f.getName());
        }
        pending = null;
        if (info == null && probing != f) {
            probing = f;
            probe(f);
        }
        final MediaPlayer m = new MediaPlayer();
        mp = m;
        playerBusy = true;
        prepared = false;
        frames = 0;
        openAt = now;
        VideoLog.log(I18n.t("Abrir") + " " + f.getName() + " · " + (f.length() / 1024) + " KB"
                + (tries > 0 ? " · " + I18n.t("reintento") + " " + tries : "") + (tries == 1 ? " · fd" : ""));
        // 2.35 r6: el primer reintento abre el archivo y le pasa el descriptor
        // (FileDescriptor) en vez de la ruta: algunas
        // radios MediaTek leen distinto por la ruta (nombres con espacios, extensión) y
        // por el archivo abierto
        final boolean byFd = tries == 1;
        try {
            if (byFd) {
                fdStream = new java.io.FileInputStream(f);
                m.setDataSource(fdStream.getFD());
            } else
                m.setDataSource(f.getAbsolutePath());
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                m.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build());
            } else {
                m.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            m.setScreenOnWhilePlaying(true);
            m.setSurface(surface);
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer p) {
                    if (mp != m)
                        return;
                    prepared = true;
                    openingUntil = android.os.SystemClock.uptimeMillis() + 1500;
                    fit(m.getVideoWidth(), m.getVideoHeight());
                    int start = resumeMs;
                    if (resumeMs > 0) {
                        m.seekTo(resumeMs);
                        resumeMs = 0;
                    }
                    if (!paused) {
                        requestAudioFocus();
                        m.start();
                    }
                    notifyHostState();
                    int d = videoDuration(m);
                    line.set(start, d);
                    updateTimelineLayout(bar.getVisibility() == VISIBLE);
                    if (d > 0) {
                        line.setVisibility(VISIBLE);
                        h.removeCallbacks(timeTick);
                        if (visiblePage && !paused)
                            h.post(timeTick);
                    }
                    VideoLog.log(I18n.t("Preparado") + " " + m.getVideoWidth() + "×" + m.getVideoHeight() + " · "
                            + VideoPicker.time(d)
                            + " · " + (android.os.SystemClock.uptimeMillis() - openAt) + " ms");
                    // si en unos segundos no llega ningún cuadro (suena sin imagen), se reintenta o
                    // se avisa
                    h.removeCallbacks(pictureCheck);
                    h.postDelayed(pictureCheck, 4000);
                }
            });
            m.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                public void onVideoSizeChanged(MediaPlayer p, int w, int hh) {
                    if (mp == m)
                        fit(w, hh);
                }
            });
            m.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer p) {
                    if (mp == m)
                        next();
                }
            });
            m.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                public boolean onInfo(MediaPlayer p, int what, int extra) {
                    // 3 = primer cuadro (se anota aparte); el mismo aviso seguido se anota una vez
                    String k = what + "/" + extra;
                    if (mp == m && what != 3 && !k.equals(lastInfo)) {
                        lastInfo = k;
                        VideoLog.log("info " + k);
                    }
                    return false;
                }
            });
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer p, int what, int extra) {
                    if (mp == m)
                        failedOrRetry(f, "error " + what + "/" + extra);
                    return true;
                }
            });
            m.prepareAsync();
        } catch (Throwable t) {
            failedOrRetry(f, t.getClass().getSimpleName());
        }
    }

    private String lastInfo;
    /** Archivo cuyo formato se está leyendo (no se lee dos veces al reintentar). */
    private File probing;

    /** Abre el video que esperaba a las miniaturas. */
    private final Runnable pendingOpen = new Runnable() {
        public void run() {
            File f = pending;
            if (f != null && active && current == f && mp == null && surface != null)
                open(f);
        }
    };

    /**
     * Duración del reproductor ya listo (0 si no se sabe; las radios a veces dan
     * cientos de horas).
     */
    private static int duration(MediaPlayer m) {
        try {
            int d = m != null ? m.getDuration() : 0;
            return d > 0 && d < 24 * 3600 * 1000 ? d : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Duración real del video: primero MediaPlayer, con respaldo del contenedor
     * (MediaExtractor / MetadataRetriever / MP4).
     */
    private int videoDuration(MediaPlayer m) {
        if (info != null && info.durMs > 0)
            return info.durMs;
        if (line != null && line.dur > 0)
            return line.dur;
        int d = duration(m);
        if (d > 0)
            return d;
        return 0;
    }

    /** Llegó el primer cuadro del video de ahora. */
    private void firstFrame() {
        failStreak = 0;
        h.removeCallbacks(pictureCheck);
        thumbTries = 0;
        h.removeCallbacks(grabThumb);
        if (visiblePage && current != null) {
            final File f = current;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        File mark = badMark(f);
                        if (mark.exists())
                            mark.delete();
                        boolean hasThumb = new File(new File(getContext().getCacheDir(), "vthumbs"),
                                VideoPicker.Thumbs.key(f) + ".jpg").exists();
                        if (!hasThumb) {
                            h.postDelayed(grabThumb, 2500);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "StradaVideoThumbChk").start();
        }
        if (empty.getVisibility() == VISIBLE && !list.isEmpty() && !scanning)
            empty.setVisibility(GONE);
        VideoLog.log(I18n.t("Primer cuadro") + " · " + (android.os.SystemClock.uptimeMillis() - openAt) + " ms");
    }

    private int thumbTries;

    private final Runnable grabThumb = new Runnable() {
        public void run() {
            final File f = current;
            if (f == null || mp == null || !prepared || frames < 5 || tex == null || vw <= 0 || vh <= 0
                    || !visiblePage || paused)
                return;
            Bitmap b = null;
            try {
                int w = 160, hh = Math.max(1, Math.round(160f * vh / vw));
                if (hh > 280) {
                    hh = 280;
                    w = Math.max(1, Math.round(280f * vw / vh));
                }
                b = tex.getBitmap(w, hh);
            } catch (Throwable ignored) {
            }
            if (b == null)
                return;
            if (dark(b)) {
                b.recycle();
                if (++thumbTries < 2)
                    h.postDelayed(this, 3000);
                return;
            }
            VideoPicker.Thumbs.fromPlayer(getContext(), f, b, line.dur);
        }
    };

    /** Casi negra (fundido de entrada o cuadro vacío). */
    private static boolean dark(Bitmap b) {
        long sum = 0;
        int n = 0, w = b.getWidth(), hh = b.getHeight();
        for (int y = 1; y < 6; y++)
            for (int x = 1; x < 6; x++) {
                int c = b.getPixel(x * w / 6, y * hh / 6);
                sum += ((c >> 16) & 0xFF) + ((c >> 8) & 0xFF) + (c & 0xFF);
                n++;
            }
        return sum / (n * 3) < 10;
    }

    /**
     * Listo y sonando, pero sin ningún cuadro: el decodificador de video no arrancó
     * (el audio sí).
     */
    private final Runnable pictureCheck = new Runnable() {
        public void run() {
            if (mp == null || !prepared || frames > 0 || paused || !active || current == null)
                return;
            boolean playing;
            try {
                playing = mp.isPlaying();
            } catch (Throwable t) {
                playing = false;
            }
            if (!playing)
                return;
            if (info != null && !info.video)
                return; // solo audio (un .mp4 sin video): nada que mostrar
            final File f = current;
            // si la pantalla ya dijo que no puede con este video, no se reintenta (el audio
            // sigue)
            if (tries < 2 && !knownBad()) {
                failedOrRetry(f, I18n.t("sin imagen"));
                return;
            }
            VideoLog.log(I18n.t("sin imagen") + " · " + f.getName());
            String d = detail();
            showProblem(
                    I18n.t("La pantalla no puede mostrar la imagen de este video") + (d.length() > 0 ? "\n" + d : ""));
        }
    };

    /**
     * Aviso en el centro del video (no se esconde con los controles) y la forma de
     * verlo igual.
     */
    private void showProblem(String msg) {
        empty.setText(msg + "\n\n"
                + (knownBad()
                        ? I18n.t("Conviértelo a H.264 de 720p o 1080p horizontal, a 30 cuadros por segundo") + "\n"
                        : "")
                + I18n.t("Mantén presionado el botón de pantalla completa para abrirlo en VLC u otra app"));
        empty.setVisibility(VISIBLE);
    }

    /**
     * Si un video no abre (o suena sin imagen), se reintenta hasta dos veces con
     * una superficie nueva: al cambiar de
     * video el decodificador del anterior a veces todavía no está libre (videos
     * 4K/8K), y en radios con un solo
     * decodificador puede estar ocupado un momento. Solo si vuelve a fallar se
     * avisa y se pasa al siguiente.
     */
    private void failedOrRetry(final File f, String why) {
        VideoLog.log("[!] " + why + " · " + f.getName()
                + (info != null && info.ok != null && !info.ok ? " · " + info.why : ""));
        final int pos = prepared ? position() : resumeMs;
        closePlayer();
        if (tries < 2 && !knownBad()) {
            tries++;
            h.postDelayed(new Runnable() {
                public void run() {
                    if (!active || current != f || mp != null)
                        return;
                    resumeMs = pos;
                    newTexture(); // el TextureView nuevo abre el video cuando tenga su superficie
                    current = f;
                }
            }, tries == 1 ? 700 : 1500);
            return;
        }
        failed();
    }

    /**
     * Formato que la radio no decodifica: se avisa y se pasa al siguiente (VLC u
     * otra app quizá sí lo lean).
     */
    private void failed() {
        closePlayer();
        if (!active)
            return;
        failStreak++;
        if (current != null) {
            final File mark = badMark(current);
            new Thread(new Runnable() {
                public void run() {
                    try {
                        mark.getParentFile().mkdirs();
                        new java.io.FileOutputStream(mark).close();
                    } catch (Throwable ignored) {
                    }
                }
            }, "StradaVideoMark").start();
        }
        String d = detail();
        title.setText(I18n.t("No se puede reproducir aquí") + ": " + name());
        showProblem(I18n.t("No se puede reproducir aquí") + ": " + name() + (d.length() > 0 ? "\n" + d : ""));
        if (failStreak >= list.size()) {
            // ninguno abre: no se sigue dando vueltas
            VideoLog.log(I18n.t("Ningún video de la lista se pudo abrir"));
            return;
        }
        final File f = current;
        h.postDelayed(new Runnable() {
            public void run() {
                if (current == f && mp == null && active)
                    next();
            }
        }, 3000);
    }

    private void closePlayer() {
        h.removeCallbacks(pictureCheck);
        h.removeCallbacks(grabThumb);
        prepared = false;
        playerBusy = false;
        if (mp != null) {
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
            mp = null;
        }
        if (fdStream != null) {
            try {
                fdStream.close();
            } catch (Throwable ignored) {
            }
            fdStream = null;
        }
        abandonAudioFocus();
    }

    /**
     * El selector está abierto en Android 4: el video soltó el decodificador para
     * que se puedan hacer las miniaturas.
     */
    private boolean held;

    /**
     * 2.35 r6: en Android 4 (radios con un solo decodificador, como el Picanto),
     * mientras el selector está abierto el
     * video se detiene y suelta el decodificador: con el video sonando, las
     * miniaturas no salían. Queda el último
     * cuadro a la vista y, si se cierra sin elegir, sigue desde donde iba. Las
     * miniaturas quedan guardadas.
     */
    void holdForPicker(boolean on) {
        if (on == held)
            return;
        held = on;
        if (on) {
            h.removeCallbacks(pendingOpen);
            if (mp != null) {
                resumeMs = position();
                closePlayer();
            }
        } else if (active && current != null && mp == null && surface != null)
            open(current);
    }

    /**
     * El archivo abierto cuando el reproductor lee por descriptor (se cierra al
     * soltarlo).
     */
    private java.io.FileInputStream fdStream;

    /** La pantalla dice que no puede con este video (ya se leyó su formato). */
    private boolean knownBad() {
        return info != null && info.ok != null && !info.ok;
    }

    /**
     * El formato y, si se sabe, por qué no se puede: «1080×1920 · H.264 High
     * 4.2\npide más de… (H.264 4.1)».
     */
    private String detail() {
        if (info == null)
            return "";
        String d = info.shortText();
        if (knownBad() && info.why.length() > 0)
            d += (d.length() > 0 ? "\n" : "") + info.why;
        return d;
    }

    private int position() {
        try {
            if (mp != null && prepared) {
                int p = mp.getCurrentPosition();
                return p >= 0 ? p : 0;
            }
            return Math.max(0, resumeMs);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Lee el formato del archivo en otro hilo (para los avisos, el diagnóstico y
     * los videos HDR).
     */
    private void probe(final File f) {
        if (android.os.Build.VERSION.SDK_INT >= 17)
            setHdr(false);
        new Thread(new Runnable() {
            public void run() {
                final VideoLog.Info in = VideoLog.probeCached(f);
                VideoLog.log(f.getName() + " · " + (in.video ? in.longText() : I18n.t("sin video"))
                        + (in.durMs > 0 ? " · dur " + VideoPicker.time(in.durMs) : " · dur 0")
                        + (in.ok == null ? "" : in.ok ? " · OK" : " · [!] " + in.why) + (in.hdr ? " · HDR" : ""));
                h.post(new Runnable() {
                    public void run() {
                        if (f != current)
                            return;
                        info = in;
                        if (android.os.Build.VERSION.SDK_INT >= 17)
                            setHdr(in.hdr);
                        int d = videoDuration(mp);
                        if (d > 0) {
                            line.set(position(), d);
                            updateTimelineLayout(bar.getVisibility() == VISIBLE);
                            line.setVisibility(VISIBLE);
                            h.removeCallbacks(timeTick);
                            if (visiblePage && !paused)
                                h.post(timeTick);
                        }
                    }
                });
            }
        }, "StradaVideoInfo").start();
    }

    /**
     * Tamaño del video sin deformarlo. En su tarjeta y en pantalla completa entra
     * completo y centrado; en «Solo video»
     * es panorámico: ocupa todo el ancho del área y, si no alcanza el alto, recorta
     * un poco arriba y abajo (el
     * TextureView se escala con una matriz para no estirar la imagen; el difuminado
     * disimula el recorte).
     */
    private void fit(int w, int hh) {
        if (w <= 0 || hh <= 0)
            return;
        vw = w;
        vh = hh;
        int cw = getWidth(), ch = getHeight();
        if (cw <= 0 || ch <= 0)
            return;
        int bw, bh;
        if (mode == 1) {
            bw = cw;
            bh = Math.min(ch, Math.round(cw * hh / (float) w));
        } else if (expansive && mode == 0) {
            bw = cw;
            bh = ch;
        } else {
            float k = Math.min(cw / (float) w, ch / (float) hh);
            bw = Math.round(w * k);
            bh = Math.round(hh * k);
        }
        // el TextureView estira el video a su tamaño: se corrige para que quede con su
        // proporción, recortado al centro
        float sx = 1, sy = 1, natH = bw * hh / (float) w, natW = bh * w / (float) hh;
        if (natH > bh + 1)
            sy = natH / bh;
        else if (natW > bw + 1)
            sx = natW / bw;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(sx, sy, bw / 2f, bh / 2f);
        texMatrix = m;
        tex.setTransform(m);
        LayoutParams l = (LayoutParams) videoBox.getLayoutParams();
        l.width = bw;
        l.height = bh;
        l.gravity = Gravity.CENTER;
        videoBox.setLayoutParams(l);
        LayoutParams el = (LayoutParams) edge.getLayoutParams();
        el.width = l.width;
        el.height = l.height;
        el.gravity = Gravity.CENTER;
        edge.setLayoutParams(el);
        // los controles nunca más angostos que sus 6 botones (con videos verticales se
        // cortaban)
        LayoutParams ul = (LayoutParams) ui.getLayoutParams();
        ul.width = Math.min(cw, Math.max(l.width, Math.round(6 * 54 * s + 16 * s)));
        ul.height = l.height;
        ul.gravity = Gravity.CENTER;
        ui.setLayoutParams(ul);
    }

    /**
     * Salta al milisegundo indicado (preciso en Android 8+); si done=true también
     * guarda la posición.
     */
    private void seekVideo(int ms, boolean done) {
        try {
            if (mp != null && prepared) {
                if (android.os.Build.VERSION.SDK_INT >= 26)
                    mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
                else
                    mp.seekTo(ms);
            } else {
                resumeMs = ms;
            }
            if (done && at >= 0)
                prefs.edit().putInt("video_pos", ms).apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Ajusta la barra de tiempo: completa sobre los botones cuando hay controles, o
     * delgada abajo durante la reproducción.
     */
    private void updateTimelineLayout(boolean fullControls) {
        boolean compact = !fullControls;
        line.setCompact(compact);
        LayoutParams ll = (LayoutParams) line.getLayoutParams();
        int hPx = Math.round((compact ? 36 : 56) * s);
        int bm = Math.round((compact ? 4 : 58) * s);
        int hm = Math.round((compact ? 12 : 14) * s);
        if (ll.height != hPx || ll.bottomMargin != bm || ll.leftMargin != hm) {
            ll.height = hPx;
            ll.setMargins(hm, 0, hm, bm);
            line.setLayoutParams(ll);
        }
    }

    private final Runnable hideControls = new Runnable() {
        public void run() {
            if (!paused && !line.isDragging())
                controls(false);
        }
    };

    /**
     * Muestra u oculta el título y los botones; a la vista se esconden solos a los
     * 5 s (salvo en pausa).
     */
    private void controls(boolean on) {
        bar.setVisibility(on ? VISIBLE : INVISIBLE);
        title.setVisibility(on ? VISIBLE : INVISIBLE);
        updateTimelineLayout(on);
        line.setVisibility(line.dur > 0 ? VISIBLE : INVISIBLE);
        h.removeCallbacks(hideControls);
        h.removeCallbacks(timeTick);
        if (on)
            h.postDelayed(hideControls, 5000);
        if (visiblePage && !paused && (on || line.dur > 0))
            timeTick.run();
    }

    /**
     * Mantiene al día la línea de tiempo solo cuando la página de video es visible
     * y está reproduciendo (cada 1 s en modo compacto, 500 ms con controles).
     */
    private final Runnable timeTick = new Runnable() {
        public void run() {
            if (!visiblePage || paused)
                return;
            try {
                if (mp != null && prepared) {
                    int d = videoDuration(mp);
                    int p = position();
                    if (d > 0) {
                        line.set(p, d);
                        if (line.getVisibility() != VISIBLE) {
                            updateTimelineLayout(bar.getVisibility() == VISIBLE);
                            line.setVisibility(VISIBLE);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            h.postDelayed(this, bar.getVisibility() == VISIBLE ? 500 : 1000);
        }
    };

    @Override
    protected void onSizeChanged(int w, int hh, int ow, int oh) {
        super.onSizeChanged(w, hh, ow, oh);
        if (vw > 0)
            post(new Runnable() {
                public void run() {
                    fit(vw, vh);
                }
            });
    }

    void setExpansive(boolean on) {
        if (expansive == on)
            return;
        expansive = on;
        if (vw > 0)
            post(new Runnable() {
                public void run() {
                    fit(vw, vh);
                }
            });
    }

    /**
     * Lo llama el host al cambiar de tamaño: el botón del modo activo pasa a ✕
     * (volver a la tarjeta).
     */
    void setMode(int m) {
        mode = m;
        bigIcon.inward = m == 1;
        bigIcon.invalidate();
        fullIco.set(m == 2 ? CtlIcon.CLOSE : CtlIcon.FULL);
        edge.setVisibility(m == 2 ? GONE : VISIBLE);
        videoBox.setCornerRadius(m == 2 ? 0f : 14f * s);
        if (vw > 0)
            post(new Runnable() {
                public void run() {
                    fit(vw, vh);
                }
            });
    }

    List<File> files() {
        return list;
    }

    /** Ruta del video de ahora (o el último que sonó). */
    String currentPath() {
        return at >= 0 && at < list.size() ? list.get(at).getAbsolutePath() : prefs.getString("video_last", "");
    }

    /**
     * 2.35: eligió un video en el selector: la lista pasa a ser su carpeta y
     * arranca en ese video.
     */
    void playList(List<File> l, int i) {
        if (l == null || l.isEmpty())
            return;
        list = new ArrayList<File>(l);
        loaded = true;
        empty.setVisibility(GONE);
        resumeMs = 0;
        paused = false;
        playIco.set(CtlIcon.PAUSE);
        failStreak = 0;
        held = false;
        i = Math.max(0, Math.min(i, list.size() - 1));
        if (active)
            play(i);
        else {
            at = i;
            current = list.get(i);
            prefs.edit().putString("video_last", current.getAbsolutePath()).putInt("video_pos", 0).apply();
        }
    }

    int index() {
        return at;
    }

    /** Reproduce el video i de la lista (elegido en la lista de Main). */
    void playAt(int i) {
        if (!list.isEmpty() && active) {
            resumeMs = 0;
            paused = false;
            failStreak = 0;
            playIco.set(CtlIcon.PAUSE);
            play(i);
        }
    }

    /**
     * Ganchos de prueba: controles a la vista y saltar a un momento (como soltar la
     * línea de tiempo ahí).
     */
    void showControls() {
        controls(true);
    }

    void seekTest(int ms) {
        try {
            if (mp != null && prepared)
                mp.seekTo(ms);
        } catch (Throwable ignored) {
        }
        line.set(ms, line.dur);
        controls(true);
    }

    void next() {
        if (!list.isEmpty() && active) {
            resumeMs = 0;
            play(step(at, 1));
        }
    }

    void prev() {
        if (!list.isEmpty() && active) {
            resumeMs = 0;
            play(step(at, -1));
        }
    }

    private int step(int from, int dir) {
        int n = list.size();
        for (int k = 1; k < n; k++) {
            int i = ((from + dir * k) % n + n) % n;
            if (!badMark(list.get(i)).exists())
                return i;
        }
        return from + dir;
    }

    private File badMark(File f) {
        return badMark(getContext(), f);
    }

    static File badMark(android.content.Context c, File f) {
        return new File(new File(c.getCacheDir(), "vthumbs"), VideoPicker.Thumbs.key(f) + ".x");
    }

    void toggle() {
        paused = !paused;
        pausedByTransientFocus = false;
        try {
            if (mp != null && prepared) {
                if (paused) {
                    mp.pause();
                    abandonAudioFocus();
                    h.removeCallbacks(timeTick);
                } else {
                    requestAudioFocus();
                    mp.start();
                    if (visiblePage && line.dur > 0) {
                        h.removeCallbacks(timeTick);
                        h.post(timeTick);
                    }
                }
            } else if (!paused && active && current != null && surface != null && !held) {
                open(current);
            }
        } catch (Throwable ignored) {
        }
        playIco.set(paused ? CtlIcon.PLAY : CtlIcon.PAUSE);
        notifyHostState();
    }

    /**
     * Abrir en VLC (o la app de video que elija el usuario), desde donde iba:
     * mantener presionado ⛶.
     */
    private void fullscreen() {
        if (at < 0 || at >= list.size())
            return;
        File f = list.get(at);
        int pos = position();
        try {
            if (mp != null && prepared && mp.isPlaying())
                mp.pause();
        } catch (Throwable ignored) {
        }
        paused = true;
        playIco.set(CtlIcon.PLAY);
        String ext = f.getName().substring(f.getName().lastIndexOf('.'));
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(ApkProvider.share(f, ext), "video/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra("position", (long) pos); // VLC: empieza desde aquí
        i.putExtra("title", f.getName());
        try {
            getContext().getPackageManager().getPackageInfo("org.videolan.vlc", 0);
            i.setPackage("org.videolan.vlc");
            getContext().startActivity(i);
        } catch (Throwable notVlc) {
            try {
                getContext().startActivity(Intent.createChooser(i, I18n.t("Ver en pantalla completa"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                title.setText(I18n.t("No hay una app de video para la pantalla completa"));
            }
        }
    }

    /** La pantalla de inicio se va al fondo: se guarda dónde iba. */
    void onPause() {
        onPauseForBackground(false);
    }

    void onPauseForBackground(boolean externalMedia) {
        if (externalMedia) {
            pauseForExternalMedia();
            return;
        }
        if (at >= 0 && active)
            prefs.edit().putInt("video_pos", position()).apply();
        try {
            if (mp != null && prepared && mp.isPlaying())
                mp.pause();
        } catch (Throwable ignored) {
        }
        h.removeCallbacks(timeTick);
        abandonAudioFocus();
    }

    void onResume() {
        try {
            if (active && !paused) {
                if (mp != null && prepared) {
                    requestAudioFocus();
                    mp.start();
                    if (visiblePage && line.dur > 0) {
                        h.removeCallbacks(timeTick);
                        h.post(timeTick);
                    }
                } else if (mp == null && current != null && surface != null && !held) {
                    open(current);
                }
            }
        } catch (Throwable ignored) {
        }
        notifyHostState();
    }

    /**
     * La tarjeta se reemplaza (cambio de tema o de ajustes): suelta el reproductor.
     */
    void release() {
        h.removeCallbacks(hideControls);
        h.removeCallbacks(timeTick);
        h.removeCallbacks(pendingOpen);
        h.removeCallbacks(pictureCheck);
        h.removeCallbacks(grabThumb);
        onPauseForBackground(false);
        closePlayer();
        active = false;
        visiblePage = false;
    }

    /**
     * Contenedor optimizado por hardware para el video: en Android 5+ recorta las
     * esquinas redondeadas con ViewOutlineProvider (cero saveLayer, cero FBO por cuadro).
     */
    static class Feather extends FrameLayout {
        private float radius;

        Feather(Context c, float cornerRadius) {
            super(c);
            this.radius = cornerRadius;
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        int w = view.getWidth(), hh = view.getHeight();
                        if (w <= 0 || hh <= 0)
                            return;
                        if (radius > 0.5f)
                            outline.setRoundRect(0, 0, w, hh, radius);
                        else
                            outline.setRect(0, 0, w, hh);
                    }
                });
                setClipToOutline(cornerRadius > 0.5f);
            }
        }

        void setCornerRadius(float r) {
            if (Math.abs(radius - r) < 0.5f)
                return;
            radius = r;
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                setClipToOutline(r > 0.5f);
                invalidateOutline();
            }
        }
    }

    /**
     * Borde iluminado como el de las tarjetas «Música» y «Mi vehículo» del tema
     * Cobalto ({@link Cobalto.SkewCard}): una
     * línea fina que se apaga hacia el medio de cada lado y, en las esquinas de
     * arriba a la izquierda y abajo a la
     * derecha, un brillo (núcleo casi blanco y halo azul). En el tema claro, solo
     * la línea blanca.
     */
    static class GlowEdge extends View {
        private final boolean light;
        private final float stroke, rad;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
                halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private Shader g1, g2, h1, h2;

        GlowEdge(Context c, boolean light, float s) {
            super(c);
            this.light = light;
            stroke = Math.max(1f, 1.3f * s);
            rad = 14 * s;
            for (Paint p : new Paint[] { line, glow, halo }) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            line.setStrokeWidth(stroke);
            glow.setStrokeWidth(stroke * 2f);
            halo.setStrokeWidth(stroke * 8f);
        }

        @Override
        protected void onSizeChanged(int w, int hh, int ow, int oh) {
            super.onSizeChanged(w, hh, ow, oh);
            float e = stroke * 4, l = e, t = e, r = w - e, b = hh - e;
            path.reset();
            path.addRoundRect(new android.graphics.RectF(l, t, r, b), rad, rad, android.graphics.Path.Direction.CW);
            // la línea: fuerte en las dos esquinas con brillo y apagada en las otras dos
            int ec = Cobalto.glassEdge(light), clear = ec & 0x00FFFFFF;
            line.setShader(new LinearGradient(l, t, r, b, new int[] { ec, clear, clear, ec },
                    new float[] { 0f, 0.38f, 0.62f, 1f }, Shader.TileMode.CLAMP));
            float gr = rad * 2.6f, x1 = l + rad * 0.3f, y1 = t + rad * 0.3f, x2 = r - rad * 0.3f, y2 = b - rad * 0.3f;
            int hot = light ? 0xCCFFFFFF : 0xF2D6ECFF, mid = light ? 0x40FFFFFF : 0x807FB6FF,
                    soft = light ? 0x30FFFFFF : 0x557FB6FF;
            g1 = new android.graphics.RadialGradient(x1, y1, gr, new int[] { hot, mid, 0 },
                    new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
            g2 = new android.graphics.RadialGradient(x2, y2, gr, new int[] { hot, mid, 0 },
                    new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
            h1 = new android.graphics.RadialGradient(x1, y1, gr * 0.8f, new int[] { soft, 0 }, null,
                    Shader.TileMode.CLAMP);
            h2 = new android.graphics.RadialGradient(x2, y2, gr * 0.8f, new int[] { soft, 0 }, null,
                    Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (g1 == null)
                return;
            c.drawPath(path, line);
            if (light)
                return; // en claro: solo la línea, como Cobalto
            halo.setShader(h1);
            c.drawPath(path, halo);
            halo.setShader(h2);
            c.drawPath(path, halo);
            glow.setShader(g1);
            c.drawPath(path, glow);
            glow.setShader(g2);
            c.drawPath(path, glow);
        }
    }

    /**
     * Barra de reproducción táctil del video:
     * - Con controles visibles: píldora oscura translúcida con tiempo actual,
     * duración total, pista gruesa y perilla
     * fácil de arrastrar con el dedo; al arrastrar aparece una burbuja con el
     * tiempo exacto encima del dedo y
     * actualiza el video en vivo.
     * - Con controles ocultos: barra delgada en el borde inferior que sigue
     * mostrando el progreso y responde al toque
     * o arrastre directo con el dedo sin que el carrusel del mapa robe el gesto.
     */
    static class Timeline extends View {
        interface L {
            void seek(int ms, boolean done);

            void touching();
        }

        int pos, dur;
        private int drag = -1, lastDrawnSec = -1, lastDrawnPx = -1;
        private boolean compact;
        private long seekAt, lastLiveSeek;
        private final float s;
        private final L l;
        private final RectF rect = new RectF();
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG), pillEdge = new Paint(Paint.ANTI_ALIAS_FLAG),
                track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                halo = new Paint(Paint.ANTI_ALIAS_FLAG), knobShadow = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG),
                tipBg = new Paint(Paint.ANTI_ALIAS_FLAG), tipTxt = new Paint(Paint.ANTI_ALIAS_FLAG);

        Timeline(Context c, float s, L l) {
            super(c);
            this.s = s;
            this.l = l;
            pill.setColor(0xB814171C);
            pillEdge.setColor(0x28FFFFFF);
            pillEdge.setStyle(Paint.Style.STROKE);
            pillEdge.setStrokeWidth(Math.max(1f, s));
            track.setColor(0x55FFFFFF);
            knobShadow.setColor(0x66000000);
            knob.setColor(Color.WHITE);
            txt.setColor(Color.WHITE);
            txt.setTextSize(12.5f * s);
            txt.setTypeface(Typeface.DEFAULT_BOLD);
            tipBg.setColor(0xE614171C);
            tipTxt.setColor(Color.WHITE);
            tipTxt.setTextSize(12f * s);
            tipTxt.setTypeface(Typeface.DEFAULT_BOLD);
            tipTxt.setTextAlign(Paint.Align.CENTER);
        }

        void setCompact(boolean on) {
            if (compact != on) {
                compact = on;
                lastDrawnSec = -1;
                lastDrawnPx = -1;
                invalidate();
            }
        }

        boolean isDragging() {
            return drag >= 0;
        }

        /**
         * Posición y duración del reproductor (omite invalidate si no cambió ni el segundo ni el píxel).
         */
        void set(int p, int d) {
            boolean durChanged = dur != d;
            dur = d;
            if (drag < 0 && android.os.SystemClock.uptimeMillis() - seekAt > 900)
                pos = p;
            int sec = pos / 1000;
            int px = (d > 0 && getWidth() > 0) ? Math.round((pos / (float) d) * getWidth()) : -1;
            if (durChanged || drag >= 0 || (!compact && sec != lastDrawnSec) || Math.abs(px - lastDrawnPx) >= 2) {
                lastDrawnSec = sec;
                lastDrawnPx = px;
                invalidate();
            }
        }

        private float labelW() {
            return txt.measureText(dur >= 3600000 ? "0:00:00" : "00:00") + 10 * s;
        }

        private void trackBounds(float[] out) {
            float w = getWidth();
            if (compact && drag < 0) {
                float pad = 8 * s;
                out[0] = pad;
                out[1] = Math.max(pad + 1, w - pad);
            } else {
                float pad = 12 * s + labelW();
                out[0] = pad;
                out[1] = Math.max(pad + 1, w - pad);
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            if (dur <= 0)
                return;
            float w = getWidth(), hh = getHeight();
            int p = drag >= 0 ? drag : Math.max(0, Math.min(pos, dur));
            float frac = Math.max(0f, Math.min(1f, p / (float) dur));
            fill.setColor(Main.RED);

            if (compact && drag < 0) {
                float pad = 8 * s, x0 = pad, x1 = Math.max(pad + 1, w - pad);
                float th = 4f * s, cy = hh - 7f * s;
                float x = x0 + (x1 - x0) * frac;
                rect.set(x0, cy - th / 2f, x1, cy + th / 2f);
                c.drawRoundRect(rect, th, th, track);
                rect.right = Math.max(x0, x);
                c.drawRoundRect(rect, th, th, fill);
                c.drawCircle(x, cy, 7f * s, knobShadow);
                c.drawCircle(x, cy, 5.5f * s, knob);
                return;
            }

            // Área inferior con píldora oscura (la franja superior queda libre para la
            // burbuja de tiempo al arrastrar)
            float pillH = 34 * s;
            float pillTop = Math.max(0, hh - pillH);
            float cy = pillTop + pillH / 2f;
            rect.set(0, pillTop, w, hh);
            c.drawRoundRect(rect, 17 * s, 17 * s, pill);
            c.drawRoundRect(rect, 17 * s, 17 * s, pillEdge);

            float[] tb = new float[2];
            trackBounds(tb);
            float x0 = tb[0], x1 = tb[1];
            float th = (drag >= 0 ? 7.5f : 5.5f) * s;
            float x = x0 + (x1 - x0) * frac;

            rect.set(x0, cy - th / 2f, x1, cy + th / 2f);
            c.drawRoundRect(rect, th, th, track);
            rect.right = Math.max(x0, x);
            c.drawRoundRect(rect, th, th, fill);

            if (drag >= 0) {
                halo.setColor((Main.RED & 0x00FFFFFF) | 0x55000000);
                c.drawCircle(x, cy, 15.5f * s, halo);
            }
            float kr = (drag >= 0 ? 11f : 8.5f) * s;
            c.drawCircle(x, cy, kr + 1.5f * s, knobShadow);
            c.drawCircle(x, cy, kr, knob);

            float ty = cy - (txt.descent() + txt.ascent()) / 2f;
            txt.setTextAlign(Paint.Align.LEFT);
            c.drawText(VideoPicker.time(p), 12 * s, ty, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            c.drawText(VideoPicker.time(dur), w - 12 * s, ty, txt);

            // Burbuja flotante con el tiempo exacto encima del dedo mientras se arrastra
            if (drag >= 0 && pillTop >= 18 * s) {
                String label = VideoPicker.time(p);
                float bw = tipTxt.measureText(label) + 16 * s;
                float bh = 20 * s;
                float bx = Math.max(bw / 2f + 4 * s, Math.min(w - bw / 2f - 4 * s, x));
                float by = pillTop - 3 * s;
                rect.set(bx - bw / 2f, by - bh, bx + bw / 2f, by);
                c.drawRoundRect(rect, 10 * s, 10 * s, tipBg);
                c.drawRoundRect(rect, 10 * s, 10 * s, pillEdge);
                float tty = (by - bh / 2f) - (tipTxt.descent() + tipTxt.ascent()) / 2f;
                c.drawText(label, bx, tty, tipTxt);
            }
        }

        private int at(float x) {
            float[] tb = new float[2];
            trackBounds(tb);
            float f = (x - tb[0]) / Math.max(1f, tb[1] - tb[0]);
            return Math.round(Math.max(0f, Math.min(1f, f)) * dur);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (dur <= 0)
                return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (getParent() != null)
                        getParent().requestDisallowInterceptTouchEvent(true);
                    drag = 0;
                    drag = at(e.getX());
                    lastLiveSeek = 0;
                    l.touching();
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (getParent() != null)
                        getParent().requestDisallowInterceptTouchEvent(true);
                    drag = at(e.getX());
                    l.touching();
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastLiveSeek >= 180) {
                        lastLiveSeek = now;
                        l.seek(drag, false);
                    }
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (getParent() != null)
                        getParent().requestDisallowInterceptTouchEvent(false);
                    int to = at(e.getX());
                    drag = -1;
                    pos = to;
                    seekAt = android.os.SystemClock.uptimeMillis();
                    invalidate();
                    l.seek(to, true);
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (getParent() != null)
                        getParent().requestDisallowInterceptTouchEvent(false);
                    drag = -1;
                    invalidate();
                    l.seek(pos, true);
                    return true;
            }
            return true;
        }
    }

    // ───────────────────────── videos HDR ─────────────────────────

    private Boolean hdrOn;

    private void setHdr(boolean on) {
        if (android.os.Build.VERSION.SDK_INT < 17 || (hdrOn != null && hdrOn == on))
            return;
        hdrOn = on;
        try {
            if (!on) {
                tex.setLayerPaint(null);
                return;
            }
            android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
            cm.setSaturation(1.35f);
            float k = 1.15f, t = (-0.5f * k + 0.5f) * 255f;
            cm.postConcat(new android.graphics.ColorMatrix(
                    new float[] { k, 0, 0, 0, t, 0, k, 0, 0, t, 0, 0, k, 0, t, 0, 0, 0, 1, 0 }));
            Paint p = new Paint();
            p.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            tex.setLayerPaint(p);
        } catch (Throwable ignored) {
        }
    }
}
