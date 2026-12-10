package com.stradaos.launcher;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Pista en reproducción.
 * 1) Pantalla de control remoto del sistema (API oculta de Android 4.0–4.3): Open Headunit, PlayerPro, etc.
 * 2) Avisos (broadcasts) de reproductores comunes y de apps Bluetooth de radios Android.
 */
public class NowPlaying {

    public static class Track {
        public String title, artist, album, source;
        public Boolean playing;          // null = desconocido
        public long durationMs = -1;     // -1 = desconocido
        public long positionMs = -1;     // -1 = desconocido
        public Bitmap art;
        public boolean artSet;           // true si este aviso trae carátula (o la borra)
        public boolean clear;            // no hay nada sonando
        public String origin = "bc";     // rcc = control remoto del sistema, bt = Bluetooth, unit = apps del equipo, bc = reproductores
        public boolean polled;           // leído al servicio Bluetooth (no aviso del celular): su play/pausa es local, no del A2DP real
    }

    public interface Listener { void onTrack(Track t); }

    static final String[] ACTIONS = {
        // reproductores
        "com.android.music.metachanged", "com.android.music.playstatechanged",
        "com.android.music.playbackcomplete", "com.android.music.queuechanged",
        "com.spotify.music.metadatachanged", "com.spotify.music.playbackstatechanged",
        "com.tbig.playerpro.metachanged", "com.tbig.playerpro.playstatechanged",
        "com.maxmpz.audioplayer.TRACK_CHANGED", "com.maxmpz.audioplayer.STATUS_CHANGED",
        "com.htc.music.metachanged", "com.htc.music.playstatechanged",
        "com.sec.android.app.music.metachanged", "com.miui.player.metachanged",
        "com.andrew.apollo.metachanged", "com.andrew.apollo.playstatechanged",
        "com.jrtstudio.AnotherMusicPlayer.metachanged", "com.jrtstudio.music.metachanged",
        "com.doubleTwist.androidPlayer.metachanged", "com.real.IMP.metachanged",
        "com.amazon.mp3.metachanged", "fm.last.android.metachanged",
        "deezer.android.app.metachanged", "com.lge.music.metachanged",
        "com.sonyericsson.music.metachanged", "com.rdio.android.metachanged",
        "com.samsung.sec.android.MusicPlayer.metachanged", "com.nullsoft.winamp.metachanged",
        "org.videolan.vlc.metachanged",
        // Bluetooth (AVRCP) de Android y de radios chinas conocidas
        "android.bluetooth.avrcp-controller.profile.action.TRACK_EVENT",
        "com.android.bluetooth.a2dpsink.action.METADATA_CHANGED",
        "com.android.music.bluetooth.metachanged",
        "com.microntek.music.report", "com.microntek.bt.report",
        "com.syu.bt.music.id3", "com.syu.ms.bt.id3",
        "com.goodocom.gocsdk.music.info", "com.goodocom.gocsdk.action.MUSIC_INFO",
        "com.ts.bt.music.info", "com.fyt.bt.music.id3",
        "com.autochips.bluetooth.MUSIC_INFO", "com.autochips.bt.music.id3",
        "com.nwd.action.ACTION_BT_MUSIC_ID3",
        // Android Auto / CarPlay en radios chinas (ZLink, TLink, CarLink, Reglink, SpeedPlay, AutoKit, CarLetter)
        "com.zjinnova.zlink", "com.zjinnova.zlink.action.OUT_MEDIA_INFO",
        "com.zjinnova.zlink.action.MEDIA_INFO", "com.zjinnova.zlink.action.PLAY_STATUS",
        "com.zjinnova.zlink.action.MUSIC_INFO", "com.zjinnova.zlink.action.CARPLAY_MEDIA",
        "com.zjinnova.zlink5", "com.zjinnova.zlink5.action.OUT_MEDIA_INFO",
        "com.tlink.action.MEDIA_INFO", "com.tlink.carplay.MEDIA_INFO",
        "com.carlink.media.info", "com.carlink.action.MEDIA_INFO", "com.syu.carlink.MEDIA_INFO",
        "com.carletter.action.MEDIA_INFO",
        "com.suding.speedplay.media", "com.suding.speedplay.MEDIA_INFO",
        "cn.manstep.phonemirrorBox.MEDIA_INFO", "cn.manstep.phonemirrorBox.AUTO_BOX_MODE_CHANGE_EVT",
        "cn.manstep.phonemirrorBox.CMD_EVT", "com.carlinkit.autokit.MEDIA_INFO",
        "com.reglink.action.media_info", "com.reglink.action.bt_music_info",
        "com.reglink.action.music_info", "com.reglink.action.carplay_media",
        "com.reglink.action.aa_media", "com.reglink.action.MEDIA_INFO",
        "com.reglink.action.PLAY_STATE", "com.reglink.action.ARTWORK",
        "com.xyauto.broadcast.MEDIA_INFO", "com.ts.MainUI.MEDIA_INFO", "com.syu.ms.media",
    };

