package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * Audio independiente (.mp3 / .wav) para las pantallas de bienvenida y de
 * encendido de pantalla.
 * Se guarda en el almacenamiento privado de la app y se reproduce mediante
 * MediaPlayer
 * (compatible desde Android 4.1 hasta Android 15).
 */
final class SplashAudio {

    static final String WELCOME = "welcome";
    static final String WAKE = "wake";

    private static final String PREFS = "strada_splash_audio";
    private static final long MAX_BYTES = 25L * 1024L * 1024L;

    private static final java.util.concurrent.ExecutorService EXEC = java.util.concurrent.Executors
            .newSingleThreadExecutor();
    private static final android.os.Handler UI = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static volatile long playGen;
    private static MediaPlayer activePlayer;
    private static String activeSlot;
    private static AudioManager activeAm;
    private static final AudioManager.OnAudioFocusChangeListener FOCUS_LS = new AudioManager.OnAudioFocusChangeListener() {
        public void onAudioFocusChange(int focusChange) { }
    };

    private SplashAudio() {
    }

    static File file(Context c, String slot) {
        if (c == null || slot == null)
            return null;
        File dir = c.getFilesDir();
        File mp3 = new File(dir, slot + "_audio.mp3");
        if (mp3.isFile() && mp3.length() > 0)
            return mp3;
        File wav = new File(dir, slot + "_audio.wav");
        if (wav.isFile() && wav.length() > 0)
            return wav;
        return null;
    }

    static boolean exists(Context c, String slot) {
        return file(c, slot) != null;
    }

