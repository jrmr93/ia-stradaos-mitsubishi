package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Copia de seguridad de la configuración (2.21, idea de ashoksoft en Reddit): todo lo que el usuario configuró
 * (ajustes, mantenimientos, kilometraje, aceite y la foto del vehículo) en UN archivo que se guarda en la memoria de
 * la pantalla o en una USB. Nada sale a internet: es un archivo de texto (JSON) que el usuario puede copiar.
 *
 * Sirve para las pantallas que hay que restablecer de fábrica cada tanto (se pierde todo) y para pasar la
 * configuración a otra pantalla.
 */
public class Backup {
    static final String PREFIX = "StradaOS-backup", EXT = ".json", AUTO = "StradaOS-backup-auto.json";
    static final int FORMAT = 2;
    private static final long MAX_SINGLE_FILE = 26L * 1024 * 1024;
    private static final long MAX_BACKUP_BYTES = 96L * 1024 * 1024;

    /**
     * Claves que solo se ignoran como disparador del observador de copia automática (para evitar bucles
     * infinitos al guardar backup_last). En build() y apply() NO se excluye ninguna preferencia.
     */
    private static final String[] AUTO_IGNORE = {"backup_last", "upd_last", "opens", "first_use"};

    /** Claves que el formato antiguo v1 excluía: al restaurar una copia v1 vieja, se conservan si no vienen en el archivo. */
    private static final String[] LEGACY_V1_SKIP = {"map_dl_", "map_file", "map_provider", "upd_last", "sim_screen",
        "city_key", "city_name", "opens", "donate_url", "backup_", "first_use", "enjoy_", "theme_last_dark",
        "ai_key", "lic_seed", "lic_test", "obd_speed_demo"};

    private static boolean isLegacyV1Skip(String k) {
        if (k == null) return false;
        for (String p : LEGACY_V1_SKIP) if (k.startsWith(p)) return true;
        return false;
    }

    static boolean isAutoIgnore(String k) {
        if (k == null) return true;
        for (String p : AUTO_IGNORE) if (k.equals(p)) return true;
        return false;
    }

    /** Compatibilidad: ya no se excluye ninguna clave en la copia ni en la restauración. */
    static boolean skip(String k) {
        return false;
    }

    /** Lo que se sabe de una copia sin restaurarla. */
    static class Info {
        File file;
        long created;
        String version, device;
        int settings;
        int extraPrefs;
        int files;
        boolean photo;
        boolean parkia;
    }

    // ───────────────────────── crear ─────────────────────────

    private static String photoCache;
    private static long photoStamp = -1;
    private static String photoLightCache;
    private static long photoLightStamp = -1;

    private static synchronized void clearPhotoCache() {
        photoCache = null;
        photoStamp = -1;
        photoLightCache = null;
        photoLightStamp = -1;
    }