    // ── Bluetooth de esta pantalla (Autochips AC8227 / apps Clinkway "com.clw") ──
    static final String AVRCP = "com.autochips.bluetooth.avrcpct.AvrcpCtPlayerUtility.";
    static final String AVRCP_MEDIA = AVRCP + "action.ACTION_MEDIA_DATA_UPDATE";
    static final String AVRCP_PLAYBACK = AVRCP + "action.ACTION_PLAYBACK_DATA_UPDATE";
    static final String CLW_INFO = "com.clw.intent.MEDIA_INFO";
    static final String CLW_STATE = "com.clw.intent.MEDIA_PLAY_STATE";
    static final String CLW_TIME = "com.clw.intent.MEDIA_PLAY_TIME_INFO";
    static final String CLW_IMAGE = "com.clw.intent.MEDIA_PLAY_IMAGE_INFO";

    private final Context ctx;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Object display;
    private boolean registered, dynRegistered;
    private String lastSource;
    private Bundle lastMeta;
    private String btTitle, btArtist;
    static String lastVendorMedia = "ninguno";
    static String lastAnyBroadcast = "ninguno";
    static long lastVendorMediaAt;
    static int discoveredMediaActions;

    public NowPlaying(Context c, Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
    }

    public void start() {
        IntentFilter f = new IntentFilter();
        for (String a : ACTIONS) f.addAction(a);
        for (String a : new String[]{AVRCP_MEDIA, AVRCP_PLAYBACK, CLW_INFO, CLW_STATE, CLW_TIME, CLW_IMAGE}) f.addAction(a);
        String[] extra = ctx.getSharedPreferences("launcher", 0).getString("extra_actions", "").split("[,\\s]+");
        for (String a : extra) if (a.trim().length() > 3) f.addAction(a.trim());
        try { ctx.registerReceiver(receiver, f); registered = true; } catch (Throwable ignored) { }
        registerDisplay();
        discoverProjectionMediaActionsAsync();
    }

    public void stop() {
        if (registered) { try { ctx.unregisterReceiver(receiver); } catch (Throwable ignored) { } registered = false; }
        if (dynRegistered) { try { ctx.unregisterReceiver(dynReceiver); } catch (Throwable ignored) { } dynRegistered = false; }
        unregisterDisplay();
    }

