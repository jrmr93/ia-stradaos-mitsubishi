package com.stradaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/** Pista en reproducción en Android 5+: cualquier app de música, Android Auto/CarPlay nativos, Bluetooth del sistema. */
public class MediaWatcher {
    private static MediaWatcher instance;
    private final Context ctx;
    private final NowPlaying.Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController current;
    /** Todas las sesiones activas, cada una con su escucha: si otra app empieza a sonar (p. ej. un video que
     *  se puso en segundo plano), el reproductor pasa a ella aunque la lista de sesiones no haya cambiado. */
    private final List<MediaController> all = new ArrayList<MediaController>();
    private final List<MediaController.Callback> allCb = new ArrayList<MediaController.Callback>();
    private String lastSig = "";

    /** Comprobación rápida y ligera del estado/metadatos actuales sin re-registrar listeners (evita demoras en Android 8.x). */
    public void pollChanges() {
        try {
            if (current == null) {
                if (msm != null) {
                    List<MediaController> list = msm.getActiveSessions(new ComponentName(ctx, MediaListener.class));
                    if (list != null && !list.isEmpty()) pick(list);
                }
                return;
            }
            MediaMetadata m = current.getMetadata();
            PlaybackState st = current.getPlaybackState();
            String title = m != null ? m.getString(MediaMetadata.METADATA_KEY_TITLE) : null;
            if (title == null && m != null) title = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            String artist = m != null ? m.getString(MediaMetadata.METADATA_KEY_ARTIST) : null;
            int s = st != null ? st.getState() : -1;
            long pos = st != null ? st.getPosition() / 2000L : -1;
            Bitmap b = m != null ? m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) : null;
            if (b == null && m != null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            String sig = current.getPackageName() + "|" + title + "|" + artist + "|" + s + "|" + (b != null ? b.getWidth() + "x" + b.getHeight() : "0");
            if (!sig.equals(lastSig)) {
                lastSig = sig;
                emit();
            } else if (pos >= 0 && s == PlaybackState.STATE_PLAYING && st != null && st.getLastPositionUpdateTime() > 0) {
                // sin cambios de pista/estado, no reemitir innecesariamente
            }
        } catch (Throwable ignored) { }
    }

    public MediaWatcher(Context c, NowPlaying.Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
        instance = this;
    }

    static void kick(Context c) { if (instance != null) instance.start(); }

    public boolean start() {
        try {
            msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName cn = new ComponentName(ctx, MediaListener.class);
            msm.removeOnActiveSessionsChangedListener(sessions);
            msm.addOnActiveSessionsChangedListener(sessions, cn);
            pick(msm.getActiveSessions(cn));
            return true;
        } catch (Throwable e) {
            return false;   // sin "Acceso a notificaciones"
        }
    }