    /** Nombres de todos los archivos de SharedPreferences distintos de «launcher» (conocidos + descubiertos). */
    private static List<String> extraPrefNames(Context c) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<String>();
        names.add("parkia");
        names.add("strada_splash_audio");
        try {
            File spDir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
            File[] fs = spDir.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    String n = f.getName();
                    if (!f.isFile() || !n.endsWith(".xml")) continue;
                    String base = n.substring(0, n.length() - 4);
                    if (base.length() == 0 || "launcher".equals(base)) continue;
                    names.add(base);
                }
            }
        } catch (Throwable ignored) { }
        return new ArrayList<String>(names);
    }

    private static JSONObject encodePrefs(SharedPreferences p) throws Exception {
        JSONObject pr = new JSONObject();
        if (p == null) return pr;
        for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (k == null || v == null) continue;
            JSONObject o = new JSONObject();
            if (v instanceof String) o.put("t", "s").put("v", v);
            else if (v instanceof Boolean) o.put("t", "b").put("v", ((Boolean) v).booleanValue());
            else if (v instanceof Integer) o.put("t", "i").put("v", ((Integer) v).intValue());
            else if (v instanceof Long) o.put("t", "l").put("v", ((Long) v).longValue());
            else if (v instanceof Float) {
                float f = (Float) v;
                if (Float.isNaN(f) || Float.isInfinite(f)) continue;
                o.put("t", "f").put("v", String.valueOf(f));   // como texto: vuelve exactamente el mismo número
            } else if (v instanceof Set) {
                JSONArray a = new JSONArray();
                for (Object x : (Set<?>) v) a.put(String.valueOf(x));
                o.put("t", "ss").put("v", a);
            } else continue;
            pr.put(k, o);
        }
        return pr;
    }

    private static void decodePrefsInto(JSONObject pr, SharedPreferences.Editor e) throws Exception {
        if (pr == null) return;
        Iterator<String> it = pr.keys();
        while (it.hasNext()) {
            String k = it.next();
            JSONObject o = pr.optJSONObject(k);
            if (o == null) continue;
            String t = o.optString("t");
            if ("s".equals(t)) e.putString(k, o.getString("v"));
            else if ("b".equals(t)) e.putBoolean(k, o.getBoolean("v"));
            else if ("i".equals(t)) e.putInt(k, o.getInt("v"));
            else if ("l".equals(t)) e.putLong(k, o.getLong("v"));
            else if ("f".equals(t)) e.putFloat(k, Float.parseFloat(o.getString("v")));
            else if ("ss".equals(t)) {
                JSONArray a = o.getJSONArray("v");
                HashSet<String> set = new HashSet<String>();
                for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                e.putStringSet(k, set);
            }
        }
    }

    /** Decide si un archivo relativo dentro de getFilesDir() pertenece a la sección general «files». */
    private static boolean includeInFilesSection(String rel, File f) {
        if (rel == null || rel.length() == 0) return false;
        String low = rel.toLowerCase(java.util.Locale.US);
        // car.png, car_light.png y app_icons/ ya viajan en sus campos dedicados (compatibilidad v1 sin duplicar tamaño)
        if (low.equals(CarPhoto.FILE.toLowerCase(java.util.Locale.US))
                || low.equals(CarPhoto.FILE_LIGHT.toLowerCase(java.util.Locale.US))
                || low.startsWith(AppIcons.DIR.toLowerCase(java.util.Locale.US) + "/")) {
            return false;
        }
        // Temporales en curso, instaladores descargados o mapas .map gigantes (>30 MB) que se enlazan por ruta
        if (low.endsWith(".tmp") || low.endsWith(".part") || low.endsWith(".apk")) return false;
        if (low.startsWith("mapas/") && low.endsWith(".map")) return false;
        if (f != null && (f.length() <= 0 || f.length() > MAX_SINGLE_FILE)) return false;
        return true;
    }

    private static void collectFilesRec(File baseDir, File cur, String prefix, JSONObject out) {
        File[] fs = null;
        try { fs = cur.listFiles(); } catch (Throwable ignored) { }
        if (fs == null) return;
        for (File f : fs) {
            String name = f.getName();
            if (name == null || name.length() == 0 || name.equals(".") || name.equals("..")) continue;
            String rel = prefix.length() == 0 ? name : (prefix + "/" + name);
            if (f.isDirectory()) {
                if (rel.equalsIgnoreCase(AppIcons.DIR)) continue;
                collectFilesRec(baseDir, f, rel, out);
            } else if (f.isFile() && includeInFilesSection(rel, f)) {
                try {
                    byte[] bytes = readAll(new FileInputStream(f));
                    out.put(rel, Base64.encodeToString(bytes, Base64.NO_WRAP));
                } catch (Throwable ignored) { }
            }
        }
    }

    private static void deleteStaleFilesRec(File cur, String prefix, Set<String> keep) {
        File[] fs = null;
        try { fs = cur.listFiles(); } catch (Throwable ignored) { }
        if (fs == null) return;
        for (File f : fs) {
            String name = f.getName();
            if (name == null || name.length() == 0 || name.equals(".") || name.equals("..")) continue;
            String rel = prefix.length() == 0 ? name : (prefix + "/" + name);
            if (f.isDirectory()) {
                if (rel.equalsIgnoreCase(AppIcons.DIR) || rel.equalsIgnoreCase("mapas")) continue;
                deleteStaleFilesRec(f, rel, keep);
                try {
                    File[] rem = f.listFiles();
                    if (rem != null && rem.length == 0) f.delete();
                } catch (Throwable ignored) { }
            } else if (f.isFile() && includeInFilesSection(rel, null)) {
                if (!keep.contains(rel)) {
                    try { f.delete(); } catch (Throwable ignored) { }
                }
            }
        }
    }

    private static File safeChild(File baseDir, String rel) throws Exception {
        if (rel == null || rel.length() == 0 || rel.startsWith("/") || rel.startsWith("\\") || rel.contains("..")) {
            throw new IllegalArgumentException("ruta inválida: " + rel);
        }
        File target = new File(baseDir, rel);
        String baseCanon = canon(baseDir);
        String tgtCanon = canon(target);
        if (!tgtCanon.equals(baseCanon) && !tgtCanon.startsWith(baseCanon + File.separator)) {
            throw new IllegalArgumentException("ruta fuera del directorio: " + rel);
        }
        return target;
    }

    private static void writeBytes(File f, byte[] data) throws Exception {
        File p = f.getParentFile();
        if (p != null && !p.isDirectory()) p.mkdirs();
        FileOutputStream os = new FileOutputStream(f);
        try {
            os.write(data);
            os.flush();
        } finally {
            os.close();
        }
    }

    /** El texto de la copia completa (JSON): guarda absolutamente todas las preferencias, Parkia, audios, logos y archivos. */
    static String build(Context c) throws Exception {
        SharedPreferences p = c.getSharedPreferences("launcher", 0);
        JSONObject root = new JSONObject();
        root.put("app", "StradaOS");
        root.put("format", FORMAT);
        root.put("version", Updates.currentVersion(c));
        root.put("created", System.currentTimeMillis());
        root.put("device", (Build.MANUFACTURER + " " + Build.MODEL).trim());
        root.put("api", Build.VERSION.SDK_INT);

        // 1) TODAS las preferencias de «launcher» sin excluir ninguna clave
        root.put("prefs", encodePrefs(p));

        // 2) TODAS las demás SharedPreferences (Parkia, SplashAudio y cualquier otra existente)
        JSONObject extraPrefs = new JSONObject();
        for (String name : extraPrefNames(c)) {
            SharedPreferences sp = c.getSharedPreferences(name, 0);
            JSONObject enc = encodePrefs(sp);
            if (enc.length() > 0) extraPrefs.put(name, enc);
        }
        root.put("extra_prefs", extraPrefs);

        // 3) Foto del vehículo (oscuro y claro)
        File photo = new File(c.getFilesDir(), CarPhoto.FILE);
        if (photo.isFile() && photo.length() > 0 && photo.length() <= MAX_SINGLE_FILE) {
            synchronized (Backup.class) {
                if (photoCache == null || photoStamp != photo.lastModified()) {
                    photoCache = Base64.encodeToString(readAll(new FileInputStream(photo)), Base64.NO_WRAP);
                    photoStamp = photo.lastModified();
                }
                root.put("photo", photoCache);
            }
        }
        File photoLight = new File(c.getFilesDir(), CarPhoto.FILE_LIGHT);
        if (photoLight.isFile() && photoLight.length() > 0 && photoLight.length() <= MAX_SINGLE_FILE) {
            synchronized (Backup.class) {
                if (photoLightCache == null || photoLightStamp != photoLight.lastModified()) {
                    photoLightCache = Base64.encodeToString(readAll(new FileInputStream(photoLight)), Base64.NO_WRAP);
                    photoLightStamp = photoLight.lastModified();
                }
                root.put("photo_light", photoLightCache);
            }
        }

        // 4) Íconos personalizados de apps
        JSONObject ic = new JSONObject();
        for (Map.Entry<String, byte[]> e : AppIcons.all(c).entrySet()) {
            ic.put(e.getKey(), Base64.encodeToString(e.getValue(), Base64.NO_WRAP));
        }
        root.put("icons", ic);

        // 5) TODOS los demás archivos internos del usuario en getFilesDir()
        //    (logo de marca, foto 3D copilot, bienvenida, wake splash, audios de arranque,
        //     ruta activa nav_active.json, caché OBD IA, clima guardado, reportes internos, etc.)
        JSONObject files = new JSONObject();
        collectFilesRec(c.getFilesDir(), c.getFilesDir(), "", files);
        root.put("files", files);

        // 6) Reportes OBD guardados en getExternalFilesDir("obd") si es una carpeta distinta
        JSONObject extObd = new JSONObject();
        try {
            File extDir = c.getExternalFilesDir("obd");
            File intObd = new File(c.getFilesDir(), "obd");
            if (extDir != null && extDir.isDirectory() && !canon(extDir).equals(canon(intObd))) {
                File[] fs = extDir.listFiles();
                if (fs != null) {
                    for (File f : fs) {
                        if (f.isFile() && f.length() > 0 && f.length() <= MAX_SINGLE_FILE) {
                            try {
                                extObd.put(f.getName(), Base64.encodeToString(readAll(new FileInputStream(f)), Base64.NO_WRAP));
                            } catch (Throwable ignored) { }
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        root.put("ext_obd", extObd);

        return root.toString();
    }

    static byte[] readAll(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > MAX_BACKUP_BYTES) throw new Exception("archivo demasiado grande");
            }
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    static String name() {
        return PREFIX + "-" + new java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(new java.util.Date()) + EXT;
    }

    // ───────────────────────── dónde guardar ─────────────────────────

    /** Memoria de la pantalla (la «tarjeta SD» interna). */
    static File primary() { return Environment.getExternalStorageDirectory(); }

    /** Carpetas propias de StradaOS en cada memoria (Android 4.4+): se puede escribir en ellas sin permisos. */
    static File[] appDirs(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 19) {
                File[] d = c.getExternalFilesDirs(null);
                if (d != null) return d;
            }
            File one = c.getExternalFilesDir(null);
            return one != null ? new File[]{one} : new File[0];
        } catch (Throwable e) { return new File[0]; }
    }

    private static String canon(File f) {
        try { return f.getCanonicalPath(); } catch (Throwable e) { return f.getAbsolutePath(); }
    }

    /** Memorias USB y tarjetas SD conectadas (la raíz de cada una). */
    static List<File> removable(Context c) {
        LinkedHashMap<String, File> out = new LinkedHashMap<String, File>();
        String prim = canon(primary());
        // 1) Lo que Android reconoce como memoria (4.4+): …/Android/data/<paquete>/files → la raíz está 4 carpetas arriba
        for (File d : appDirs(c)) {
            if (d == null) continue;
            File r = d;
            for (int i = 0; i < 4 && r != null; i++) r = r.getParentFile();
            if (r != null && r.isDirectory() && !canon(r).equals(prim)) out.put(canon(r), r);
        }
        // 2) Las carpetas donde las pantallas de carro montan las USB (muchas no avisan a Android)
        ArrayList<File> cand = new ArrayList<File>();
        String sec = System.getenv("SECONDARY_STORAGE");
        if (sec != null) for (String r : sec.split(":")) if (r.length() > 0) cand.add(new File(r));
        for (String parent : new String[]{"/storage", "/mnt", "/mnt/media_rw", "/mnt/usb_storage"}) {
            File[] fs = null;
            try { fs = new File(parent).listFiles(); } catch (Throwable ignored) { }
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName().toLowerCase(java.util.Locale.US);
                boolean vol = n.matches("[0-9a-f]{4}-[0-9a-f]{4}") || n.startsWith("usb") || n.startsWith("udisk") || n.startsWith("uhost")
                    || n.startsWith("extsd") || n.startsWith("external_sd") || n.startsWith("sdcard1") || n.startsWith("ext_sd")
                    || n.equals("card") || n.startsWith("tf") || n.startsWith("usbdisk") || n.startsWith("usb_storage");
                if (vol || parent.equals("/mnt/usb_storage")) cand.add(f);
            }
        }
        cand.add(new File("/udisk"));
        for (int i = 0; i < cand.size() && i < 60; i++) {
            File f = cand.get(i);
            try {
                if (!f.isDirectory() || !f.canRead()) continue;
                String cp = canon(f);
                if (cp.equals(prim) || out.containsKey(cp)) continue;
                File[] ls = f.listFiles();
                if (ls == null) continue;
                if (!f.canWrite()) {
                    // punto de montaje vacío (sin memoria puesta) o carpeta que solo agrupa memorias
                    // (p. ej. /mnt/usb_storage/USB_DISK0/udisk0): se miran las de adentro
                    boolean onlyDirs = ls.length > 0 && ls.length <= 4;
                    for (File ch : ls) if (!ch.isDirectory()) onlyDirs = false;
                    if (ls.length == 0) continue;
                    if (onlyDirs) { for (File ch : ls) cand.add(ch); continue; }
                }
                out.put(cp, f);
            } catch (Throwable ignored) { }
        }
        return new ArrayList<File>(out.values());
    }

    /**
     * Guarda la copia en una memoria. Primero en la carpeta «StradaOS» a la vista del usuario; si Android no deja
     * escribir ahí (memorias extraíbles en Android 4.4 a 10), en la carpeta propia de StradaOS dentro de esa memoria.
     */
    static File save(Context c, File root, String name, String json) throws Exception {
        Exception first = null;
        try {
            return writeFile(new File(root, "StradaOS"), name, json);
        } catch (Exception e) { first = e; }
        String rp = canon(root);
        for (File d : appDirs(c)) {
            if (d == null || !canon(d).startsWith(rp)) continue;
            try { return writeFile(d, name, json); } catch (Exception ignored) { }
        }
        throw first;
    }

    private static File writeFile(File dir, String name, String json) throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new java.io.IOException("no se pudo crear " + dir);
        File tmp = new File(dir, name + ".tmp"), f = new File(dir, name);
        byte[] data = json.getBytes("UTF-8");
        FileOutputStream os = new FileOutputStream(tmp);
        try {
            os.write(data);
            os.flush();
            try { os.getFD().sync(); } catch (Throwable ignored) { }   // que quede en la memoria aunque se apague el carro
        } finally {
            os.close();
        }
        if (tmp.length() != data.length) { tmp.delete(); throw new java.io.IOException("la memoria no guardó el archivo completo"); }
        if (f.exists()) f.delete();
        if (!tmp.renameTo(f)) { tmp.delete(); throw new java.io.IOException("no se pudo guardar " + f); }
        return f;
    }

    static void write(OutputStream os, String json) throws Exception {
        try { os.write(json.getBytes("UTF-8")); os.flush(); } finally { os.close(); }
    }

    /**
     * Copia automática: un solo archivo (siempre el mismo nombre) en la memoria de la pantalla y en cada USB conectada.
     * Devuelve cuántas se guardaron.
     */
    static int auto(Context c) {
        int ok = 0;
        try {
            String json = build(c);
            ArrayList<File> roots = new ArrayList<File>();
            roots.add(primary());
            roots.addAll(removable(c));
            for (File r : roots) {
                try { save(c, r, AUTO, json); ok++; } catch (Throwable ignored) { }
            }
        } catch (Throwable e) {
            Guard.log("Copia automática: " + e);
        }
        return ok;
    }

    // ───────────────────────── buscar y leer ─────────────────────────

    /** Copias que hay en la memoria de la pantalla y en las USB, de la más nueva a la más vieja. */
    static List<Info> find(Context c) {
        ArrayList<File> dirs = new ArrayList<File>();
        ArrayList<File> roots = new ArrayList<File>();
        roots.add(primary());
        roots.addAll(removable(c));
        for (File r : roots) {
            dirs.add(r);
            dirs.add(new File(r, "StradaOS"));
            dirs.add(new File(r, "Download"));
            dirs.add(new File(r, "Download/StradaOS"));
        }
        for (File d : appDirs(c)) if (d != null) dirs.add(d);
        // y una búsqueda amplia (3 carpetas de profundidad) por si la pantalla monta las USB en otro lado
        HashSet<String> walked = new HashSet<String>();
        int[] budget = {2500};
        for (String r : new String[]{canon(primary()), "/storage", "/mnt"}) walk(new File(r), 0, dirs, walked, budget);
        ArrayList<Info> out = new ArrayList<Info>();
        HashSet<String> seen = new HashSet<String>();
        for (File d : dirs) {
            File[] fs = null;
            try { fs = d.listFiles(); } catch (Throwable ignored) { }
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName();
                if (!f.isFile() || !n.startsWith(PREFIX) || !n.endsWith(EXT) || !seen.add(canon(f))) continue;
                try {
                    Info i = peek(new String(readAll(new FileInputStream(f)), "UTF-8"));
                    if (i == null) continue;
                    i.file = f;
                    if (i.created <= 0) i.created = f.lastModified();
                    out.add(i);
                } catch (Throwable ignored) { }
            }
        }
        java.util.Collections.sort(out, new java.util.Comparator<Info>() {
            public int compare(Info a, Info b) { return a.created < b.created ? 1 : a.created > b.created ? -1 : 0; }
        });
        return out;
    }

    private static void walk(File d, int depth, List<File> dirs, Set<String> seen, int[] budget) {
        if (depth > 3 || budget[0]-- <= 0) return;
        if (!seen.add(canon(d))) return;
        File[] fs = null;
        try { fs = d.listFiles(); } catch (Throwable ignored) { }
        if (fs == null) return;
        boolean has = false;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (n.equals("Android") || n.equals("obb") || n.equals("asec") || n.equals("secure") || n.equals("runtime") || n.equals("DCIM")) continue;
                walk(f, depth + 1, dirs, seen, budget);
            } else if (n.startsWith(PREFIX) && n.endsWith(EXT)) has = true;
        }
        if (has) dirs.add(d);
    }

    /** Datos de una copia, o null si el texto no es una copia de StradaOS. */
    static Info peek(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject pr = root.optJSONObject("prefs");
            if (!"StradaOS".equals(root.optString("app")) || pr == null) return null;
            Info i = new Info();
            i.created = root.optLong("created", 0);
            i.version = root.optString("version", "");
            i.device = root.optString("device", "");
            i.settings = pr.length();
            i.photo = root.optString("photo", "").length() > 0 || root.optString("photo_light", "").length() > 0;
            JSONObject ep = root.optJSONObject("extra_prefs");
            if (ep != null) {
                i.extraPrefs = ep.length();
                JSONObject pk = ep.optJSONObject("parkia");
                i.parkia = pk != null && pk.length() > 0;
            }
            int fc = 0;
            JSONObject fl = root.optJSONObject("files");
            if (fl != null) fc += fl.length();
            JSONObject ic = root.optJSONObject("icons");
            if (ic != null) fc += ic.length();
            JSONObject eo = root.optJSONObject("ext_obd");
            if (eo != null) fc += eo.length();
            i.files = fc;
            return i;
        } catch (Throwable e) { return null; }
    }

    // ───────────────────────── restaurar ─────────────────────────

    /**
     * Reemplaza absolutamente toda la configuración y archivos por los de la copia. Devuelve null si salió bien,
     * o el motivo (en español, se traduce al mostrarlo). No toca nada si el archivo está dañado.
     */
    static String apply(Context c, String json) {
        JSONObject root, pr;
        try {
            root = new JSONObject(json);
            pr = root.optJSONObject("prefs");
        } catch (Throwable e) { return "Este archivo no es una copia de seguridad de StradaOS"; }
        if (!"StradaOS".equals(root.optString("app")) || pr == null) return "Este archivo no es una copia de seguridad de StradaOS";
        int fmt = root.optInt("format", 1);
        if (fmt > FORMAT) return "Esta copia se hizo con una versión más nueva de StradaOS. Actualiza StradaOS y vuelve a intentarlo";
        try {
            // 1) Decodificar y validar TODOS los binarios antes de escribir nada en disco
            String photo = root.optString("photo", "");
            byte[] data = photo.length() > 0 ? Base64.decode(photo, Base64.DEFAULT) : null;
            String photoLight = root.optString("photo_light", "");
            byte[] dataLight = photoLight.length() > 0 ? Base64.decode(photoLight, Base64.DEFAULT) : null;

            JSONObject ic = root.optJSONObject("icons");
            Map<String, byte[]> icons = null;
            if (ic != null) {
                icons = new LinkedHashMap<String, byte[]>();
                Iterator<String> ik = ic.keys();
                while (ik.hasNext()) {
                    String n = ik.next();
                    icons.put(n, Base64.decode(ic.getString(n), Base64.DEFAULT));
                }
            }

            JSONObject filesObj = root.optJSONObject("files");
            Map<String, byte[]> filesMap = null;
            if (filesObj != null) {
                filesMap = new LinkedHashMap<String, byte[]>();
                Iterator<String> fk = filesObj.keys();
                while (fk.hasNext()) {
                    String rel = fk.next();
                    // Validar que la ruta sea segura antes de modificar el sistema
                    safeChild(c.getFilesDir(), rel);
                    filesMap.put(rel, Base64.decode(filesObj.getString(rel), Base64.DEFAULT));
                }
            }

            JSONObject extObdObj = root.optJSONObject("ext_obd");
            Map<String, byte[]> extObdMap = null;
            if (extObdObj != null) {
                extObdMap = new LinkedHashMap<String, byte[]>();
                Iterator<String> ek = extObdObj.keys();
                while (ek.hasNext()) {
                    String fn = ek.next();
                    if (fn == null || fn.length() == 0 || fn.contains("/") || fn.contains("\\") || fn.contains("..")) continue;
                    extObdMap.put(fn, Base64.decode(extObdObj.getString(fn), Base64.DEFAULT));
                }
            }

            // 2) Restaurar TODAS las preferencias de «launcher» sin excluir ninguna clave
            //    (en copias v1 antiguas que omitían map_file/map_provider/city_*, se conservan si no vienen en la copia;
            //     y si la copia no traía last_lat/last_lon, se conserva la última ubicación conocida del equipo)
            SharedPreferences p = c.getSharedPreferences("launcher", 0);
            boolean keepLoc = !pr.has("last_lat") && p.contains("last_lat") && p.contains("last_lon");
            float oldLat = keepLoc ? p.getFloat("last_lat", 0f) : 0f;
            float oldLon = keepLoc ? p.getFloat("last_lon", 0f) : 0f;
            SharedPreferences.Editor e = p.edit();
            if (fmt >= 2) {
                e.clear();
            } else {
                for (String k : p.getAll().keySet()) {
                    if (!isLegacyV1Skip(k) || pr.has(k)) e.remove(k);
                }
            }
            decodePrefsInto(pr, e);
            if (keepLoc) {
                e.putFloat("last_lat", oldLat);
                e.putFloat("last_lon", oldLon);
            }
            if (!pr.has("setup_done")) e.putBoolean("setup_done", true);
            if (!e.commit()) return "No se pudo guardar la configuración";

            // 3) Restaurar TODAS las demás SharedPreferences (Parkia, SplashAudio y cualquier otra)
            JSONObject extraPrefs = root.optJSONObject("extra_prefs");
            if (extraPrefs != null || fmt >= 2) {
                HashSet<String> allExtra = new HashSet<String>(extraPrefNames(c));
                if (extraPrefs != null) {
                    Iterator<String> epk = extraPrefs.keys();
                    while (epk.hasNext()) allExtra.add(epk.next());
                }
                for (String spName : allExtra) {
                    if (spName == null || spName.length() == 0 || "launcher".equals(spName)) continue;
                    SharedPreferences sp = c.getSharedPreferences(spName, 0);
                    SharedPreferences.Editor se = sp.edit();
                    se.clear();
                    JSONObject srcObj = extraPrefs != null ? extraPrefs.optJSONObject(spName) : null;
                    if (srcObj != null) decodePrefsInto(srcObj, se);
                    se.commit();
                }
            }

            // 4) Restaurar fotos del vehículo (en copias v2, si no venía foto se elimina la previa)
            File photoFile = new File(c.getFilesDir(), CarPhoto.FILE);
            if (data != null && data.length > 0) {
                writeBytes(photoFile, data);
            } else if (fmt >= 2 && photoFile.exists()) {
                photoFile.delete();
            }
            File photoLightFile = new File(c.getFilesDir(), CarPhoto.FILE_LIGHT);
            if (dataLight != null && dataLight.length > 0) {
                writeBytes(photoLightFile, dataLight);
            } else if (fmt >= 2 && photoLightFile.exists()) {
                photoLightFile.delete();
            }

            // 5) Restaurar íconos propios de apps
            if (icons != null) AppIcons.replaceAll(c, icons);

            // 6) Restaurar todos los archivos internos en getFilesDir() (y eliminar obsoletos en v2)
            if (filesMap != null) {
                deleteStaleFilesRec(c.getFilesDir(), "", filesMap.keySet());
                for (Map.Entry<String, byte[]> fe : filesMap.entrySet()) {
                    File dst = safeChild(c.getFilesDir(), fe.getKey());
                    writeBytes(dst, fe.getValue());
                }
            }

            // 7) Restaurar reportes OBD externos si existen en la copia
            if (extObdMap != null) {
                File extDir = c.getExternalFilesDir("obd");
                if (extDir != null) {
                    if (!extDir.isDirectory()) extDir.mkdirs();
                    if (fmt >= 2) {
                        File[] old = extDir.listFiles();
                        if (old != null) {
                            for (File of : old) {
                                if (of.isFile() && !extObdMap.containsKey(of.getName())) {
                                    try { of.delete(); } catch (Throwable ignored) { }
                                }
                            }
                        }
                    }
                    for (Map.Entry<String, byte[]> oe : extObdMap.entrySet()) {
                        writeBytes(new File(extDir, oe.getKey()), oe.getValue());
                    }
                }
            }

            // 8) Invalidar todos los cachés en memoria para que el sistema tome los datos restaurados al instante
            clearPhotoCache();
            WakeSplash.clearCache();
            Welcome.clearCache();
            DtcInfo.clearCache();
            AppIcons.reload();
            return null;
        } catch (Throwable ex) {
            Guard.log("Restaurar copia: " + ex);
            return "La copia está dañada o incompleta";
        }
    }
}
