package com.stradaos.launcher;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Descubrimiento automático en tiempo de ejecución de los broadcasts de ACC / Sleep / Wake / Power / Backlight
 * compilados dentro de los paquetes {@code com.reglink.*} instalados en radios {@code alps / k80_bsp} (Reglink).
 *
 * Lee de forma segura (solo lectura, en hilo secundario, sin permisos especiales) el AndroidManifest.xml,
 * classes.dex y .vdex/.odex legibles de {@code com.reglink.services} y {@code com.reglink.apps.*} para extraer
 * las cadenas de acción de Intent reales del firmware y registrarlas dinámicamente.
 */
final class ReglinkAcc {

    interface Callback {
        void onDiscovered(List<String> actions, List<String> services);
    }

    private static final int MAX_SCAN_BYTES = 6 * 1024 * 1024;
    private static final int MAX_ACTIONS = 240;

    private ReglinkAcc() { }

    static void discoverAsync(final Context ctx, final Callback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final Set<String> actions = new LinkedHashSet<String>();
                final Set<String> services = new LinkedHashSet<String>();
                try {
                    PackageManager pm = app.getPackageManager();
                    List<ApplicationInfo> all = pm.getInstalledApplications(0);
                    List<ApplicationInfo> targets = new ArrayList<ApplicationInfo>();
                    for (ApplicationInfo ai : all) {
                        String pn = ai.packageName;
                        if (pn == null) continue;
                        if (pn.startsWith("com.reglink")) {
                            targets.add(ai);
                        }
                    }
                    // Priorizar com.reglink.services y com.reglink.apps.systembar primero
                    Collections.sort(targets, new java.util.Comparator<ApplicationInfo>() {
                        private int rank(String p) {
                            if ("com.reglink.services".equals(p)) return 0;
                            if (p.contains("systembar")) return 1;
                            if (p.contains("settings")) return 2;
                            return 3;
                        }
                        public int compare(ApplicationInfo a, ApplicationInfo b) {
                            return rank(a.packageName) - rank(b.packageName);
                        }
                    });

                    for (ApplicationInfo ai : targets) {
                        try {
                            PackageInfo pi = pm.getPackageInfo(ai.packageName, PackageManager.GET_SERVICES);
                            if (pi != null && pi.services != null) {
                                for (ServiceInfo si : pi.services) {
                                    services.add(ai.packageName + "/" + si.name);
                                }
                            }
                        } catch (Throwable ignored) { }

                        if (ai.sourceDir == null) continue;
                        File apk = new File(ai.sourceDir);
                        scanApk(apk, actions);
                        // Si está odexado (Android 8.1), intentar leer .vdex / .odex hermano si es legible
                        File parent = apk.getParentFile();
                        if (parent != null) {
                            String baseName = apk.getName();
                            if (baseName.endsWith(".apk")) baseName = baseName.substring(0, baseName.length() - 4);
                            File[] oatDirs = {
                                new File(parent, "oat/arm"),
                                new File(parent, "oat/arm64"),
                                parent
                            };
                            for (File od : oatDirs) {
                                if (!od.isDirectory()) continue;
                                for (String ext : new String[]{".vdex", ".odex"}) {
                                    File f = new File(od, baseName + ext);
                                    if (f.isFile() && f.canRead() && f.length() > 0 && f.length() <= MAX_SCAN_BYTES) {
                                        scanRawFile(f, actions);
                                    }
                                }
                            }
                        }
                        if (actions.size() >= MAX_ACTIONS) break;
                    }
                } catch (Throwable ignored) { }

                cb.onDiscovered(new ArrayList<String>(actions), new ArrayList<String>(services));
            }
        }).start();
    }

    private static void scanApk(File apk, Set<String> out) {
        if (!apk.isFile() || !apk.canRead()) return;
        ZipFile zf = null;
        try {
            zf = new ZipFile(apk);
            String[] entries = {"AndroidManifest.xml", "classes.dex", "classes2.dex"};
            for (String name : entries) {
                ZipEntry ze = zf.getEntry(name);
                if (ze == null || ze.getSize() <= 0 || ze.getSize() > MAX_SCAN_BYTES) continue;
                InputStream is = null;
                try {
                    is = zf.getInputStream(ze);
                    byte[] data = readAll(is, (int) Math.min(ze.getSize(), MAX_SCAN_BYTES));
                    if ("AndroidManifest.xml".equals(name)) {
                        extractUtf16Strings(data, out);
                    }
                    extractAsciiStrings(data, out);
                } finally {
                    try { if (is != null) is.close(); } catch (Throwable ignored) { }
                }
                if (out.size() >= MAX_ACTIONS) break;
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (zf != null) zf.close(); } catch (Throwable ignored) { }
        }
    }

    private static void scanRawFile(File f, Set<String> out) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            byte[] data = readAll(fis, (int) Math.min(f.length(), MAX_SCAN_BYTES));
            extractAsciiStrings(data, out);
        } catch (Throwable ignored) {
        } finally {
            try { if (fis != null) fis.close(); } catch (Throwable ignored) { }
        }
    }

    private static byte[] readAll(InputStream in, int max) throws Exception {
        byte[] buf = new byte[Math.max(1024, Math.min(max, MAX_SCAN_BYTES))];
        int off = 0, r;
        while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
        if (off == buf.length) return buf;
        byte[] out = new byte[off];
        System.arraycopy(buf, 0, out, 0, off);
        return out;
    }

    private static boolean isActionChar(int b) {
        return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
            || (b >= '0' && b <= '9') || b == '.' || b == '_' || b == '-';
    }

    private static void extractAsciiStrings(byte[] data, Set<String> out) {
        int n = data.length;
        int start = -1;
        for (int i = 0; i <= n; i++) {
            int b = i < n ? (data[i] & 0xFF) : 0;
            if (isActionChar(b)) {
                if (start < 0) start = i;
            } else {
                if (start >= 0) {
                    int len = i - start;
                    if (len >= 12 && len <= 96) {
                        String s = new String(data, start, len);
                        considerAction(s, out);
                        if (out.size() >= MAX_ACTIONS) return;
                    }
                    start = -1;
                }
            }
        }
    }

    private static void extractUtf16Strings(byte[] data, Set<String> out) {
        int n = data.length - 1;
        StringBuilder sb = new StringBuilder(96);
        for (int i = 0; i < n; i += 2) {
            int lo = data[i] & 0xFF;
            int hi = data[i + 1] & 0xFF;
            if (hi == 0 && isActionChar(lo)) {
                sb.append((char) lo);
            } else {
                if (sb.length() >= 12 && sb.length() <= 96) {
                    considerAction(sb.toString(), out);
                    if (out.size() >= MAX_ACTIONS) return;
                }
                sb.setLength(0);
            }
        }
        if (sb.length() >= 12 && sb.length() <= 96) considerAction(sb.toString(), out);
    }

    private static void considerAction(String s, Set<String> out) {
        if (s.indexOf('.') < 0 || s.startsWith(".") || s.endsWith(".")) return;
        // Evitar rutas de clases o nombres de archivo
        if (s.endsWith(".java") || s.endsWith(".class") || s.endsWith(".png") || s.endsWith(".xml")
                || s.endsWith(".so") || s.endsWith(".apk") || s.endsWith(".dex") || s.contains("..")) return;
        String low = s.toLowerCase(Locale.US);
        // Ignorar permisos y paquetes de Android estándar que no sean acciones
        if (low.contains(".permission.") || low.startsWith("java.") || low.startsWith("javax.")
                || low.startsWith("dalvik.") || low.startsWith("sun.")) return;

        boolean looksReglink = low.contains("reglink") && (
                low.contains("acc") || low.contains("sleep") || low.contains("wake")
                || low.contains("power") || low.contains("screen") || low.contains("backlight")
                || low.contains("standby") || low.contains("suspend") || low.contains("resume")
                || low.contains("boot") || low.contains("shutdown") || low.contains("home")
                || low.contains("key"));
        boolean looksPowerAction = (low.contains(".action.") || low.contains(".intent.") || low.contains("broadcast"))
                && (low.contains("acc") || low.contains("sleep") || low.contains("wake")
                || low.contains("power") || low.contains("standby") || low.contains("suspend")
                || low.contains("backlight") || low.contains("screen") || low.contains("qb_")
                || low.contains("quickboot") || low.contains("ignition"));
        if (!looksReglink && !looksPowerAction) return;
        // Excluir falsos positivos y eventos ruidosos (como systemui.SEND que se dispara 15x/seg)
        if (low.contains("accessibility") || low.contains("account") || low.contains("package")
                || low.contains("widget") || low.contains("wallpaper") || low.contains("systemui.send")
                || low.contains("camera") || low.contains("mqtt") || low.contains("tinker")
                || low.contains("hotfix") || low.contains("factory") || low.contains("debug")
                || low.contains("theme_change") || low.contains("textview")) return;
        out.add(s);
    }
}
