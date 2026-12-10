package com.stradaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Controlador universal de luces RGB / retroiluminación de los botones táctiles del radio Android
 * (Reglink k80_bsp, Autochips AC8227L, XYAuto, FYT/SYU, Topway/TS, HCT/Microntek y nodos sysfs LED).
 *
 * Descubre en segundo plano las acciones de broadcast y actividades de luces de fábrica instaladas
 * en el equipo para que encender/apagar y cambiar el color funcione en la mayor cantidad de radios.
 */
final class KeyLights {

    static final String PREF_ON = "key_led_on";
    static final String PREF_COLOR = "key_led_color";
    static final String PREF_RAINBOW = "key_led_rainbow";
    static final String PREF_BRIGHT = "key_led_bright";

    /** Paleta rápida de 12 colores vibrantes para los botones del radio. */
    static final int[] PRESETS = {
        0xFFFFFFFF, // Blanco
        0xFFFF2D2D, // Rojo
        0xFFFF6B00, // Naranja
        0xFFFFB800, // Ámbar
        0xFFFFE600, // Amarillo
        0xFF22E060, // Verde
        0xFF00E5B8, // Turquesa
        0xFF00C8FF, // Cian
        0xFF2979FF, // Azul
        0xFF536DFE, // Índigo
        0xFFA855F7, // Morado
        0xFFFF2E93  // Magenta
    };

    static final String[] PRESET_NAMES = {
        "Blanco", "Rojo", "Naranja", "Ámbar", "Amarillo", "Verde",
        "Turquesa", "Cian", "Azul", "Índigo", "Morado", "Magenta"
    };

    private static final String[] KNOWN_ACTIONS = {
        // Reglink (k80_bsp)
        "com.reglink.action.LED_COLOR", "com.reglink.action.KEY_LIGHT",
        "com.reglink.action.COLOR_LIGHT", "com.reglink.action.PANEL_LIGHT",
        "com.reglink.action.SET_LED_COLOR", "com.reglink.action.LED_SWITCH",
        "com.reglink.action.set_led_color", "com.reglink.action.led_switch",
        // Autochips / AC8227L / XYAuto / Topway / FYT / HCT
        "com.autochips.action.KEY_LIGHT", "action.atc.led.color",
        "com.xyauto.broadcast.LED_COLOR", "com.xyauto.broadcast.KEY_LIGHT",
        "com.syu.ms.action.LED_COLOR", "com.ts.MainUI.LED_COLOR",
        "com.tw.action.LED_COLOR", "com.microntek.led", "com.hct.led",
        "com.android.car.action.KEY_LIGHT"
    };

    private static final String[] RED_NODES = {
        "/sys/class/leds/red/brightness",
        "/sys/class/leds/led_r/brightness",
        "/sys/class/leds/key_r/brightness",
        "/sys/class/leds/rgb_r/brightness"
    };
    private static final String[] GREEN_NODES = {
        "/sys/class/leds/green/brightness",
        "/sys/class/leds/led_g/brightness",
        "/sys/class/leds/key_g/brightness",
        "/sys/class/leds/rgb_g/brightness"
    };
    private static final String[] BLUE_NODES = {
        "/sys/class/leds/blue/brightness",
        "/sys/class/leds/led_b/brightness",
        "/sys/class/leds/key_b/brightness",
        "/sys/class/leds/rgb_b/brightness"
    };
    private static final String[] SINGLE_NODES = {
        "/sys/class/leds/button-backlight/brightness",
        "/sys/class/leds/keyboard-backlight/brightness",
        "/sys/class/leds/key-backlight/brightness",
        "/sys/class/leds/panel-backlight/brightness"
    };

    private static final List<String> discoveredActions = Collections.synchronizedList(new ArrayList<String>());
    private static final List<String> writableSysfs = Collections.synchronizedList(new ArrayList<String>());
    private static volatile ComponentName nativeLightActivity;
    private static volatile boolean scanned;
    private static volatile String lastApplySummary = "sin aplicar aún";

    // ── Puente nativo Reglink (k80_bsp: com.reglink.services + com.reglink.ambientlight) ──
    private static volatile ClassLoader reglinkCl;
    private static volatile Object reglinkDroidProxy;
    private static final List<Object> reglinkSubProxies = Collections.synchronizedList(new ArrayList<Object>());
    private static final List<String> reglinkDiagLines = Collections.synchronizedList(new ArrayList<String>());
    private static volatile boolean reglinkBound, reglinkConnecting;
    private static volatile String reglinkStatus = "no iniciado";
    private static volatile int pendingRgb24 = -1, pendingBr = 255;
    private static volatile boolean pendingOn, pendingRainbow, hasPendingReglink;
    private static volatile Context reglinkCtx;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean rainbowRunning;
    private static float rainbowHue;
    private static Context rainbowCtx;
    private static SharedPreferences rainbowPrefs;
    private static Runnable rainbowUiCb;

    private KeyLights() { }

    static boolean isOn(SharedPreferences p) {
        return p == null || p.getBoolean(PREF_ON, true);
    }

    static int getColor(SharedPreferences p) {
        return p != null ? p.getInt(PREF_COLOR, 0xFFFFFFFF) : 0xFFFFFFFF;
    }

    static boolean isRainbow(SharedPreferences p) {
        return p != null && p.getBoolean(PREF_RAINBOW, false);
    }

    static int getBrightness(SharedPreferences p) {
        return p != null ? Math.max(15, Math.min(255, p.getInt(PREF_BRIGHT, 255))) : 255;
    }

    static ComponentName nativeActivity() {
        return nativeLightActivity;
    }