    /** Vuelve a leer las sesiones activas y reemite el estado actual (al volver desde Android Auto / CarPlay). */
    public void refresh() {
        try {
            if (msm == null) msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm != null) {
                ComponentName cn = new ComponentName(ctx, MediaListener.class);
                pick(msm.getActiveSessions(cn));
                return;
            }
        } catch (Throwable ignored) { }
        if (current != null) emit();
    }

    public void stop() {
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Throwable ignored) { }
        if (current != null) try { current.unregisterCallback(cb); } catch (Throwable ignored) { }
        current = null;
        watchAll(null);
    }

    private static boolean playing(MediaController m) {
        try {
            PlaybackState st = m.getPlaybackState();
            return st != null && (st.getState() == PlaybackState.STATE_PLAYING || st.getState() == PlaybackState.STATE_BUFFERING);
        } catch (Throwable e) { return false; }
    }

    /** Escucha el estado de todas las sesiones (no solo la que se muestra). */
    private void watchAll(List<MediaController> list) {
        for (int i = 0; i < all.size(); i++) try { all.get(i).unregisterCallback(allCb.get(i)); } catch (Throwable ignored) { }
        all.clear();
        allCb.clear();
        if (list == null) return;
        for (final MediaController m : list) {
            MediaController.Callback c = new MediaController.Callback() {
                public void onPlaybackStateChanged(PlaybackState st) {
                    // otra app empezó a sonar y la que se muestra no: pasar a la que suena
                    if (st != null && st.getState() == PlaybackState.STATE_PLAYING
                            && (current == null || (!current.getSessionToken().equals(m.getSessionToken()) && !playing(current)))) {
                        switchTo(m);
                    }
                }
            };
            try { m.registerCallback(c, ui); all.add(m); allCb.add(c); } catch (Throwable ignored) { }
        }
    }

    private void switchTo(MediaController best) {
        if (current != null && best != null && current.getSessionToken().equals(best.getSessionToken())) { emit(); return; }
        if (current != null) try { current.unregisterCallback(cb); } catch (Throwable ignored) { }
        current = best;
        if (current != null) current.registerCallback(cb, ui);
        emit();
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = new MediaSessionManager.OnActiveSessionsChangedListener() {
        public void onActiveSessionsChanged(List<MediaController> list) { pick(list); }
    };

    private void pick(List<MediaController> list) {
        watchAll(list);
        MediaController best = null;
        if (list != null) {
            for (MediaController m : list) if (playing(m) && Projection.isProjection(m.getPackageName())) { best = m; break; }
            if (best == null) for (MediaController m : list) if (playing(m)) { best = m; break; }
            // nada suena: se mantiene la que se mostraba si sigue activa; si no, proyección o la primera de la lista
            if (best == null && current != null)
                for (MediaController m : list) if (m.getSessionToken().equals(current.getSessionToken())) { best = m; break; }
            if (best == null)
                for (MediaController m : list) if (Projection.isProjection(m.getPackageName())) { best = m; break; }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        if (best == null) best = controllerFromProjectionToken();
        switchTo(best);
    }

    private MediaController controllerFromProjectionToken() {
        try {
            Object tok = Projection.mediaToken;
            if (tok instanceof android.media.session.MediaSession.Token) {
                return new MediaController(ctx, (android.media.session.MediaSession.Token) tok);
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** true si existe alguna sesión activa de una app de proyección (Android Auto / CarPlay / ZLink / HUR). */
    public boolean hasProjectionSession() {
        if (current != null && Projection.isProjection(current.getPackageName())) return true;
        for (MediaController m : all) {
            try { if (Projection.isProjection(m.getPackageName())) return true; } catch (Throwable ignored) { }
        }
        return Projection.mediaToken != null;
    }

    /** true si la sesión actual pertenece a una app de proyección (Android Auto / CarPlay). */
    public boolean isCurrentProjection() {
        return current != null && Projection.isProjection(current.getPackageName());
    }

    /** Para el diagnóstico: cada sesión multimedia activa (app, estado, canción). «*» = la que se muestra. */
    static String report() {
        MediaWatcher w = instance;
        if (w == null) return "el lector no arrancó";
        List<MediaController> list;
        try {
            list = w.msm.getActiveSessions(new ComponentName(w.ctx, MediaListener.class));
        } catch (Throwable e) {
            return "sin acceso (" + e.getClass().getSimpleName() + ")";
        }
        if (list == null || list.isEmpty()) return "ninguna (ninguna app publica lo que suena)";
        StringBuilder sb = new StringBuilder(list.size() + "");
        for (MediaController m : list) {
            boolean cur = w.current != null && w.current.getSessionToken().equals(m.getSessionToken());
            String st = "?";
            try {
                PlaybackState p = m.getPlaybackState();
                if (p != null) st = p.getState() == PlaybackState.STATE_PLAYING ? "sonando"
                    : p.getState() == PlaybackState.STATE_PAUSED ? "en pausa"
                    : p.getState() == PlaybackState.STATE_BUFFERING ? "cargando" : "estado " + p.getState();
            } catch (Throwable ignored) { }
            String song = "sin datos de la canción";
            try {
                MediaMetadata md = m.getMetadata();
                if (md != null) {
                    String t = md.getString(MediaMetadata.METADATA_KEY_TITLE), a = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                    if (t != null || a != null) song = "«" + t + "» — " + a;
                }
            } catch (Throwable ignored) { }
            sb.append("\n  ").append(cur ? "* " : "· ").append(m.getPackageName()).append(": ").append(st).append(", ").append(song);
        }
        return sb.toString();
    }

    /** true si hay una sesión activa de cualquier app (aunque esté en pausa). */
    public boolean hasSession() { return current != null; }

    private final MediaController.Callback cb = new MediaController.Callback() {
        public void onMetadataChanged(MediaMetadata m) { emit(); }
        public void onPlaybackStateChanged(PlaybackState s) { emit(); }
        public void onSessionDestroyed() { start(); }
    };

    private void emit() {
        final NowPlaying.Track t = new NowPlaying.Track();
        t.origin = "ms";
        if (current == null) {
            t.clear = true;
            t.artSet = true;
        } else {
            String pkg = current.getPackageName();
            boolean isProj = Projection.isProjection(pkg);
            if (isProj) {
                t.source = Projection.sourceLabel(pkg, NotifArt.lastSourceHint);
                Projection.activePkg = pkg;
            } else {
                try {
                    t.source = String.valueOf(ctx.getPackageManager().getApplicationLabel(
                            ctx.getPackageManager().getApplicationInfo(pkg, 0)));
                } catch (Throwable e) { t.source = pkg; }
            }
            MediaMetadata m = current.getMetadata();
            if (m != null) {
                t.title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (t.title == null) t.title = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                t.artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (t.artist == null) t.artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                if (t.artist == null) t.artist = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                t.album = m.getString(MediaMetadata.METADATA_KEY_ALBUM);
                long d = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (d > 0) t.durationMs = d;
                Bitmap art = pickLarger(null, m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART));
                art = pickLarger(art, m.getBitmap(MediaMetadata.METADATA_KEY_ART));
                art = pickLarger(art, m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON));
                if (art == null || (art.getWidth() < 240 && art.getHeight() < 240)) {
                    art = pickLarger(art, artFromUri(m));
                }
                if (isProj && NotifArt.lastArt != null && !NotifArt.lastArt.isRecycled()) {
                    art = pickLarger(art, NotifArt.lastArt);
                }
                t.art = art;
                t.artSet = art != null || !isProj;
            }
            // Algunas apps de Android Auto / CarPlay publican MediaSession vacía y ponen título/carátula solo en la notificación
            if (isProj) {
                if ((t.title == null || t.title.trim().length() == 0) && NotifArt.lastTitle != null) {
                    t.title = NotifArt.lastTitle;
                }
                if ((t.artist == null || t.artist.trim().length() == 0) && NotifArt.lastArtist != null) {
                    t.artist = NotifArt.lastArtist;
                }
                if (t.art == null && NotifArt.lastArt != null && !NotifArt.lastArt.isRecycled()) {
                    t.art = NotifArt.lastArt;
                    t.artSet = true;
                }
            }
            PlaybackState st = current.getPlaybackState();
            if (st != null) {
                int s = st.getState();
                boolean stubProj = isProj && s == PlaybackState.STATE_STOPPED
                        && (t.title == null || "Android Auto".equalsIgnoreCase(t.title.trim())
                            || "Open Headunit".equalsIgnoreCase(t.title.trim())
                            || "Conectado".equalsIgnoreCase(t.artist != null ? t.artist.trim() : "")
                            || "Connected".equalsIgnoreCase(t.artist != null ? t.artist.trim() : ""));
                if (stubProj) {
                    // Open Headunit sin «Pista actual de AA» siempre reporta STATE_STOPPED (1) aunque esté sonando:
                    // no forzar playing=false para no bloquear el botón Pausa ni el icono ▶/⏸.
                    t.playing = null;
                } else {
                    t.playing = s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING;
                }
                long pos = st.getPosition();
                if (pos >= 0 && !stubProj) {
                    if (Boolean.TRUE.equals(t.playing) && st.getLastPositionUpdateTime() > 0)
                        pos += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
                    t.positionMs = pos;
                }
            }
        }
        listener.onTrack(t);
    }

    private static Bitmap pickLarger(Bitmap cur, Bitmap cand) {
        if (cand == null || cand.isRecycled()) return cur;
        if (cur == null || cur.isRecycled()) return cand;
        return (long) cand.getWidth() * cand.getHeight() > (long) cur.getWidth() * cur.getHeight() ? cand : cur;
    }

    private Bitmap artFromUri(MediaMetadata m) {
        if (m == null) return null;
        for (String key : new String[]{
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        }) {
            String u = null;
            try { u = m.getString(key); } catch (Throwable ignored) { }
            if (u == null || u.trim().length() == 0) continue;
            if (!u.startsWith("content://") && !u.startsWith("file://")) continue;
            java.io.InputStream in = null;
            try {
                in = ctx.getContentResolver().openInputStream(android.net.Uri.parse(u));
                if (in != null) {
                    Bitmap b = android.graphics.BitmapFactory.decodeStream(in);
                    if (b != null && !b.isRecycled()) return b;
                }
            } catch (Throwable ignored) {
            } finally {
                try { if (in != null) in.close(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private boolean sendToController(MediaController c, int which, boolean requireExplicitAction, Boolean overridePlaying) {
        if (c == null) return false;
        PlaybackState st = null;
        long acts = 0L;
        try {
            st = c.getPlaybackState();
            if (st != null) acts = st.getActions();
        } catch (Throwable ignored) { }

        boolean explicitSupport;
        if (which == 1) explicitSupport = (acts & PlaybackState.ACTION_SKIP_TO_NEXT) != 0;
        else if (which == -1) explicitSupport = (acts & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0;
        else explicitSupport = (acts & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0;

        boolean wantPause = false;
        if (which == 0) {
            int s = st != null ? st.getState() : PlaybackState.STATE_NONE;
            if (s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING) {
                wantPause = true;
            } else if (s == PlaybackState.STATE_PAUSED) {
                wantPause = false;
            } else {
                // Sesión en STATE_STOPPED (1) o STATE_NONE (0), típico de Open Headunit sin «Pista actual de AA»:
                // usar el estado real de audio/toggle en lugar de enviar siempre play().
                wantPause = Boolean.TRUE.equals(overridePlaying);
            }
        }

        boolean sentTc = false;
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (tc != null) {
                if (which == 1) tc.skipToNext();
                else if (which == -1) tc.skipToPrevious();
                else {
                    if (wantPause) tc.pause();
                    else tc.play();
                }
                sentTc = true;
            }
        } catch (Throwable ignored) { }

        // Si la sesión de proyección declara explícitamente soportar la acción, evitamos disparar duplicados.
        if (sentTc && explicitSupport) return true;

        boolean sentKey = false;
        try {
            int code = which == 1 ? android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                    : which == -1 ? android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    : (wantPause ? android.view.KeyEvent.KEYCODE_MEDIA_PAUSE : android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
            long t = SystemClock.uptimeMillis();
            boolean ok1 = c.dispatchMediaButtonEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0));
            boolean ok2 = c.dispatchMediaButtonEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0));
            sentKey = ok1 || ok2;
        } catch (Throwable ignored) { }

        // Si requireExplicitAction=true y la sesión no declaró explícitamente soportar esta acción
        // (sesión vacía/stub de ZLink/TLink/CarPlay), devolvemos false para permitir que actúen
        // NotifArt, ReglinkMedia y los comandos del fabricante.
        if (requireExplicitAction && !explicitSupport) return false;
        return sentTc || sentKey;
    }

    /** Envía el control directamente a la sesión multimedia de Android Auto / CarPlay si existe. */
    public boolean commandProjection(int which) {
        return commandProjection(which, null);
    }

    /** Envía el control a la sesión de proyección usando overridePlaying cuando PlaybackState está en STATE_STOPPED. */
    public boolean commandProjection(int which, Boolean overridePlaying) {
        if (current != null && Projection.isProjection(current.getPackageName())) {
            if (sendToController(current, which, true, overridePlaying)) return true;
        }
        for (MediaController m : all) {
            try {
                if (Projection.isProjection(m.getPackageName()) && sendToController(m, which, true, overridePlaying)) return true;
            } catch (Throwable ignored) { }
        }
        MediaController fromTok = controllerFromProjectionToken();
        return fromTok != null && sendToController(fromTok, which, true, overridePlaying);
    }

    /** Controles: 1 siguiente, -1 anterior, 0 play/pausa. Devuelve false si no hay sesión. */
    public boolean command(int which) {
        return sendToController(current, which, false, null);
    }
}