    static String label(Context c, String slot) {
        File f = file(c, slot);
        if (f == null)
            return "Sin audio";
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String name = sp.getString(slot + "_name", "");
            if (name != null && name.trim().length() > 0)
                return name.trim();
        } catch (Throwable ignored) {
        }
        return f.getName();
    }

    static boolean isSupportedName(String name) {
        if (name == null)
            return false;
        String n = name.toLowerCase(Locale.US).trim();
        return n.endsWith(".mp3") || n.endsWith(".wav");
    }

    private static String extFromMeta(String displayName, String mime) {
        if (displayName != null) {
            String n = displayName.toLowerCase(Locale.US).trim();
            if (n.endsWith(".wav"))
                return ".wav";
            if (n.endsWith(".mp3"))
                return ".mp3";
        }
        if (mime != null) {
            String m = mime.toLowerCase(Locale.US).trim();
            if (m.contains("wav") || m.contains("wave"))
                return ".wav";
            if (m.contains("mpeg") || m.contains("mp3"))
                return ".mp3";
        }
        return null;
    }

    private static String extFromHeader(byte[] buf, int len) {
        if (len >= 12
                && buf[0] == 'R' && buf[1] == 'I' && buf[2] == 'F' && buf[3] == 'F'
                && buf[8] == 'W' && buf[9] == 'A' && buf[10] == 'V' && buf[11] == 'E') {
            return ".wav";
        }
        if (len >= 3 && buf[0] == 'I' && buf[1] == 'D' && buf[2] == '3') {
            return ".mp3";
        }
        if (len >= 2 && (buf[0] & 0xFF) == 0xFF && (buf[1] & 0xE0) == 0xE0) {
            return ".mp3";
        }
        return null;
    }

    /**
     * Copia y valida un archivo MP3 o WAV para el slot indicado.
     * 
     * @return null si se guardó correctamente, o un mensaje de error legible para
     *         el usuario.
     */
    static String save(Context c, String slot, InputStream in, String displayName, String mime) {
        if (c == null || slot == null || in == null)
            return "No se pudo abrir el audio";
        File dir = c.getFilesDir();
        File tmp = new File(dir, slot + "_audio.tmp");
        FileOutputStream out = null;
        try {
            byte[] buf = new byte[16384];
            int firstRead = in.read(buf);
            if (firstRead <= 0)
                return "El archivo de audio está vacío";

            String ext = extFromHeader(buf, firstRead);
            if (ext == null)
                ext = extFromMeta(displayName, mime);
            if (ext == null)
                return "Solo se permiten archivos MP3 o WAV";

            out = new FileOutputStream(tmp);
            long total = 0;
            int n = firstRead;
            while (n > 0) {
                total += n;
                if (total > MAX_BYTES) {
                    return "El archivo supera el límite de 25 MB";
                }
                out.write(buf, 0, n);
                n = in.read(buf);
            }
            out.flush();
            out.close();
            out = null;

            // Validar que MediaPlayer pueda decodificar el archivo antes de guardarlo
            if (!canDecode(tmp)) {
                return "El archivo MP3 o WAV no es válido o no es compatible";
            }

            stopIfSlot(slot);
            File oldMp3 = new File(dir, slot + "_audio.mp3");
            File oldWav = new File(dir, slot + "_audio.wav");
            if (oldMp3.exists())
                oldMp3.delete();
            if (oldWav.exists())
                oldWav.delete();

            File target = new File(dir, slot + "_audio" + ext);
            if (!tmp.renameTo(target)) {
                return "No se pudo guardar el audio";
            }

            String cleanName = displayName != null ? displayName.trim() : "";
            if (cleanName.length() == 0)
                cleanName = "Audio" + ext;
            try {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putString(slot + "_name", cleanName)
                        .apply();
            } catch (Throwable ignored) {
            }
            return null;
        } catch (Throwable e) {
            return e.getMessage() != null ? e.getMessage() : "No se pudo guardar el audio";
        } finally {
            try {
                if (out != null)
                    out.close();
            } catch (Throwable ignored) {
            }
            try {
                in.close();
            } catch (Throwable ignored) {
            }
            if (tmp.exists()) {
                try {
                    tmp.delete();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean canDecode(File f) {
        MediaPlayer mp = null;
        FileInputStream fis = null;
        try {
            mp = new MediaPlayer();
            fis = new FileInputStream(f);
            mp.setDataSource(fis.getFD());
            mp.prepare();
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            try {
                if (fis != null)
                    fis.close();
            } catch (Throwable ignored) {
            }
            try {
                if (mp != null)
                    mp.release();
            } catch (Throwable ignored) {
            }
        }
    }

    static void delete(Context c, String slot) {
        if (c == null || slot == null)
            return;
        stopIfSlot(slot);
        try {
            File dir = c.getFilesDir();
            File mp3 = new File(dir, slot + "_audio.mp3");
            File wav = new File(dir, slot + "_audio.wav");
            if (mp3.exists())
                mp3.delete();
            if (wav.exists())
                wav.delete();
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .remove(slot + "_name")
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    static boolean play(Context c, final String slot) {
        return playSynced(c, slot, null);
    }

    /**
     * Prepara y arranca el audio con AudioFocus transitorio y hasta 5 reintentos si el HAL de audio
     * de Android Oreo aún está despertando de reposo ACC. Invoca {@code onReadyUi} en el hilo UI en
     * el instante exacto en que {@code MediaPlayer.start()} comienza a sonar (o si falla/no hay archivo),
     * garantizando sincronización 1:1 con la animación de bienvenida.
     */
    @SuppressWarnings("deprecation")
    static boolean playSynced(Context c, final String slot, final Runnable onReadyUi) {
        final File f = file(c, slot);
        if (f == null) {
            if (onReadyUi != null) UI.post(onReadyUi);
            return false;
        }
        final Context app = c.getApplicationContext();
        final long gen;
        synchronized (LOCK) {
            gen = ++playGen;
            activeSlot = slot;
        }
        EXEC.execute(new Runnable() {
            public void run() {
                stopNow(gen);
                if (gen != playGen) return;
                requestFocus(app);
                // Reintentos escalonados (~1.6 s máx) para radios Oreo recién salidas de reposo ACC
                final long[] delays = {0L, 220L, 340L, 450L, 550L};
                boolean started = false;
                for (int attempt = 0; attempt < delays.length && gen == playGen; attempt++) {
                    if (delays[attempt] > 0L) {
                        try { Thread.sleep(delays[attempt]); } catch (InterruptedException ignored) { break; }
                    }
                    if (gen != playGen) return;
                    if (startNow(app, f, slot, gen, attempt == 0)) {
                        started = true;
                        break;
                    }
                }
                if (!started && gen == playGen) {
                    abandonFocus();
                }
                if (gen == playGen && onReadyUi != null) {
                    UI.post(onReadyUi);
                }
            }
        });
        return true;
    }

    @SuppressWarnings("deprecation")
    private static void requestFocus(Context app) {
        if (app == null) return;
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            synchronized (LOCK) { activeAm = am; }
            am.requestAudioFocus(FOCUS_LS, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        } catch (Throwable ignored) { }
    }

    @SuppressWarnings("deprecation")
    private static void abandonFocus() {
        AudioManager am;
        synchronized (LOCK) {
            am = activeAm;
            activeAm = null;
        }
        if (am == null) return;
        try { am.abandonAudioFocus(FOCUS_LS); } catch (Throwable ignored) { }
    }

    @SuppressWarnings("deprecation")
    private static boolean startNow(final Context app, final File f, final String slot, final long gen, final boolean allowErrorRetry) {
        MediaPlayer mp = null;
        FileInputStream fis = null;
        try {
            mp = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= 21) {
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
            } else {
                mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            fis = new FileInputStream(f);
            mp.setDataSource(fis.getFD());
            fis.close();
            fis = null;

            final MediaPlayer ref = mp;
            final long startedAt = android.os.SystemClock.elapsedRealtime();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer p) {
                    EXEC.execute(new Runnable() {
                        public void run() {
                            releaseIfCurrent(ref);
                        }
                    });
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer p, int what, int extra) {
                    EXEC.execute(new Runnable() {
                        public void run() {
                            boolean wasCurrent;
                            synchronized (LOCK) { wasCurrent = (activePlayer == ref && gen == playGen); }
                            releaseIfCurrent(ref);
                            // Si el HAL de audio murió justo al iniciar tras despertar de ACC, reintentar 1 vez
                            if (wasCurrent && allowErrorRetry && (android.os.SystemClock.elapsedRealtime() - startedAt) < 1200L) {
                                try { Thread.sleep(280L); } catch (Throwable ignored) { }
                                if (gen == playGen) {
                                    requestFocus(app);
                                    startNow(app, f, slot, gen, false);
                                }
                            }
                        }
                    });
                    return true;
                }
            });
            mp.prepare();
            mp.setVolume(1f, 1f);
            synchronized (LOCK) {
                if (gen != playGen) {
                    try { mp.release(); } catch (Throwable ignored) { }
                    return true;
                }
                activePlayer = mp;
                activeSlot = slot;
            }
            mp.start();
            return true;
        } catch (Throwable ignored) {
            try { if (fis != null) fis.close(); } catch (Throwable ignored2) { }
            try { if (mp != null) mp.release(); } catch (Throwable ignored2) { }
            synchronized (LOCK) {
                if (gen == playGen && activePlayer == null) activeSlot = null;
            }
            return false;
        }
    }


    private static void releaseIfCurrent(MediaPlayer mp) {
        boolean releasedCurrent = false;
        synchronized (LOCK) {
            if (activePlayer == mp) {
                activePlayer = null;
                activeSlot = null;
                releasedCurrent = true;
            }
        }
        try {
            mp.release();
        } catch (Throwable ignored) {
        }
        if (releasedCurrent) abandonFocus();
    }


    private static void stopNow(long keepGen) {
        MediaPlayer mp;
        synchronized (LOCK) {
            mp = activePlayer;
            activePlayer = null;
            if (keepGen < 0)
                activeSlot = null;
        }
        if (mp != null) {
            try {
                if (mp.isPlaying())
                    mp.stop();
            } catch (Throwable ignored) {
            }
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
        }
        if (keepGen < 0) abandonFocus();
    }


    static void stop() {
        synchronized (LOCK) {
            playGen++;
            activeSlot = null;
        }
        EXEC.execute(new Runnable() {
            public void run() {
                stopNow(-1L);
            }
        });
    }


    static void stopIfSlot(String slot) {
        synchronized (LOCK) {
            if (slot == null || !slot.equals(activeSlot))
                return;
            playGen++;
            activeSlot = null;
        }
        EXEC.execute(new Runnable() {
            public void run() {
                stopNow(-1L);
            }
        });
    }

    static boolean isPlaying(String slot) {
        MediaPlayer mp;
        synchronized (LOCK) {
            if (slot == null || !slot.equals(activeSlot))
                return false;
            mp = activePlayer;
        }
        if (mp == null)
            return false;
        try {
            return mp.isPlaying();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