    static void initAsync(final Context ctx) {
        if (ctx == null || scanned) return;
        scanned = true;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                discover(app);
                initReglinkBridge(app);
            }
        }, "StradaKeyLedScan").start();
    }

    private static void regLog(String m) {
        synchronized (reglinkDiagLines) {
            reglinkDiagLines.add(m);
            while (reglinkDiagLines.size() > 35) reglinkDiagLines.remove(0);
        }
    }

    /** Conecta con com.reglink.services (IDroidService -> IHardwareService.setAmbientLightColor) cargando los proxies AIDL exactos del firmware. */
    private static void initReglinkBridge(final Context app) {
        if (app == null) return;
        reglinkCtx = app;
        if (reglinkDroidProxy != null || reglinkConnecting) return;

        // 1. Cargar ClassLoader con las clases AIDL reales desde com.reglink.ambientlight (o com.reglink.services)
        if (reglinkCl == null) {
            String apkPath = null;
            PackageManager pm = app.getPackageManager();
            for (String p : new String[]{"com.reglink.ambientlight", "com.reglink.services"}) {
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                    if (ai != null && ai.sourceDir != null && new File(ai.sourceDir).canRead()) {
                        apkPath = ai.sourceDir;
                        break;
                    }
                } catch (Throwable ignored) { }
            }
            if (apkPath == null) {
                reglinkStatus = "sin paquete Reglink";
                return;
            }
            try {
                reglinkCl = new dalvik.system.PathClassLoader(apkPath, KeyLights.class.getClassLoader());
                regLog("ClassLoader OK: " + apkPath);
            } catch (Throwable e) {
                reglinkStatus = "PathClassLoader err: " + e.getClass().getSimpleName();
                regLog(reglinkStatus);
                return;
            }
        }

        // 2. Intentar primero via android.os.ServiceManager (getReglinkNativeService)
        if (tryConnectViaServiceManager()) {
            return;
        }

        // 3. Enlazar por bindService a com.reglink.action.DroidCarService en com.reglink.services
        reglinkConnecting = true;
        reglinkStatus = "conectando a DroidCarService…";
        final ServiceConnection conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, final IBinder service) {
                reglinkConnecting = false;
                reglinkBound = true;
                regLog("bindService OK: " + (name != null ? name.flattenToShortString() : "null"));
                new Thread(new Runnable() {
                    public void run() {
                        attachReglinkRootBinder(service);
                    }
                }, "StradaReglinkBind").start();
            }
            public void onServiceDisconnected(ComponentName name) {
                reglinkBound = false;
                reglinkDroidProxy = null;
                reglinkSubProxies.clear();
                reglinkStatus = "desconectado";
            }
        };

        boolean ok = false;
        try {
            Intent i = new Intent("com.reglink.action.DroidCarService");
            i.setPackage("com.reglink.services");
            ok = app.bindService(i, conn, Context.BIND_AUTO_CREATE);
            regLog("bind DroidCarService=" + ok);
        } catch (Throwable e) {
            regLog("bind DroidCarService err: " + e.getClass().getSimpleName());
        }
        if (!ok) {
            // Probar también los servicios declarados de com.reglink.services
            try {
                PackageInfo pi = app.getPackageManager().getPackageInfo("com.reglink.services", PackageManager.GET_SERVICES);
                if (pi != null && pi.services != null) {
                    for (ServiceInfo si : pi.services) {
                        if (si == null || !si.exported) continue;
                        String sn = si.name.toLowerCase(Locale.US);
                        if (sn.contains("droid") || sn.contains("car") || sn.contains("hardware") || sn.contains("main")) {
                            try {
                                Intent i2 = new Intent();
                                i2.setComponent(new ComponentName("com.reglink.services", si.name));
                                ok = app.bindService(i2, conn, Context.BIND_AUTO_CREATE);
                                regLog("bind " + si.name + "=" + ok);
                                if (ok) break;
                            } catch (Throwable ignored) { }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        if (!ok) {
            reglinkConnecting = false;
            reglinkStatus = "bindService no aceptado";
        }
    }

    private static boolean tryConnectViaServiceManager() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getSvc = sm.getMethod("getService", String.class);
            Set<String> cands = new LinkedHashSet<String>();
            cands.add("reglink");
            cands.add("reglink.droid");
            cands.add("DroidService");
            cands.add("droid_service");
            cands.add("reglink_service");
            cands.add("com.reglink.services");
            try {
                Method listSvc = sm.getMethod("listServices");
                String[] all = (String[]) listSvc.invoke(null);
                if (all != null) {
                    for (String s : all) {
                        if (s == null) continue;
                        String l = s.toLowerCase(Locale.US);
                        if (l.contains("reglink") || l.contains("droid") || l.contains("ambient") || l.contains("mcu")) {
                            cands.add(s);
                        }
                    }
                }
            } catch (Throwable ignored) { }
            for (String name : cands) {
                try {
                    Object b = getSvc.invoke(null, name);
                    if (b instanceof IBinder) {
                        regLog("ServiceManager hit: " + name);
                        attachReglinkRootBinder((IBinder) b);
                        if (reglinkDroidProxy != null || !reglinkSubProxies.isEmpty()) return true;
                    }
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static Object wrapBinderWithStub(IBinder b, String fallbackInterface) {
        if (b == null || reglinkCl == null) return null;
        String desc = null;
        try { desc = b.getInterfaceDescriptor(); } catch (Throwable ignored) { }
        if (desc == null || desc.length() == 0) desc = fallbackInterface;
        if (desc == null) return null;
        try {
            Class<?> stub = Class.forName(desc + "$Stub", true, reglinkCl);
            Method asIf = stub.getMethod("asInterface", IBinder.class);
            Object proxy = asIf.invoke(null, b);
            regLog("Proxy OK: " + desc);
            return proxy;
        } catch (Throwable e) {
            regLog("Proxy err (" + desc + "): " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static void attachReglinkRootBinder(IBinder rootBinder) {
        if (rootBinder == null) return;
        reglinkSubProxies.clear();
        Object rootProxy = wrapBinderWithStub(rootBinder, "com.reglink.services.IDroidService");
        if (rootProxy == null) {
            reglinkStatus = "sin proxy IDroidService";
            return;
        }
        reglinkDroidProxy = rootProxy;

        // Descubrir sub-servicios desde IDroidService (ej. getService("Hardware"), getHardwareService(), getCarService())
        Set<IBinder> seenBinders = new LinkedHashSet<IBinder>();
        try {
            Method[] ms = rootProxy.getClass().getMethods();
            StringBuilder mList = new StringBuilder();
            for (Method m : ms) {
                String mn = m.getName();
                if (mn.equals("asBinder") || mn.equals("equals") || mn.equals("hashCode")
                        || mn.equals("toString") || mn.equals("getClass") || mn.equals("notify")
                        || mn.equals("notifyAll") || mn.equals("wait")) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (mList.length() < 260) {
                    if (mList.length() > 0) mList.append(", ");
                    mList.append(mn).append('(').append(pt.length).append(')');
                }
                if (pt.length == 0 && (mn.toLowerCase(Locale.US).contains("hardware")
                        || mn.toLowerCase(Locale.US).contains("car")
                        || mn.toLowerCase(Locale.US).contains("key")
                        || mn.toLowerCase(Locale.US).contains("ambient")
                        || mn.toLowerCase(Locale.US).contains("light")
                        || mn.toLowerCase(Locale.US).contains("lamp"))) {
                    try {
                        Object res = m.invoke(rootProxy);
                        collectSubProxy(res, seenBinders);
                    } catch (Throwable ignored) { }
                } else if (pt.length == 1 && pt[0] == String.class
                        && (mn.toLowerCase(Locale.US).contains("service") || mn.equals("get"))) {
                    String[] svcNames = {
                        "Hardware", "hardware", "HardwareService", "IHardwareService", "com.reglink.services.IHardwareService",
                        "Car", "car", "CarService", "ICarService", "com.reglink.services.ICarService",
                        "Key", "key", "KeyService", "IKeyService",
                        "AmbientLight", "ambientlight", "Lamp", "lamp", "LED", "led"
                    };
                    for (String sn : svcNames) {
                        try {
                            Object res = m.invoke(rootProxy, sn);
                            if (res != null) {
                                regLog(mn + "(\"" + sn + "\") -> " + res.getClass().getSimpleName());
                                collectSubProxy(res, seenBinders);
                            }
                        } catch (Throwable ignored) { }
                    }
                }
            }
            if (mList.length() > 0) regLog("IDroid methods: " + mList);
        } catch (Throwable ignored) { }

        // Registrar las firmas exactas de los métodos de luces encontrados en los proxies
        List<Object> targets = new ArrayList<Object>();
        targets.add(rootProxy);
        synchronized (reglinkSubProxies) { targets.addAll(reglinkSubProxies); }
        int foundLedMethods = 0;
        for (Object p : targets) {
            for (Method m : p.getClass().getMethods()) {
                String l = m.getName().toLowerCase(Locale.US);
                if (l.contains("ambient") || l.contains("lamp") || l.contains("led") || l.contains("keylight") || l.contains("backlight")) {
                    foundLedMethods++;
                    regLog("LED method: " + p.getClass().getSimpleName() + "." + m.getName() + Arrays.toString(m.getParameterTypes()));
                }
            }
        }
        reglinkStatus = "CONECTADO ✓ (sub=" + reglinkSubProxies.size() + ", ledMethods=" + foundLedMethods + ")";

        if (hasPendingReglink) {
            hasPendingReglink = false;
            invokeReglinkLed(pendingOn, pendingRgb24, pendingBr, pendingRainbow);
        }
    }

    private static void collectSubProxy(Object res, Set<IBinder> seen) {
        if (res == null) return;
        if (res instanceof IBinder) {
            IBinder b = (IBinder) res;
            if (!seen.add(b)) return;
            Object p = wrapBinderWithStub(b, null);
            if (p != null) reglinkSubProxies.add(p);
        } else {
            // Ya es un proxy AIDL directamente (ej. getHardwareService() devuelve IHardwareService)
            try {
                Method ab = res.getClass().getMethod("asBinder");
                Object b = ab.invoke(res);
                if (b instanceof IBinder && !seen.add((IBinder) b)) return;
            } catch (Throwable ignored) { }
            reglinkSubProxies.add(res);
        }
    }

    private static int invokeReglinkLed(boolean on, int rgb24, int br, boolean rainbow) {
        if (reglinkDroidProxy == null && reglinkSubProxies.isEmpty()) {
            pendingOn = on;
            pendingRgb24 = rgb24;
            pendingBr = br;
            pendingRainbow = rainbow;
            hasPendingReglink = true;
            if (reglinkCtx != null && !reglinkConnecting) initReglinkBridge(reglinkCtx);
            return 0;
        }
        int r = (rgb24 >> 16) & 0xFF;
        int g = (rgb24 >> 8) & 0xFF;
        int b = rgb24 & 0xFF;
        int argb = on ? (0xFF000000 | rgb24) : 0;
        int called = 0;

        List<Object> targets = new ArrayList<Object>();
        synchronized (reglinkSubProxies) { targets.addAll(reglinkSubProxies); }
        if (reglinkDroidProxy != null) targets.add(reglinkDroidProxy);

        for (Object p : targets) {
            for (Method m : p.getClass().getMethods()) {
                String mn = m.getName();
                String ml = mn.toLowerCase(Locale.US);
                boolean isColorMethod = mn.equals("setAmbientLightColor")
                        || (ml.startsWith("set") && (ml.contains("ambient") || ml.contains("keylamp")
                            || ml.contains("lampcolor") || ml.contains("ledcolor") || ml.contains("keylight")));
                if (!isColorMethod) continue;
                Class<?>[] pt = m.getParameterTypes();
                try {
                    if (pt.length == 1 && pt[0] == int.class) {
                        // setAmbientLightColor(int color)
                        m.invoke(p, argb);
                        called++;
                        regLog("CALL " + mn + "(0x" + Integer.toHexString(argb) + ") OK");
                    } else if (pt.length == 3 && pt[0] == int.class && pt[1] == int.class && pt[2] == int.class) {
                        // setAmbientLightColor(int r, int g, int b)
                        m.invoke(p, r, g, b);
                        called++;
                        regLog("CALL " + mn + "(" + r + "," + g + "," + b + ") OK");
                    } else if (pt.length == 4 && pt[0] == int.class && pt[1] == int.class && pt[2] == int.class && pt[3] == int.class) {
                        // setAmbientLightColor(int mode/alpha, int r, int g, int b)
                        m.invoke(p, on ? br : 0, r, g, b);
                        called++;
                        regLog("CALL " + mn + "(" + (on ? br : 0) + "," + r + "," + g + "," + b + ") OK");
                    } else if (pt.length == 2 && pt[0] == int.class && pt[1] == int.class) {
                        m.invoke(p, on ? (rainbow ? 2 : 1) : 0, argb);
                        called++;
                        regLog("CALL " + mn + "(mode,0x" + Integer.toHexString(argb) + ") OK");
                    } else if (pt.length == 1 && pt[0] == boolean.class) {
                        if (ml.contains("enable") || ml.contains("switch") || ml.contains("on") || ml.contains("lamp")) {
                            m.invoke(p, on);
                            called++;
                            regLog("CALL " + mn + "(" + on + ") OK");
                        }
                    } else if (pt.length == 2 && pt[0] == boolean.class && pt[1] == int.class) {
                        m.invoke(p, on, argb);
                        called++;
                        regLog("CALL " + mn + "(" + on + ",0x" + Integer.toHexString(argb) + ") OK");
                    }
                } catch (Throwable e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    regLog("CALL " + mn + " ERR: " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                }
            }
        }
        return called;
    }

    private static void discover(Context app) {
        try {
            writableSysfs.clear();
            for (String[] grp : new String[][]{RED_NODES, GREEN_NODES, BLUE_NODES, SINGLE_NODES}) {
                for (String path : grp) {
                    File f = new File(path);
                    if (f.exists() && f.canWrite()) writableSysfs.add(path);
                }
            }
        } catch (Throwable ignored) { }

        Set<String> acts = new LinkedHashSet<String>();
        ComponentName foundAct = null;
        try {
            PackageManager pm = app.getPackageManager();
            List<ApplicationInfo> all = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : all) {
                String pn = ai.packageName;
                if (pn == null) continue;
                String pl = pn.toLowerCase(Locale.US);
                boolean isOem = pl.startsWith("com.reglink") || pl.startsWith("com.autochips")
                        || pl.startsWith("com.xyauto") || pl.startsWith("com.ts.")
                        || pl.startsWith("com.syu.") || pl.startsWith("com.tw.")
                        || pl.startsWith("com.hct.") || pl.startsWith("com.atc.")
                        || pl.startsWith("com.forfan.") || pl.startsWith("com.qf.")
                        || pl.startsWith("com.nwd.") || pl.contains("colorlight")
                        || pl.contains("ambientlight")
                        || pl.contains("keylight") || pl.contains("lamp") || pl.contains("panelled");
                if (!isOem) continue;

                // Buscar actividad nativa de control de luces de botones
                if (foundAct == null) {
                    if ("com.reglink.ambientlight".equals(pn)) {
                        foundAct = new ComponentName(pn, "com.reglink.ambientlight.MainActivity");
                    }
                    try {
                        PackageInfo pi = pm.getPackageInfo(pn, PackageManager.GET_ACTIVITIES);
                        if (foundAct == null && pi != null && pi.activities != null) {
                            for (ActivityInfo ac : pi.activities) {
                                if (ac == null || !ac.exported) continue;
                                String an = (ac.name != null ? ac.name : "").toLowerCase(Locale.US);
                                if (an.contains("colorlight") || an.contains("ambientlight") || an.contains("keylight") || an.contains("keyled")
                                        || an.contains("panelled") || an.contains("ledlight") || an.contains("rgblight")
                                        || an.contains("colorlamp") || an.contains("buttonlight") || an.contains("colorful")) {
                                    foundAct = new ComponentName(pn, ac.name);
                                    break;
                                }
                            }
                        }
                    } catch (Throwable ignored) { }
                    if (foundAct == null && (pl.contains("colorlight") || pl.contains("ambientlight") || pl.contains("keylight")
                            || pl.contains("keyled") || pl.contains("colorlamp") || pl.contains("panelled"))) {
                        Intent li = pm.getLaunchIntentForPackage(pn);
                        if (li != null && li.getComponent() != null) foundAct = li.getComponent();
                    }
                }

                // Escanear strings de broadcast LED/Lamp dentro del APK del fabricante
                if (ai.sourceDir != null && acts.size() < 40) {
                    scanApkForLedActions(new File(ai.sourceDir), acts);
                }
            }
        } catch (Throwable ignored) { }

        nativeLightActivity = foundAct;
        synchronized (discoveredActions) {
            discoveredActions.clear();
            discoveredActions.addAll(acts);
        }
    }

    private static void scanApkForLedActions(File apk, Set<String> out) {
        if (!apk.isFile() || !apk.canRead()) return;
        ZipFile zf = null;
        try {
            zf = new ZipFile(apk);
            for (String entry : new String[]{"AndroidManifest.xml", "classes.dex"}) {
                ZipEntry ze = zf.getEntry(entry);
                if (ze == null || ze.getSize() <= 0 || ze.getSize() > 5 * 1024 * 1024) continue;
                InputStream in = null;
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
                                if (looksLikeLedAction(s)) {
                                    out.add(s);
                                    if (out.size() >= 40) return;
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

    private static boolean looksLikeLedAction(String s) {
        if (s.indexOf('.') <= 0 || s.startsWith(".") || s.endsWith(".")) return false;
        String l = s.toLowerCase(Locale.US);
        if (l.contains(".permission.") || l.endsWith(".java") || l.endsWith(".class") || l.endsWith(".png")
                || l.endsWith(".xml") || l.endsWith(".so") || l.startsWith("java.") || l.startsWith("android.view.")) return false;
        boolean hasPrefix = l.contains(".action.") || l.contains(".intent.") || l.contains("broadcast")
                || l.contains("reglink") || l.contains("autochips") || l.contains("xyauto")
                || l.contains("syu") || l.contains("microntek") || l.contains("hct");
        if (!hasPrefix) return false;
        return l.contains("led") || l.contains("key_light") || l.contains("keylight")
                || l.contains("color_light") || l.contains("colorlight") || l.contains("lamp")
                || l.contains("panel_light") || l.contains("button_light") || l.contains("rgb");
    }

    /** Aplica el estado actual (encendido/apagado, color RGB, brillo y modo arcoíris) al hardware en segundo plano. */
    static void apply(final Context ctx, final SharedPreferences prefs, final boolean on, final int color,
                      final int brightness, final boolean rainbow) {
        if (ctx == null) return;
        final int br = Math.max(15, Math.min(255, brightness));
        if (prefs != null) {
            prefs.edit()
                    .putBoolean(PREF_ON, on)
                    .putInt(PREF_COLOR, color | 0xFF000000)
                    .putInt(PREF_BRIGHT, br)
                    .putBoolean(PREF_RAINBOW, rainbow)
                    .apply();
        }
        final Context app = ctx.getApplicationContext();
        final float k = on ? (br / 255f) : 0f;
        final int r = Math.round(Color.red(color) * k);
        final int g = Math.round(Color.green(color) * k);
        final int b = Math.round(Color.blue(color) * k);
        final int rgb24 = (r << 16) | (g << 8) | b;

        new Thread(new Runnable() {
            public void run() {
                int regOk = invokeReglinkLed(on, rgb24, br, rainbow);
                int sysfsOk = 0;
                int settingsOk = 0;
                int bcOk = 0;

                // 1. Nodos sysfs LED directos (si el kernel los expone con escritura)
                sysfsOk += writeFirst(RED_NODES, r);
                sysfsOk += writeFirst(GREEN_NODES, g);
                sysfsOk += writeFirst(BLUE_NODES, b);
                sysfsOk += writeFirst(SINGLE_NODES, on ? br : 0);

                // 2. Settings.System (cuando el sistema permite escritura)
                try {
                    boolean canWrite = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(app);
                    if (canWrite) {
                        android.content.ContentResolver cr = app.getContentResolver();
                        putSysInt(cr, "key_light_on", on ? 1 : 0);
                        putSysInt(cr, "key_led_on", on ? 1 : 0);
                        putSysInt(cr, "led_switch", on ? 1 : 0);
                        putSysInt(cr, "color_led_switch", on ? 1 : 0);
                        putSysInt(cr, "led_color", rgb24);
                        putSysInt(cr, "color_led", rgb24);
                        putSysInt(cr, "key_light_color", rgb24);
                        putSysInt(cr, "panel_led_color", rgb24);
                        putSysInt(cr, "lamp_color", rgb24);
                        putSysInt(cr, "led_r", r);
                        putSysInt(cr, "led_g", g);
                        putSysInt(cr, "led_b", b);
                        putSysInt(cr, "color_led_r", r);
                        putSysInt(cr, "color_led_g", g);
                        putSysInt(cr, "color_led_b", b);
                        putSysInt(cr, "led_auto", rainbow ? 1 : 0);
                        putSysInt(cr, "color_led_auto", rainbow ? 1 : 0);
                        settingsOk = 1;
                    }
                } catch (Throwable ignored) { }

                // 3. Broadcasts OEM estándar + descubiertos dinámicamente en el firmware
                Set<String> allActs = new LinkedHashSet<String>();
                Collections.addAll(allActs, KNOWN_ACTIONS);
                synchronized (discoveredActions) {
                    allActs.addAll(discoveredActions);
                }
                for (String act : allActs) {
                    try {
                        Intent i = new Intent(act);
                        i.putExtra("on", on);
                        i.putExtra("enable", on);
                        i.putExtra("switch", on ? 1 : 0);
                        i.putExtra("state", on ? 1 : 0);
                        i.putExtra("color", rgb24);
                        i.putExtra("rgb", rgb24);
                        i.putExtra("argb", on ? (0xFF000000 | rgb24) : 0);
                        i.putExtra("r", r);
                        i.putExtra("g", g);
                        i.putExtra("b", b);
                        i.putExtra("red", r);
                        i.putExtra("green", g);
                        i.putExtra("blue", b);
                        i.putExtra("brightness", on ? br : 0);
                        i.putExtra("auto", rainbow);
                        i.putExtra("rainbow", rainbow);
                        i.putExtra("mode", !on ? 0 : (rainbow ? 2 : 1));
                        app.sendBroadcast(i);
                        bcOk++;
                    } catch (Throwable ignored) { }
                }

                lastApplySummary = (on ? String.format(Locale.US, "ON #%06X (R:%d G:%d B:%d)", rgb24, r, g, b) : "OFF")
                        + " · reglink=" + regOk + " · sysfs=" + sysfsOk + " · sys=" + settingsOk + " · bc=" + bcOk;
            }
        }, "StradaKeyLedApply").start();
    }

    private static void putSysInt(android.content.ContentResolver cr, String k, int v) {
        try { Settings.System.putInt(cr, k, v); } catch (Throwable ignored) { }
    }

    private static int writeFirst(String[] paths, int val) {
        for (String p : paths) {
            File f = new File(p);
            if (!f.exists() || !f.canWrite()) continue;
            FileOutputStream fos = null;
            try {
                fos = new FileOutputStream(f);
                fos.write(String.valueOf(val).getBytes("UTF-8"));
                fos.flush();
                return 1;
            } catch (Throwable ignored) {
            } finally {
                try { if (fos != null) fos.close(); } catch (Throwable ignored) { }
            }
        }
        return 0;
    }

    static boolean openNativeLightApp(Context ctx) {
        ComponentName cn = nativeLightActivity;
        if (cn == null || ctx == null) return false;
        try {
            Intent i = new Intent();
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Inicia o detiene el ciclo suave de colores (arcoíris) cuando está activado. */
    static void syncRainbow(Context ctx, SharedPreferences prefs, Runnable onTickUi) {
        rainbowCtx = ctx != null ? ctx.getApplicationContext() : null;
        rainbowPrefs = prefs;
        rainbowUiCb = onTickUi;
        boolean want = prefs != null && isOn(prefs) && isRainbow(prefs);
        UI.removeCallbacks(rainbowTick);
        rainbowRunning = want;
        if (want) UI.postDelayed(rainbowTick, 900);
    }

    static void stopRainbow() {
        rainbowRunning = false;
        UI.removeCallbacks(rainbowTick);
    }

    private static final Runnable rainbowTick = new Runnable() {
        public void run() {
            if (!rainbowRunning || rainbowCtx == null || rainbowPrefs == null) return;
            if (!isOn(rainbowPrefs) || !isRainbow(rainbowPrefs)) {
                rainbowRunning = false;
                return;
            }
            rainbowHue = (rainbowHue + 18f) % 360f;
            int col = Color.HSVToColor(new float[]{rainbowHue, 1f, 1f});
            apply(rainbowCtx, rainbowPrefs, true, col, getBrightness(rainbowPrefs), true);
            if (rainbowUiCb != null) {
                try { rainbowUiCb.run(); } catch (Throwable ignored) { }
            }
            UI.postDelayed(this, 900);
        }
    };

    static String diagReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("Último comando: ").append(lastApplySummary);
        sb.append("\nPuente Reglink AIDL: ").append(reglinkStatus);
        synchronized (reglinkDiagLines) {
            if (!reglinkDiagLines.isEmpty()) {
                sb.append("\nTraza Reglink:");
                for (String ln : reglinkDiagLines) sb.append("\n  · ").append(ln);
            }
        }
        boolean canWrite = Build.VERSION.SDK_INT < 23 || (ctx != null && Settings.System.canWrite(ctx));
        sb.append("\nPermiso WRITE_SETTINGS: ").append(canWrite ? "SÍ ✓" : "no (se usa broadcast OEM)");
        sb.append("\nNodos sysfs LED escribibles: ").append(writableSysfs.isEmpty() ? "ninguno" : writableSysfs.toString());
        sb.append("\nApp nativa de luces detectada: ").append(nativeLightActivity != null ? nativeLightActivity.flattenToShortString() : "ninguna");
        synchronized (discoveredActions) {
            sb.append("\nBroadcasts LED descubiertos en el equipo (").append(discoveredActions.size()).append("): ");
            if (discoveredActions.isEmpty()) sb.append("ninguno");
            else {
                int lim = Math.min(12, discoveredActions.size());
                for (int i = 0; i < lim; i++) sb.append("\n  · ").append(discoveredActions.get(i));
            }
        }
        return sb.toString();
    }

    // ───────────────────────── Diagnóstico avanzado: Inspección de app funcional + Diff en vivo ─────────────────────────

    interface ReportCallback {
        void onReport(String title, String report, String savedPath);
    }

    private static class Snapshot {
        final Map<String, String> sys = new LinkedHashMap<String, String>();
        final Map<String, String> glob = new LinkedHashMap<String, String>();
        final Map<String, String> sec = new LinkedHashMap<String, String>();
        final Map<String, String> leds = new LinkedHashMap<String, String>();
        final Map<String, String> props = new LinkedHashMap<String, String>();
        final long at = System.currentTimeMillis();
    }

    private static volatile Snapshot beforeSnap;

    static boolean hasBeforeSnapshot() {
        return beforeSnap != null;
    }

    static void captureBeforeAsync(final Context ctx, final ReportCallback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final Snapshot sn = takeSnapshot(app);
                beforeSnap = sn;
                final String msg = "Estado ANTES capturado correctamente:\n"
                        + "· Settings.System: " + sn.sys.size() + " claves\n"
                        + "· Settings.Global: " + sn.glob.size() + " claves\n"
                        + "· Settings.Secure: " + sn.sec.size() + " claves\n"
                        + "· Nodos /sys/class/leds: " + sn.leds.size() + " archivos\n"
                        + "· Propiedades getprop: " + sn.props.size() + "\n\n"
                        + "PASO SIGUIENTE:\n"
                        + "1. Abre la app del radio que SÍ cambia el color de los botones.\n"
                        + "2. Cambia el color (por ejemplo, de Rojo a Azul) o apaga/enciende las luces.\n"
                        + "3. Vuelve aquí y toca «2. Capturar DESPUÉS y comparar».";
                UI.post(new Runnable() {
                    public void run() { cb.onReport("Estado ANTES guardado", msg, null); }
                });
            }
        }, "StradaLedSnapBefore").start();
    }

    static void captureAfterAndDiffAsync(final Context ctx, final ReportCallback cb) {
        if (ctx == null || cb == null) return;
        final Snapshot bef = beforeSnap;
        if (bef == null) {
            UI.post(new Runnable() {
                public void run() {
                    cb.onReport("Falta captura ANTES", "Primero toca «1. Capturar estado ANTES», luego cambia el color en la app que sí funciona y vuelve aquí.", null);
                }
            });
            return;
        }
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                Snapshot aft = takeSnapshot(app);
                StringBuilder sb = new StringBuilder();
                sb.append("=== DIFF DE LUCES DE BOTONES (ANTES vs DESPUÉS) ===\n");
                sb.append("Dispositivo: ").append(Build.MANUFACTURER).append(" / ").append(Build.MODEL)
                  .append(" (").append(Build.DEVICE).append(", Android ").append(Build.VERSION.RELEASE).append(")\n\n");

                int total = 0;
                total += appendDiff(sb, "Settings.System", bef.sys, aft.sys);
                total += appendDiff(sb, "Settings.Global", bef.glob, aft.glob);
                total += appendDiff(sb, "Settings.Secure", bef.sec, aft.sec);
                total += appendDiff(sb, "Sysfs /sys/class/leds", bef.leds, aft.leds);
                total += appendDiff(sb, "Propiedades (getprop)", bef.props, aft.props);

                if (total == 0) {
                    sb.append("No se detectaron cambios en Settings, /sys/class/leds ni getprop.\n")
                      .append("Esto indica que la app usa un Servicio/AIDL o Broadcast interno del MCU.\n")
                      .append("Usa «Inspeccionar app que sí cambia las luces» para extraer el método exacto de esa app.\n");
                } else {
                    sb.append("\nTotal de cambios detectados: ").append(total).append("\n");
                }
                final String saved = saveDiagFile(app, "led_diff.txt", sb.toString());
                if (saved != null) sb.append("\nGuardado en: ").append(saved);
                final String rep = sb.toString();
                UI.post(new Runnable() {
                    public void run() { cb.onReport("Comparación ANTES / DESPUÉS", rep, saved); }
                });
            }
        }, "StradaLedSnapAfter").start();
    }

    private static Snapshot takeSnapshot(Context app) {
        Snapshot sn = new Snapshot();
        readSettingsTable(app, Settings.System.CONTENT_URI, sn.sys);
        if (Build.VERSION.SDK_INT >= 17) readSettingsTable(app, Settings.Global.CONTENT_URI, sn.glob);
        readSettingsTable(app, Settings.Secure.CONTENT_URI, sn.sec);
        readLedSysfs(sn.leds);
        readGetprop(sn.props);
        return sn;
    }

    private static void readSettingsTable(Context app, Uri uri, Map<String, String> out) {
        Cursor c = null;
        try {
            c = app.getContentResolver().query(uri, new String[]{"name", "value"}, null, null, null);
            if (c != null) {
                while (c.moveToNext()) {
                    String k = c.getString(0);
                    String v = c.getString(1);
                    if (k != null) out.put(k, v != null ? v : "");
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (c != null) c.close(); } catch (Throwable ignored) { }
        }
    }

    private static void readLedSysfs(Map<String, String> out) {
        try {
            File root = new File("/sys/class/leds");
            File[] dirs = root.listFiles();
            if (dirs == null) return;
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                File[] files = d.listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (!f.isFile() || !f.canRead()) continue;
                    String fn = f.getName();
                    if ("uevent".equals(fn) || "trigger".equals(fn)) continue;
                    if (f.length() > 256) continue;
                    String val = readTinyFile(f);
                    if (val != null) out.put(f.getAbsolutePath(), val);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static String readTinyFile(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[128];
            int n = in.read(buf);
            if (n <= 0) return "";
            return new String(buf, 0, n, "UTF-8").trim();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    private static void readGetprop(Map<String, String> out) {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec("getprop");
            br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                int c = line.indexOf("]: [");
                if (line.startsWith("[") && c > 1 && line.endsWith("]")) {
                    String k = line.substring(1, c);
                    String v = line.substring(c + 4, line.length() - 1);
                    out.put(k, v);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (br != null) br.close(); } catch (Throwable ignored) { }
            try { if (p != null) p.destroy(); } catch (Throwable ignored) { }
        }
    }

    private static int appendDiff(StringBuilder sb, String title, Map<String, String> a, Map<String, String> b) {
        List<String> lines = new ArrayList<String>();
        for (Map.Entry<String, String> e : b.entrySet()) {
            String k = e.getKey();
            String nv = e.getValue();
            String ov = a.get(k);
            // Ignorar relojes / contadores de tiempo ruidosos
            String kl = k.toLowerCase(Locale.US);
            if (kl.contains("uptime") || kl.contains("boot_time") || kl.contains("screen_off_timeout")
                    || kl.contains("last_time") || kl.contains("timestamp")) continue;
            if (ov == null) {
                lines.add("  + " + k + " = " + nv);
            } else if (!ov.equals(nv)) {
                lines.add("  * " + k + ": " + ov + "  →  " + nv);
            }
        }
        for (Map.Entry<String, String> e : a.entrySet()) {
            if (!b.containsKey(e.getKey())) {
                lines.add("  - " + e.getKey() + " (era: " + e.getValue() + ")");
            }
        }
        if (lines.isEmpty()) return 0;
        sb.append("[").append(title).append("] (").append(lines.size()).append("):\n");
        int lim = Math.min(60, lines.size());
        for (int i = 0; i < lim; i++) sb.append(lines.get(i)).append('\n');
        sb.append('\n');
        return lines.size();
    }

    /** Inspecciona a fondo la app elegida por el usuario (APK + DEX + VDEX/ODEX + Manifest + Servicios/AIDL). */
    static void inspectAppAsync(final Context ctx, final String pkg, final ReportCallback cb) {
        if (ctx == null || pkg == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append("=== INSPECCIÓN DE APP DE LUCES DEL RADIO ===\n");
                sb.append("Paquete: ").append(pkg).append('\n');
                sb.append("Dispositivo: ").append(Build.MANUFACTURER).append(" / ").append(Build.MODEL)
                  .append(" (").append(Build.DEVICE).append(", Android ").append(Build.VERSION.RELEASE).append(")\n");

                Set<String> actions = new LinkedHashSet<String>();
                Set<String> aidls = new LinkedHashSet<String>();
                Set<String> paths = new LinkedHashSet<String>();
                Set<String> keys = new LinkedHashSet<String>();
                Set<String> methods = new LinkedHashSet<String>();

                try {
                    PackageManager pm = app.getPackageManager();
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    sb.append("Nombre: ").append(pm.getApplicationLabel(ai)).append('\n');
                    sb.append("APK: ").append(ai.sourceDir).append('\n');

                    PackageInfo pi = pm.getPackageInfo(pkg,
                            PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                            | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS);
                    if (pi != null) {
                        appendMatchingComponents(sb, "Actividades LED/Color", pi.activities);
                        appendMatchingComponents(sb, "Servicios", pi.services);
                        appendMatchingComponents(sb, "Receivers", pi.receivers);
                        appendProviders(sb, pi.providers);
                    }

                    if (ai.sourceDir != null) {
                        File apk = new File(ai.sourceDir);
                        deepScanApk(apk, actions, aidls, paths, keys, methods);
                        // Escanear también .vdex / .odex hermanos (Android 8.1 Oreo!)
                        File parent = apk.getParentFile();
                        if (parent != null) {
                            String base = apk.getName();
                            if (base.endsWith(".apk")) base = base.substring(0, base.length() - 4);
                            File[] dirs = { new File(parent, "oat/arm"), new File(parent, "oat/arm64"), parent };
                            for (File d : dirs) {
                                if (!d.isDirectory()) continue;
                                for (String ext : new String[]{".vdex", ".odex"}) {
                                    File f = new File(d, base + ext);
                                    if (f.isFile() && f.canRead() && f.length() > 0 && f.length() <= 10 * 1024 * 1024) {
                                        deepScanRawFile(f, actions, aidls, paths, keys, methods);
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable e) {
                    sb.append("Error leyendo paquete: ").append(e).append('\n');
                }

                appendSet(sb, "Acciones / Broadcasts detectados", actions, 50);
                appendSet(sb, "Servicios / Interfaces AIDL / MCU", aidls, 40);
                appendSet(sb, "Rutas /sys /dev /proc", paths, 35);
                appendSet(sb, "Claves Settings / Props LED", keys, 45);
                appendSet(sb, "Métodos / Comandos LED/RGB", methods, 50);

                // También listar los /sys/class/leds disponibles en este radio
                Map<String, String> curLeds = new LinkedHashMap<String, String>();
                readLedSysfs(curLeds);
                sb.append("\n[Nodos /sys/class/leds actuales] (").append(curLeds.size()).append("):\n");
                if (curLeds.isEmpty()) sb.append("  (ninguno legible)\n");
                else {
                    int n = 0;
                    for (Map.Entry<String, String> e : curLeds.entrySet()) {
                        sb.append("  · ").append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
                        if (++n >= 25) break;
                    }
                }

                String safeName = pkg.replaceAll("[^a-zA-Z0-9._-]", "_");
                final String saved = saveDiagFile(app, "led_app_" + safeName + ".txt", sb.toString());
                if (saved != null) sb.append("\nGuardado en: ").append(saved);
                final String rep = sb.toString();
                UI.post(new Runnable() {
                    public void run() { cb.onReport("Inspección: " + pkg, rep, saved); }
                });
            }
        }, "StradaLedInspect").start();
    }

    private static void appendMatchingComponents(StringBuilder sb, String label, android.content.pm.ComponentInfo[] arr) {
        if (arr == null || arr.length == 0) return;
        List<String> matched = new ArrayList<String>();
        for (android.content.pm.ComponentInfo ci : arr) {
            if (ci == null || ci.name == null) continue;
            String l = ci.name.toLowerCase(Locale.US);
            if ("Servicios".equals(label) || "Receivers".equals(label)
                    || l.contains("led") || l.contains("light") || l.contains("lamp") || l.contains("color")
                    || l.contains("key") || l.contains("panel") || l.contains("rgb") || l.contains("mcu")) {
                matched.add(ci.name + (ci.exported ? " [exported]" : ""));
            }
        }
        if (matched.isEmpty()) return;
        sb.append("\n[").append(label).append("] (").append(matched.size()).append("):\n");
        int lim = Math.min(25, matched.size());
        for (int i = 0; i < lim; i++) sb.append("  · ").append(matched.get(i)).append('\n');
    }

    private static void appendProviders(StringBuilder sb, ProviderInfo[] arr) {
        if (arr == null || arr.length == 0) return;
        sb.append("\n[Providers] (").append(arr.length).append("):\n");
        int lim = Math.min(10, arr.length);
        for (int i = 0; i < lim; i++) {
            if (arr[i] != null) sb.append("  · ").append(arr[i].authority).append(" (").append(arr[i].name).append(")\n");
        }
    }

    private static void appendSet(StringBuilder sb, String title, Set<String> set, int max) {
        sb.append("\n[").append(title).append("] (").append(set.size()).append("):\n");
        if (set.isEmpty()) { sb.append("  (ninguno)\n"); return; }
        int n = 0;
        for (String s : set) {
            sb.append("  · ").append(s).append('\n');
            if (++n >= max) break;
        }
    }

    private static void deepScanApk(File apk, Set<String> actions, Set<String> aidls,
                                    Set<String> paths, Set<String> keys, Set<String> methods) {
        if (!apk.isFile() || !apk.canRead()) return;
        ZipFile zf = null;
        try {
            zf = new ZipFile(apk);
            for (String entry : new String[]{"AndroidManifest.xml", "classes.dex", "classes2.dex", "classes3.dex"}) {
                ZipEntry ze = zf.getEntry(entry);
                if (ze == null || ze.getSize() <= 0 || ze.getSize() > 10 * 1024 * 1024) continue;
                InputStream in = null;
                try {
                    in = zf.getInputStream(ze);
                    byte[] data = readAllBounded(in, (int) Math.min(ze.getSize(), 10 * 1024 * 1024));
                    extractTokens(data, actions, aidls, paths, keys, methods);
                    if ("AndroidManifest.xml".equals(entry)) {
                        extractUtf16Tokens(data, actions, aidls, paths, keys, methods);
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

    private static void deepScanRawFile(File f, Set<String> actions, Set<String> aidls,
                                        Set<String> paths, Set<String> keys, Set<String> methods) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] data = readAllBounded(in, (int) Math.min(f.length(), 10 * 1024 * 1024));
            extractTokens(data, actions, aidls, paths, keys, methods);
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    private static byte[] readAllBounded(InputStream in, int max) throws Exception {
        byte[] buf = new byte[Math.max(1024, max)];
        int off = 0, r;
        while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
        if (off == buf.length) return buf;
        byte[] out = new byte[off];
        System.arraycopy(buf, 0, out, 0, off);
        return out;
    }

    private static boolean isTokenChar(int b) {
        return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
                || (b >= '0' && b <= '9') || b == '.' || b == '_' || b == '-' || b == '/' || b == ':';
    }

    private static void extractTokens(byte[] data, Set<String> actions, Set<String> aidls,
                                      Set<String> paths, Set<String> keys, Set<String> methods) {
        int n = data.length, start = -1;
        for (int i = 0; i <= n; i++) {
            int b = i < n ? (data[i] & 0xFF) : 0;
            if (isTokenChar(b)) {
                if (start < 0) start = i;
            } else if (start >= 0) {
                int len = i - start;
                if (len >= 5 && len <= 120) {
                    classifyToken(new String(data, start, len), actions, aidls, paths, keys, methods);
                }
                start = -1;
            }
        }
    }

    private static void extractUtf16Tokens(byte[] data, Set<String> actions, Set<String> aidls,
                                           Set<String> paths, Set<String> keys, Set<String> methods) {
        int n = data.length - 1;
        StringBuilder sb = new StringBuilder(120);
        for (int i = 0; i < n; i += 2) {
            int lo = data[i] & 0xFF, hi = data[i + 1] & 0xFF;
            if (hi == 0 && isTokenChar(lo)) sb.append((char) lo);
            else {
                if (sb.length() >= 5 && sb.length() <= 120) classifyToken(sb.toString(), actions, aidls, paths, keys, methods);
                sb.setLength(0);
            }
        }
        if (sb.length() >= 5 && sb.length() <= 120) classifyToken(sb.toString(), actions, aidls, paths, keys, methods);
    }

    private static void classifyToken(String s, Set<String> actions, Set<String> aidls,
                                      Set<String> paths, Set<String> keys, Set<String> methods) {
        if (s.startsWith(".") || s.endsWith(".") || s.contains("..")) return;
        String l = s.toLowerCase(Locale.US);
        if (l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".xml") || l.endsWith(".webp")
                || l.startsWith("android.support.") || l.startsWith("androidx.") || l.startsWith("java.")
                || l.startsWith("javax.") || l.startsWith("kotlin.") || l.contains("drawable/")) return;

        // 1. Hardware / sysfs / dev / proc paths
        if ((s.startsWith("/sys/") || s.startsWith("/dev/") || s.startsWith("/proc/")) && paths.size() < 60) {
            if (l.contains("led") || l.contains("light") || l.contains("lamp") || l.contains("color")
                    || l.contains("rgb") || l.contains("key") || l.contains("mcu") || l.contains("tty")
                    || l.contains("uart") || l.contains("i2c") || l.contains("pwm") || l.contains("gpio")
                    || l.contains("backlight") || l.contains("panel")) {
                paths.add(s);
            }
            return;
        }

        boolean ledWord = l.contains("led") || l.contains("lamp") || l.contains("colorlight")
                || l.contains("keylight") || l.contains("key_light") || l.contains("panel_light")
                || l.contains("button_light") || l.contains("backlight") || l.contains("colorful")
                || l.contains("rgb") || l.contains("illumi") || l.contains("keycolor") || l.contains("lightcolor");
        if (!ledWord && !(l.contains("reglink") && (l.contains("mcu") || l.contains("color") || l.contains("light") || l.contains("service") || l.contains("manager")))) {
            return;
        }

        // 2. AIDL / Binder descriptors & Managers
        if ((s.contains(".I") || l.endsWith("service") || l.endsWith("manager") || l.contains("reglink.services")
                || l.contains("imcu") || l.contains("iled") || l.contains("ilamp")) && s.indexOf('.') > 0 && !s.contains("/")) {
            if (aidls.size() < 60) aidls.add(s);
            return;
        }

        // 3. Broadcast / Intent actions
        if (s.indexOf('.') > 0 && !s.contains("/") && (l.contains(".action.") || l.contains(".intent.") || l.contains("broadcast")
                || l.startsWith("com.") || l.startsWith("cn.") || l.startsWith("android."))) {
            if (l.startsWith("persist.") || l.startsWith("sys.") || l.startsWith("ro.")) {
                if (keys.size() < 60) keys.add(s);
            } else if (actions.size() < 80) {
                actions.add(s);
            }
            return;
        }

        // 4. Settings keys / snake_case constants
        if (s.indexOf('_') > 0 && !s.contains("/") && !s.contains(":")) {
            if (keys.size() < 60) keys.add(s);
            return;
        }

        // 5. Method names (setLedColor, setKeyLight, setLampColor, etc.)
        if (!s.contains("/") && !s.contains(".") && !s.contains(":")
                && (l.startsWith("set") || l.startsWith("get") || l.startsWith("send") || l.startsWith("write")
                    || l.startsWith("open") || l.startsWith("close") || l.startsWith("enable") || l.startsWith("switch")
                    || l.contains("led") || l.contains("lamp") || l.contains("rgb") || l.contains("color"))) {
            if (methods.size() < 80) methods.add(s);
        }
    }

    private static String saveDiagFile(Context app, String filename, String content) {
        File[] dirs = {
            new File(Environment.getExternalStorageDirectory(), "StradaDiag"),
            app.getExternalFilesDir(null)
        };
        for (File d : dirs) {
            if (d == null) continue;
            FileOutputStream out = null;
            try {
                d.mkdirs();
                File f = new File(d, filename);
                out = new FileOutputStream(f);
                out.write(content.getBytes("UTF-8"));
                out.flush();
                return f.getAbsolutePath();
            } catch (Throwable ignored) {
            } finally {
                try { if (out != null) out.close(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }
}