    private final BroadcastReceiver dynReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { receiver.onReceive(c, i); }
    };

    /** Solicita a ZLink/TLink/CarLink/AutoKit que reenvíen la pista y carátula actual al volver al launcher. */
    static void requestProjectionMediaInfo(Context ctx) {
        if (ctx == null) return;
        try {
            Intent zl = new Intent("com.zjinnova.zlink");
            zl.putExtra("command", "REQ_MEDIA_INFO");
            ctx.sendBroadcast(zl);
        } catch (Throwable ignored) { }
        try {
            Intent zl2 = new Intent("com.zjinnova.zlink");
            zl2.putExtra("command", "ACTION_GET_MEDIA_INFO");
            ctx.sendBroadcast(zl2);
        } catch (Throwable ignored) { }
    }

    /** Descubre en segundo plano los broadcasts de música/carátula dentro de las apps de Android Auto / CarPlay instaladas. */
    private void discoverProjectionMediaActionsAsync() {
        new Thread(new Runnable() {
            public void run() {
                final java.util.LinkedHashSet<String> found = new java.util.LinkedHashSet<String>();
                try {
                    android.content.pm.PackageManager pm = ctx.getPackageManager();
                    java.util.List<android.content.pm.ApplicationInfo> all = pm.getInstalledApplications(0);
                    java.util.HashSet<String> existing = new java.util.HashSet<String>(java.util.Arrays.asList(ACTIONS));
                    for (android.content.pm.ApplicationInfo ai : all) {
                        String pn = ai.packageName;
                        if (pn == null) continue;
                        if (!Projection.isProjection(pn) && !pn.startsWith("com.reglink")) continue;
                        if (ai.sourceDir == null) continue;
                        scanMediaActions(new java.io.File(ai.sourceDir), existing, found);
                        if (found.size() >= 80) break;
                    }
                } catch (Throwable ignored) { }
                if (found.isEmpty()) return;
                discoveredMediaActions = found.size();
                ui.post(new Runnable() {
                    public void run() {
                        if (!registered) return;
                        if (dynRegistered) {
                            try { ctx.unregisterReceiver(dynReceiver); } catch (Throwable ignored) { }
                            dynRegistered = false;
                        }
                        IntentFilter df = new IntentFilter();
                        for (String a : found) df.addAction(a);
                        try {
                            ctx.registerReceiver(dynReceiver, df);
                            dynRegistered = true;
                        } catch (Throwable ignored) { }
                    }
                });
            }
        }, "StradaProjMediaScan").start();
    }

    private static void scanMediaActions(java.io.File apk, java.util.Set<String> existing, java.util.Set<String> out) {
        if (!apk.isFile() || !apk.canRead()) return;
        java.util.zip.ZipFile zf = null;
        try {
            zf = new java.util.zip.ZipFile(apk);
            for (String entry : new String[]{"AndroidManifest.xml", "classes.dex"}) {
                java.util.zip.ZipEntry ze = zf.getEntry(entry);
                if (ze == null || ze.getSize() <= 0 || ze.getSize() > 5 * 1024 * 1024) continue;
                java.io.InputStream in = null;
                try {
                    in = zf.getInputStream(ze);
                    byte[] data = new byte[(int) ze.getSize()];
                    int off = 0, r;
                    while (off < data.length && (r = in.read(data, off, data.length - off)) > 0) off += r;
                    int start = -1;
                    for (int i = 0; i <= off; i++) {
                        int b = i < off ? (data[i] & 0xFF) : 0;
                        boolean ok = (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
                                || (b >= '0' && b <= '9') || b == '.' || b == '_' || b == '-';
                        if (ok) {
                            if (start < 0) start = i;
                        } else if (start >= 0) {
                            int len = i - start;
                            if (len >= 12 && len <= 96) {
                                String s = new String(data, start, len);
                                if (s.indexOf('.') > 0 && !s.startsWith(".") && !s.endsWith(".")
                                        && !existing.contains(s) && looksLikeMediaAction(s)) {
                                    out.add(s);
                                    if (out.size() >= 80) return;
                                }
                            }
                            start = -1;
                        }
                    }
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (zf != null) zf.close(); } catch (Throwable ignored) { }
        }
    }

    private static boolean looksLikeMediaAction(String s) {
        String l = s.toLowerCase(java.util.Locale.US);
        if (l.contains(".permission.") || l.endsWith(".java") || l.endsWith(".class") || l.endsWith(".png")
                || l.endsWith(".xml") || l.endsWith(".so") || l.startsWith("java.") || l.startsWith("android.view.")) return false;
        boolean hasPrefix = l.contains(".action.") || l.contains(".intent.") || l.contains("broadcast")
                || l.contains("zlink") || l.contains("tlink") || l.contains("carlink") || l.contains("carplay")
                || l.contains("phonemirror") || l.contains("speedplay") || l.contains("reglink");
        if (!hasPrefix) return false;
        return l.contains("media") || l.contains("music") || l.contains("song") || l.contains("track")
                || l.contains("id3") || l.contains("album") || l.contains("cover") || l.contains("artwork")
                || l.contains("play_state") || l.contains("playstate") || l.contains("play_status") || l.contains("carplay");
    }

    // ── avisos de reproductores ──
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            try {
                Bundle x = i.getExtras();
                if (x == null) return;
                String a = i.getAction();
                if (a == null) return;
                if (handleVendor(a, x)) return;
                if (AvrcpMeta.ACTION.equals(a) && android.os.Build.VERSION.SDK_INT >= 21 && handleAvrcp(x)) return;

                // Desenvolver Bundle anidado o JSON si el fabricante empaquetó los datos (ZLink / TLink / CarLink / AutoKit)
                Bundle use = unwrapBundle(x);
                Track t = new Track();
                parseFromJsonIfPresent(use, t);
                if (t.title == null) t.title = str(use, "track", "title", "song", "songTitle", "songName", "song_name",
                        "name", "com.maxmpz.audioplayer.TRACK", "id3_title", "music_title", "TITLE", "SONG_NAME",
                        "mediaTitle", "media_title", "Media_Title");
                if (t.artist == null) t.artist = str(use, "artist", "artistName", "artist_name", "singer", "SINGER",
                        "id3_artist", "music_artist", "ARTIST", "ARTIST_NAME", "mediaArtist", "media_artist", "Media_Artist");
                if (t.album == null) t.album = str(use, "album", "albumName", "album_name", "id3_album", "music_album",
                        "ALBUM", "ALBUM_NAME", "mediaAlbum", "media_album", "Media_Album");

                if (t.playing == null) {
                    for (String pk : new String[]{"playing", "isPlaying", "is_playing", "playstate", "play_state",
                            "playStatus", "play_status", "playState", "PLAY_STATE", "status", "state"}) {
                        if (use.containsKey(pk)) { t.playing = bool(use.get(pk)); if (t.playing != null) break; }
                    }
                }
                if (t.durationMs <= 0) t.durationMs = num(use, "duration", "length", "total_time", "DURATION", "totalTime", "total_duration", "mediaDuration");
                if (t.positionMs < 0) t.positionMs = num(use, "position", "playbackPosition", "current_time", "POSITION", "curTime", "curPos", "currentTime", "progress");
                if (t.durationMs > 0 && t.durationMs < 36000) t.durationMs *= 1000; // venía en segundos
                if (t.positionMs > 0 && t.durationMs > 0 && t.positionMs < 36000 && t.durationMs >= 36000 && t.positionMs * 1000 <= t.durationMs) t.positionMs *= 1000;
                if (!t.artSet) extractArtFromBundle(use, t);

                String modeHint = str(use, "phoneMode", "phone_mode", "connectMode", "connect_mode", "mode", "source", "type", "command");
                t.source = sourceFromAction(a, modeHint);
                if (Projection.isProjectionSource(t.source)) {
                    t.origin = "aa";
                    Projection.sourceLabel(a, modeHint != null ? modeHint : a);
                    lastVendorMedia = a + ": «" + t.title + "» — " + t.artist + (t.artSet ? " [art]" : "");
                    lastVendorMediaAt = android.os.SystemClock.elapsedRealtime();
                }
                if (t.title == null && t.artist == null && t.playing == null && !t.artSet) return;
                lastAnyBroadcast = a + " [keys=" + use.keySet() + "] -> «" + t.title + "» — " + t.artist
                        + " play=" + t.playing + (t.artSet ? " [art]" : "");
                emit(t);
            } catch (Throwable ignored) { }
        }
    };

    private static Bundle unwrapBundle(Bundle x) {
        for (String k : new String[]{"mediaInfo", "media_info", "music_info", "data", "bundle", "info"}) {
            Object o = x.get(k);
            if (o instanceof Bundle) {
                Bundle merged = new Bundle(x);
                merged.putAll((Bundle) o);
                return merged;
            }
        }
        return x;
    }

    private void parseFromJsonIfPresent(Bundle x, Track t) {
        for (String k : new String[]{"mediaInfo", "media_info", "music_info", "data", "json", "info"}) {
            Object o = x.get(k);
            if (!(o instanceof String)) continue;
            String s = ((String) o).trim();
            if (!s.startsWith("{") || !s.endsWith("}")) continue;
            try {
                org.json.JSONObject j = new org.json.JSONObject(s);
                t.title = jStr(j, "title", "song", "songTitle", "songName", "track", "name", "mediaTitle");
                t.artist = jStr(j, "artist", "artistName", "singer", "mediaArtist");
                t.album = jStr(j, "album", "albumName", "mediaAlbum");
                for (String pk : new String[]{"playing", "isPlaying", "playStatus", "playState", "state", "status"}) {
                    if (j.has(pk) && !j.isNull(pk)) { t.playing = bool(j.opt(pk)); if (t.playing != null) break; }
                }
                long dur = jNum(j, "duration", "totalTime", "length");
                long pos = jNum(j, "position", "curTime", "currentTime", "curPos", "progress");
                if (dur > 0) t.durationMs = dur;
                if (pos >= 0) t.positionMs = pos;
                String artVal = jStr(j, "albumCover", "albumCoverPath", "coverPath", "cover", "artwork", "albumArt", "picPath", "image", "coverData");
                if (artVal != null) decodeArtString(artVal, t);
                return;
            } catch (Throwable ignored) { }
        }
    }

    private static String jStr(org.json.JSONObject j, String... keys) {
        for (String k : keys) {
            if (!j.has(k) || j.isNull(k)) continue;
            String v = j.optString(k, "").trim();
            if (v.length() > 0 && !"null".equalsIgnoreCase(v) && !"Not Provided".equalsIgnoreCase(v) && !"unknown".equalsIgnoreCase(v)) return v;
        }
        return null;
    }

    private static long jNum(org.json.JSONObject j, String... keys) {
        for (String k : keys) {
            if (!j.has(k) || j.isNull(k)) continue;
            try { return j.getLong(k); } catch (Throwable ignored) { }
        }
        return -1;
    }

    private void extractArtFromBundle(Bundle x, Track t) {
        String[] keys = {
            "cover", "albumCover", "album_cover", "albumCoverPath", "album_cover_path",
            "albumArtPath", "album_art_path", "coverPath", "cover_path", "artworkPath", "artwork_path",
            "picPath", "pic_path", "pic", "albumCoverData", "coverData", "cover_data",
            "albumBytes", "album_bytes", "albumArtBytes", "album_art_bytes", "albumart", "coverBytes",
            "album_art", "albumArt", "art", "artwork", "image", "bitmap", "Media_Image",
            "icon", "thumbnail", "picture", "photo", "albumArtUri", "art_uri", "cover_uri"
        };
        for (String ak : keys) {
            if (tryExtractArtObject(x.get(ak), t)) return;
        }
        // Respaldo genérico: si alguna app (p. ej. Open Headunit) envía un Bitmap o byte[] bajo otro nombre de extra
        try {
            for (String k : x.keySet()) {
                Object val = x.get(k);
                if (val instanceof Bitmap || val instanceof byte[]) {
                    if (tryExtractArtObject(val, t)) return;
                }
            }
        } catch (Throwable ignored) { }
    }

    private boolean tryExtractArtObject(Object img, Track t) {
        if (img == null) return false;
        if (img instanceof Bitmap && !((Bitmap) img).isRecycled()) {
            t.art = (Bitmap) img; t.artSet = true; return true;
        }
        if (img instanceof byte[]) {
            byte[] b = (byte[]) img;
            if (b.length > 64) {
                try {
                    t.art = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length);
                    if (t.art != null && !t.art.isRecycled()) { t.artSet = true; return true; }
                } catch (Throwable ignored) { }
            }
        }
        if (img instanceof android.net.Uri) {
            return decodeArtUri((android.net.Uri) img, t);
        }
        if (img instanceof String && ((String) img).trim().length() > 1) {
            return decodeArtString(((String) img).trim(), t);
        }
        return false;
    }

    private boolean decodeArtUri(android.net.Uri u, Track t) {
        java.io.InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(u);
            if (in != null) {
                t.art = android.graphics.BitmapFactory.decodeStream(in);
                if (t.art != null && !t.art.isRecycled()) { t.artSet = true; return true; }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
        return false;
    }

    private boolean decodeArtString(String s, Track t) {
        try {
            if (s.startsWith("content://") || s.startsWith("file://")) {
                return decodeArtUri(android.net.Uri.parse(s), t);
            }
            if (s.startsWith("/")) {
                t.art = android.graphics.BitmapFactory.decodeFile(s);
                if (t.art != null && !t.art.isRecycled()) { t.artSet = true; return true; }
            }
            if (s.length() > 120) {
                String b64 = s;
                int comma = b64.indexOf(',');
                if (b64.startsWith("data:image") && comma > 0) b64 = b64.substring(comma + 1);
                byte[] bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                if (bytes != null && bytes.length > 64) {
                    t.art = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (t.art != null && !t.art.isRecycled()) { t.artSet = true; return true; }
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** Avisos propios de la pantalla (Bluetooth Autochips y widget multimedia Clinkway). */
    private boolean handleVendor(String a, Bundle x) {
        if (AVRCP_MEDIA.equals(a)) {
            Track t = new Track();
            t.origin = "bt";
            t.source = "Bluetooth";
            t.title = str(x, AVRCP + "extra.MEDIA_TITLE");
            t.artist = str(x, AVRCP + "extra.MEDIA_ARTIST");
            if (t.title != null) btTitle = t.title;
            if (t.artist != null) btArtist = t.artist;
            t.album = str(x, AVRCP + "extra.MEIDA_ALBUM", AVRCP + "extra.MEDIA_ALBUM");
            emit(t);
            return true;
        }
        if (AVRCP_PLAYBACK.equals(a)) {
            Track t = new Track();
            t.origin = "bt";
            t.source = "Bluetooth";
            t.title = btTitle;   // el aviso de tiempo no trae título: se usa el último conocido
            t.artist = btArtist;
            long len = num(x, AVRCP + "extra.MEDIA_LENGTH");
            long pos = num(x, AVRCP + "extra.MEDIA_POSITION");
            if (len > 0) t.durationMs = len;
            if (pos >= 0) t.positionMs = pos;
            Object st = x.get(AVRCP + "extra.PLAYBACK_STATUS");
            if (st instanceof Number) t.playing = ((Number) st).intValue() == 1;
            emit(t);
            return true;
        }
        if (CLW_INFO.equals(a) || CLW_STATE.equals(a) || CLW_TIME.equals(a) || CLW_IMAGE.equals(a)) {
            Track t = new Track();
            int type = x.containsKey("Media_Type") ? x.getInt("Media_Type", -1) : -1;
            t.source = type == 3 ? "Bluetooth" : "Equipo";
            t.origin = type == 3 ? "bt" : "unit";
            if (CLW_INFO.equals(a)) {
                t.title = str(x, "Media_Title");
                t.artist = str(x, "Media_Artist");
                t.album = str(x, "Media_Album");
                if (type == 3) { if (t.title != null) btTitle = t.title; if (t.artist != null) btArtist = t.artist; }
            } else if (CLW_STATE.equals(a)) {
                Object st = x.get("Play_State");
                if (st != null) t.playing = bool(st);
            } else if (CLW_TIME.equals(a)) {
                long cur = num(x, "Media_Current_Time");
                long tot = num(x, "Media_Total_Time");
                if (tot > 0) t.durationMs = tot;
                if (cur >= 0) t.positionMs = cur;
            } else {
                Object img = x.get("Media_Image");
                if (img == null) img = x.get("artwork");
                if (img instanceof Bitmap) { t.art = (Bitmap) img; t.artSet = true; }
                else if (img instanceof String) {
                    try { t.art = android.graphics.BitmapFactory.decodeFile((String) img); t.artSet = t.art != null; } catch (Throwable ignored) { }
                } else if (img instanceof byte[]) {
                    byte[] b = (byte[]) img;
                    try { t.art = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length); t.artSet = t.art != null; } catch (Throwable ignored) { }
                }
                if (!t.artSet) return true;
            }
            emit(t);
            return true;
        }
        return false;
    }

    // ── Bluetooth del sistema (AVRCP de Android 5+): para el diagnóstico ──
    static String avrcpLast = "ninguno";
    static long avrcpAt;
    static int avrcpCount;

    /** Aviso TRACK_EVENT del Bluetooth del sistema: canción (MediaMetadata) y/o estado (PlaybackState). */
    private boolean handleAvrcp(Bundle x) {
        Track t = new Track();
        t.origin = "bt";
        t.source = "Bluetooth";
        int got = AvrcpMeta.fill(x, t);
        if (got == 0) return false;
        if ((got & AvrcpMeta.META) != 0) {
            btTitle = t.title;
            btArtist = t.artist;
        } else {
            t.title = btTitle;   // el aviso de estado no trae la canción: se usa la última conocida
            t.artist = btArtist;
        }
        avrcpCount++;
        avrcpAt = android.os.SystemClock.elapsedRealtime();
        avrcpLast = "«" + btTitle + "» — " + btArtist
                + (t.playing == null ? "" : t.playing ? " · sonando" : " · en pausa")
                + (t.positionMs >= 0 ? " · " + (t.positionMs / 1000) + " s" : "");
        if (t.title == null && t.artist == null && t.playing == null) return true;
        emit(t);
        return true;
    }

    private String sourceFromAction(String a, String modeHint) {
        String l = a.toLowerCase();
        String mh = modeHint != null ? modeHint.toLowerCase() : "";
        if (mh.contains("carplay") || l.contains("carplay")) return "CarPlay";
        if (l.contains("zlink") || l.contains("tlink") || l.contains("carlink") || l.contains("carletter")
                || l.contains("speedplay") || l.contains("phonemirror") || l.contains("autokit") || l.contains("aa_media")) {
            return Projection.sourceLabel(a, modeHint);
        }
        if (l.contains("bluetooth") || l.contains(".bt") || l.contains("avrcp") || l.contains("a2dp")) return "Bluetooth";
        if (l.contains("spotify")) return "Spotify";
        if (l.contains("playerpro")) return "PlayerPro";
        if (l.contains("maxmpz")) return "Poweramp";
        if (l.contains("deezer")) return "Deezer";
        if (l.contains("vlc")) return "VLC";
        if (l.contains("com.android.music")) return "Música";
        String s = a.substring(0, a.lastIndexOf('.'));
        String[] p = s.split("\\.");
        String n = p.length > 1 ? p[1] : p[0];
        return n.substring(0, 1).toUpperCase() + n.substring(1);
    }

    private static String str(Bundle x, String... keys) {
        for (String k : keys) {
            Object o = x.get(k);
            if (o instanceof String && ((String) o).trim().length() > 0
                    && !"Not Provided".equalsIgnoreCase(((String) o).trim()) && !"unknown".equalsIgnoreCase(((String) o).trim())) return ((String) o).trim();
        }
        return null;
    }

    private static long num(Bundle x, String... keys) {
        for (String k : keys) {
            Object o = x.get(k);
            if (o instanceof Number) return ((Number) o).longValue();
            if (o instanceof String) try { return Long.parseLong(((String) o).trim()); } catch (Exception ignored) { }
        }
        return -1;
    }

    private static Boolean bool(Object o) {
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) {
            int v = ((Number) o).intValue();
            if (v == 1 || v == 3) return Boolean.TRUE;
            if (v == 0 || v == 2) return Boolean.FALSE;
            return null;
        }
        if (o instanceof String) {
            String s = ((String) o).trim().toLowerCase(java.util.Locale.US);
            if ("true".equals(s) || "1".equals(s) || "playing".equals(s) || "play".equals(s)) return Boolean.TRUE;
            if ("false".equals(s) || "0".equals(s) || "paused".equals(s) || "pause".equals(s) || "stopped".equals(s)) return Boolean.FALSE;
        }
        return null;
    }

    private void emit(final Track t) {
        ui.post(new Runnable() { public void run() { listener.onTrack(t); } });
    }

    // ── pantalla de control remoto del sistema ──
    private void registerDisplay() {
        if (android.os.Build.VERSION.SDK_INT < 14 || android.os.Build.VERSION.SDK_INT > 18) return;
        try {
            Class<?> rcd = Class.forName("android.media.IRemoteControlDisplay");
            display = Class.forName("com.stradaos.launcher.RcDisplay").getConstructor(RcCallback.class).newInstance(new Display());
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            try {
                AudioManager.class.getMethod("registerRemoteControlDisplay", rcd).invoke(am, display);
            } catch (NoSuchMethodException e) {
                AudioManager.class.getMethod("registerRemoteControlDisplay", rcd, int.class, int.class)
                    .invoke(am, display, 300, 300);
            }
            try { // pedir carátula (Android 4.0–4.2)
                AudioManager.class.getMethod("remoteControlDisplayUsesBitmapSize", rcd, int.class, int.class)
                    .invoke(am, display, 300, 300);
            } catch (Throwable ignored) { }
        } catch (Throwable e) {
            display = null;
        }
    }

    private void unregisterDisplay() {
        if (display == null) return;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            AudioManager.class.getMethod("unregisterRemoteControlDisplay", Class.forName("android.media.IRemoteControlDisplay")).invoke(am, display);
        } catch (Throwable ignored) { }
        display = null;
    }

    private String sourceFrom(PendingIntent pi) {
        try {
            String pkg = pi.getTargetPackage();
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable e) {
            return null;
        }
    }

    private Track fromMeta(Bundle m) {
        Track t = new Track();
        t.origin = "rcc";
        t.source = lastSource;
        if (m != null) {
            t.title = m.getString("7");                       // TITLE
            t.artist = m.getString("2");                      // ARTIST
            if (t.artist == null) t.artist = m.getString("13"); // ALBUMARTIST
            t.album = m.getString("1");                       // ALBUM
            try { long d = m.getLong("9", -1); if (d > 0) t.durationMs = d; } catch (Throwable ignored) { }
        }
        return t;
    }

    private class Display implements RcCallback {
        public void clientId(PendingIntent pi, boolean clearing) {
            try {
                if (clearing) {
                    lastSource = null;
                    lastMeta = null;
                    Track t = new Track();
                    t.origin = "rcc";
                    t.clear = true;
                    t.artSet = true;
                    emit(t);
                } else if (pi != null) {
                    lastSource = sourceFrom(pi);
                }
            } catch (Throwable ignored) { }
        }
        public void playbackState(int state, long pos) {
            try {
                Track tr = fromMeta(lastMeta);
                tr.playing = state == 3 || state == 4 || state == 5 || state == 8;
                if (pos >= 0) tr.positionMs = pos;
                emit(tr);
            } catch (Throwable ignored) { }
        }
        public void metadata(Bundle m) {
            try { lastMeta = m; emit(fromMeta(m)); } catch (Throwable ignored) { }
        }
        public void artwork(Bitmap b) {
            try {
                Track t = fromMeta(lastMeta);
                t.art = b == null ? null : b.copy(Bitmap.Config.ARGB_8888, false);
                t.artSet = true;
                emit(t);
            } catch (Throwable ignored) { }
        }
        public void allMetadata(Bundle m, Bitmap b) {
            try {
                lastMeta = m;
                Track t = fromMeta(m);
                t.art = b == null ? null : b.copy(Bitmap.Config.ARGB_8888, false);
                t.artSet = true;
                emit(t);
            } catch (Throwable ignored) { }
        }
    }
}
