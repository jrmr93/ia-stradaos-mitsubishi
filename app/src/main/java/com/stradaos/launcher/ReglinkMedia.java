package com.stradaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Puente nativo multimedia y de teclas de volante para radios Reglink (k80_bsp / com.reglink.services).
 *
 * Conecta con IDroidService -> IMediaHubService / IMediaService / IKeyService cargando los proxies AIDL
 * reales del firmware para controlar la reproducción activa (incluyendo Android Auto / CarPlay / ZLink /
 * TLink / Bluetooth / música del equipo) desde el reproductor de la pantalla de inicio.
 *
 * También incluye un inspector profundo de APK/DEX/VDEX para apps de Android Auto / CarPlay.
 */
final class ReglinkMedia {

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static volatile ClassLoader reglinkCl;
    private static volatile Object rootProxy;
    private static volatile Object mediaHubProxy;
    private static volatile Object mediaProxy;
    private static volatile Object keyProxy;
    private static final List<Object> extraProxies = Collections.synchronizedList(new ArrayList<Object>());
    private static final List<String> diagLines = Collections.synchronizedList(new ArrayList<String>());

    private static volatile boolean connecting;
    private static volatile boolean bound;
    private static volatile boolean initStarted;
    private static volatile Context appCtx;
    private static volatile String status = "no iniciado";
    private static volatile String lastCmdSummary = "ningún comando enviado aún";

    // Códigos de tecla descubiertos en las clases KeyCode/Command del firmware Reglink (-1 = usar Android KeyEvent)
    private static volatile int regKeyNext = -1;
    private static volatile int regKeyPrev = -1;
    private static volatile int regKeyPlayPause = -1;
    private static volatile int regKeyPlay = -1;
    private static volatile int regKeyPause = -1;

    private ReglinkMedia() { }

    static void initAsync(final Context ctx) {
        if (ctx == null || initStarted) return;
        initStarted = true;
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        new Thread(new Runnable() {
            public void run() {
                connectBridge(app);
            }
        }, "StradaReglinkMedia").start();
    }

    private static void log(String msg) {
        synchronized (diagLines) {
            diagLines.add(msg);
            while (diagLines.size() > 45) diagLines.remove(0);
        }
    }

    private static void connectBridge(final Context app) {
        if (app == null) return;
        appCtx = app;
        if (rootProxy != null || connecting) return;

        // 1. Cargar ClassLoader con las interfaces AIDL reales del firmware Reglink
        if (reglinkCl == null) {
            String apkPath = findReglinkApk(app);
            if (apkPath == null) {
                status = "sin firmware Reglink";
                return;
            }
            try {
                reglinkCl = new dalvik.system.PathClassLoader(apkPath, ReglinkMedia.class.getClassLoader());
                log("CL OK: " + apkPath);
                discoverKeyCodeConstants(reglinkCl);
            } catch (Throwable e) {
                status = "PathClassLoader err: " + e.getClass().getSimpleName();
                log(status);
                return;
            }
        }

        // 2. Intentar ServiceManager primero (sin bindService)
        if (tryServiceManager()) return;

        // 3. Enlazar por bindService a com.reglink.action.DroidCarService
        connecting = true;
        status = "conectando a DroidCarService…";
        final ServiceConnection conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, final IBinder service) {
                connecting = false;
                bound = true;
                log("bind OK: " + (name != null ? name.flattenToShortString() : "null"));
                new Thread(new Runnable() {
                    public void run() {
                        attachRootBinder(service);
                    }
                }, "StradaReglinkMediaBind").start();
            }

            public void onServiceDisconnected(ComponentName name) {
                bound = false;
                rootProxy = null;
                mediaHubProxy = null;
                mediaProxy = null;
                keyProxy = null;
                extraProxies.clear();
                status = "desconectado";
            }
        };

        boolean ok = false;
        try {
            Intent i = new Intent("com.reglink.action.DroidCarService");
            i.setPackage("com.reglink.services");
            ok = app.bindService(i, conn, Context.BIND_AUTO_CREATE);
            log("bind DroidCarService=" + ok);
        } catch (Throwable e) {
            log("bind DroidCarService err: " + e.getClass().getSimpleName());
        }

        if (!ok) {
            try {
                PackageInfo pi = app.getPackageManager().getPackageInfo("com.reglink.services", PackageManager.GET_SERVICES);
                if (pi != null && pi.services != null) {
                    for (ServiceInfo si : pi.services) {
                        if (si == null || !si.exported) continue;
                        String sn = si.name.toLowerCase(Locale.US);
                        if (sn.contains("droid") || sn.contains("car") || sn.contains("media") || sn.contains("key") || sn.contains("main")) {
                            try {
                                Intent i2 = new Intent();
                                i2.setComponent(new ComponentName("com.reglink.services", si.name));
                                ok = app.bindService(i2, conn, Context.BIND_AUTO_CREATE);
                                log("bind " + si.name + "=" + ok);
                                if (ok) break;
                            } catch (Throwable ignored) { }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        if (!ok) {
            connecting = false;
            status = "bindService no aceptado";
        }
    }

    private static String findReglinkApk(Context app) {
        PackageManager pm = app.getPackageManager();
        String[] preferred = {
            "com.reglink.services",
            "com.reglink.ambientlight",
            "com.reglink.launcher",
            "com.reglink.launcher4",
            "com.reglink.music"
        };
        for (String p : preferred) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                if (ai != null && ai.sourceDir != null && new File(ai.sourceDir).canRead()) {
                    return ai.sourceDir;
                }
            } catch (Throwable ignored) { }
        }
        try {
            List<ApplicationInfo> all = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : all) {
                if (ai != null && ai.packageName != null && ai.packageName.startsWith("com.reglink.")
                        && ai.sourceDir != null && new File(ai.sourceDir).canRead()) {
                    return ai.sourceDir;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static void discoverKeyCodeConstants(ClassLoader cl) {
        String[] classes = {
            "com.reglink.common.KeyCode",
            "com.reglink.services.KeyCode",
            "com.reglink.common.KeyEvent",
            "com.reglink.common.Keys",
            "com.reglink.common.MediaCommand",
            "com.reglink.services.MediaCommand",
            "com.reglink.common.MediaConst",
            "com.reglink.common.Const",
            "com.reglink.services.Const",
            "com.reglink.common.Command"
        };
        for (String cn : classes) {
            try {
                Class<?> c = Class.forName(cn, false, cl);
                int hits = 0;
                for (Field f : c.getDeclaredFields()) {
                    int mod = f.getModifiers();
                    if (!Modifier.isStatic(mod) || f.getType() != int.class) continue;
                    f.setAccessible(true);
                    String n = f.getName().toUpperCase(Locale.US);
                    int val = f.getInt(null);
                    if (regKeyNext < 0 && (n.equals("KEY_NEXT") || n.equals("NEXT") || n.equals("MEDIA_NEXT") || n.equals("KEY_MEDIA_NEXT") || n.equals("CMD_NEXT"))) {
                        regKeyNext = val; hits++;
                    } else if (regKeyPrev < 0 && (n.equals("KEY_PREV") || n.equals("KEY_PREVIOUS") || n.equals("PREV") || n.equals("PREVIOUS") || n.equals("MEDIA_PREV") || n.equals("KEY_MEDIA_PREV") || n.equals("CMD_PREV"))) {
                        regKeyPrev = val; hits++;
                    } else if (regKeyPlayPause < 0 && (n.equals("KEY_PLAY_PAUSE") || n.equals("KEY_PLAYPAUSE") || n.equals("PLAY_PAUSE") || n.equals("PLAYPAUSE") || n.equals("KEY_PP") || n.equals("PP") || n.equals("MEDIA_PLAY_PAUSE") || n.equals("CMD_PLAY_PAUSE"))) {
                        regKeyPlayPause = val; hits++;
                    } else if (regKeyPlay < 0 && (n.equals("KEY_PLAY") || n.equals("PLAY") || n.equals("MEDIA_PLAY") || n.equals("CMD_PLAY"))) {
                        regKeyPlay = val; hits++;
                    } else if (regKeyPause < 0 && (n.equals("KEY_PAUSE") || n.equals("PAUSE") || n.equals("MEDIA_PAUSE") || n.equals("CMD_PAUSE"))) {
                        regKeyPause = val; hits++;
                    }
                }
                if (hits > 0) {
                    log("Const " + cn + ": next=" + regKeyNext + " prev=" + regKeyPrev + " pp=" + regKeyPlayPause + " play=" + regKeyPlay + " pause=" + regKeyPause);
                }
            } catch (Throwable ignored) { }
        }
    }

    private static boolean tryServiceManager() {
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
                        if (l.contains("reglink") || l.contains("droid") || l.contains("mediahub")) {
                            cands.add(s);
                        }
                    }
                }
            } catch (Throwable ignored) { }
            for (String name : cands) {
                try {
                    Object b = getSvc.invoke(null, name);
                    if (b instanceof IBinder) {
                        log("SM hit: " + name);
                        attachRootBinder((IBinder) b);
                        if (rootProxy != null || mediaHubProxy != null || mediaProxy != null || keyProxy != null) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static Object wrapBinder(IBinder b, String fallbackDesc) {
        if (b == null || reglinkCl == null) return null;
        String desc = null;
        try { desc = b.getInterfaceDescriptor(); } catch (Throwable ignored) { }
        if (desc == null || desc.length() == 0) desc = fallbackDesc;
        if (desc == null) return null;
        try {
            Class<?> stub = Class.forName(desc + "$Stub", true, reglinkCl);
            Method asIf = stub.getMethod("asInterface", IBinder.class);
            Object proxy = asIf.invoke(null, b);
            log("Proxy OK: " + desc);
            return proxy;
        } catch (Throwable e) {
            log("Proxy err (" + desc + "): " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static void attachRootBinder(IBinder rootBinder) {
        if (rootBinder == null) return;
        mediaHubProxy = null;
        mediaProxy = null;
        keyProxy = null;
        extraProxies.clear();

        Object rp = wrapBinder(rootBinder, "com.reglink.services.IDroidService");
        if (rp == null) {
            status = "sin proxy IDroidService";
            return;
        }
        rootProxy = rp;

        Set<IBinder> seen = new LinkedHashSet<IBinder>();
        try {
            for (Method m : rp.getClass().getMethods()) {
                String mn = m.getName();
                if (isObjMethod(mn)) continue;
                Class<?>[] pt = m.getParameterTypes();
                String ml = mn.toLowerCase(Locale.US);
                if (pt.length == 0 && (ml.contains("media") || ml.contains("hub") || ml.contains("key") || ml.contains("car") || ml.contains("message"))) {
                    try {
                        collectSubProxy(m.invoke(rp), seen);
                    } catch (Throwable ignored) { }
                } else if (pt.length == 1 && pt[0] == String.class && (ml.contains("service") || ml.equals("get"))) {
                    String[] names = {
                        "MediaHub", "mediahub", "media_hub", "MediaHubService", "IMediaHubService", "com.reglink.services.IMediaHubService",
                        "Media", "media", "MediaService", "IMediaService", "com.reglink.services.IMediaService",
                        "Key", "key", "KeyService", "IKeyService", "com.reglink.services.IKeyService",
                        "Car", "car", "CarService", "ICarService",
                        "Message", "message", "MessageService", "IMessageService"
                    };
                    for (String sn : names) {
                        try {
                            Object res = m.invoke(rp, sn);
                            if (res != null) {
                                log(mn + "(\"" + sn + "\") -> " + res.getClass().getSimpleName());
                                collectSubProxy(res, seen);
                            }
                        } catch (Throwable ignored) { }
                    }
                }
            }
        } catch (Throwable ignored) { }

        logProxyMethods("MediaHub", mediaHubProxy);
        logProxyMethods("Media", mediaProxy);
        logProxyMethods("Key", keyProxy);

        status = "CONECTADO ✓ (hub=" + (mediaHubProxy != null ? "sí" : "no")
                + ", media=" + (mediaProxy != null ? "sí" : "no")
                + ", key=" + (keyProxy != null ? "sí" : "no") + ")";
    }

    private static void collectSubProxy(Object res, Set<IBinder> seen) {
        if (res == null) return;
        Object proxy = null;
        String desc = "";
        if (res instanceof IBinder) {
            IBinder b = (IBinder) res;
            if (!seen.add(b)) return;
            try { desc = b.getInterfaceDescriptor(); } catch (Throwable ignored) { }
            proxy = wrapBinder(b, null);
        } else {
            try {
                Method ab = res.getClass().getMethod("asBinder");
                Object b = ab.invoke(res);
                if (b instanceof IBinder) {
                    if (!seen.add((IBinder) b)) return;
                    try { desc = ((IBinder) b).getInterfaceDescriptor(); } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
            proxy = res;
        }
        if (proxy == null) return;
        String id = (desc + " " + proxy.getClass().getName()).toLowerCase(Locale.US);
        if (id.contains("mediahub")) {
            if (mediaHubProxy == null) mediaHubProxy = proxy;
        } else if (id.contains("imediaservice") || (id.contains("media") && !id.contains("hub"))) {
            if (mediaProxy == null) mediaProxy = proxy;
        } else if (id.contains("ikeyservice") || id.contains(".key")) {
            if (keyProxy == null) keyProxy = proxy;
        } else {
            extraProxies.add(proxy);
        }
    }

    private static void logProxyMethods(String tag, Object proxy) {
        if (proxy == null) return;
        StringBuilder sb = new StringBuilder();
        for (Method m : proxy.getClass().getMethods()) {
            String mn = m.getName();
            if (isObjMethod(mn)) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(mn).append('(');
            Class<?>[] pt = m.getParameterTypes();
            for (int i = 0; i < pt.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(pt[i].getSimpleName());
            }
            sb.append(')');
            if (sb.length() > 380) { sb.append("…"); break; }
        }
        if (sb.length() > 0) log(tag + " methods: " + sb);
    }

    private static boolean isObjMethod(String mn) {
        return mn.equals("asBinder") || mn.equals("equals") || mn.equals("hashCode")
                || mn.equals("toString") || mn.equals("getClass") || mn.equals("notify")
                || mn.equals("notifyAll") || mn.equals("wait") || mn.equals("getInterfaceDescriptor");
    }

    /** true si el servicio nativo Reglink reporta reproducción activa (consulta segura y rápida). */
    static boolean isPlaying() {
        for (Object p : new Object[]{mediaHubProxy, mediaProxy}) {
            if (p == null) continue;
            for (Method m : p.getClass().getMethods()) {
                if (m.getParameterTypes().length != 0) continue;
                String ml = m.getName().toLowerCase(Locale.US);
                if (ml.equals("isplaying") || ml.equals("getplaystate") || ml.equals("getplaying")) {
                    try {
                        Object r = m.invoke(p);
                        if (r instanceof Boolean && (Boolean) r) return true;
                        if (r instanceof Integer && ((Integer) r) == 1) return true;
                    } catch (Throwable ignored) { }
                }
            }
        }
        return false;
    }

    /** Cliente multimedia actualmente registrado en Reglink IMediaHubService (null si ninguno o si suena una app externa como Open Headunit). */
    static String getCurrentHubClient() {
        if (mediaHubProxy == null) return null;
        try {
            Method m = mediaHubProxy.getClass().getMethod("getCurrentClient");
            Object r = m.invoke(mediaHubProxy);
            if (r != null) {
                String s = String.valueOf(r).trim();
                if (s.length() > 0 && !"null".equalsIgnoreCase(s)) return s;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** Inyecta una tecla multimedia real mediante Reglink IKeyService.sendKey(KeyEvent) / simulateKeystroke(int). */
    static boolean sendHardwareKey(Context ctx, int androidKeyCode) {
        if (ctx != null && !initStarted) initAsync(ctx);
        if (keyProxy == null) {
            lastCmdSummary = "HW_KEY(" + androidKeyCode + "): IKeyService no conectado";
            return false;
        }
        try {
            Method m = keyProxy.getClass().getMethod("sendKey", KeyEvent.class);
            long t = SystemClock.uptimeMillis();
            m.invoke(keyProxy, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, androidKeyCode, 0));
            m.invoke(keyProxy, new KeyEvent(t, t, KeyEvent.ACTION_UP, androidKeyCode, 0));
            lastCmdSummary = "HW_KEY(" + androidKeyCode + "): OK IKeyService.sendKey(KeyEvent)";
            log("CMD " + lastCmdSummary);
            return true;
        } catch (Throwable e) {
            log("IKeyService.sendKey err: " + e.getClass().getSimpleName());
        }
        try {
            Method m2 = keyProxy.getClass().getMethod("simulateKeystroke", int.class);
            m2.invoke(keyProxy, androidKeyCode);
            lastCmdSummary = "HW_KEY(" + androidKeyCode + "): OK IKeyService.simulateKeystroke(" + androidKeyCode + ")";
            log("CMD " + lastCmdSummary);
            return true;
        } catch (Throwable e) {
            log("IKeyService.simulateKeystroke err: " + e.getClass().getSimpleName());
        }
        lastCmdSummary = "HW_KEY(" + androidKeyCode + "): sin método compatible";
        return false;
    }

    /**
     * Envía un comando multimedia al hub nativo Reglink: -1 anterior, 0 play/pausa, 1 siguiente.
     * Solo invoca IMediaHubService cuando hay un cliente Reglink activo (para no bloquear apps externas como Open Headunit).
     */
    static boolean sendCommand(Context ctx, int which) {
        if (ctx != null && !initStarted) initAsync(ctx);
        else if (ctx != null && rootProxy == null && !connecting) {
            final Context app = ctx.getApplicationContext();
            new Thread(new Runnable() { public void run() { connectBridge(app); } }, "StradaReglinkReconn").start();
        }

        String label = which > 0 ? "NEXT" : which < 0 ? "PREV" : "PLAY_PAUSE";
        StringBuilder trace = new StringBuilder(label).append(": ");

        // 1. IMediaHubService: solo si un cliente Reglink está activo (no interceptar apps externas como Open Headunit)
        if (mediaHubProxy != null) {
            String hubClient = getCurrentHubClient();
            if (hubClient != null && !Projection.isProjection(hubClient)) {
                String hit = invokeMediaProxy(mediaHubProxy, "MediaHub[" + hubClient + "]", which);
                if (hit != null) {
                    lastCmdSummary = trace.append("OK ").append(hit).toString();
                    log("CMD " + lastCmdSummary);
                    return true;
                }
                trace.append("hub(").append(hubClient).append(")=sin-match ");
            } else {
                trace.append("hub=omitido(").append(hubClient == null ? "sin-cliente" : hubClient).append(") ");
            }
        }

        // 2. IMediaService (solo si expone métodos de transporte)
        if (mediaProxy != null) {
            String hit = invokeMediaProxy(mediaProxy, "Media", which);
            if (hit != null) {
                lastCmdSummary = trace.append("OK ").append(hit).toString();
                log("CMD " + lastCmdSummary);
                return true;
            }
        }

        // 3. Respaldo por broadcasts Reglink (devuelve false para no bloquear controles de Open Headunit / proyección)
        if (ctx != null) {
            sendReglinkBroadcasts(ctx, which);
            trace.append("reglink-bc");
        }
        lastCmdSummary = trace.toString();
        log("CMD " + lastCmdSummary);
        return false;
    }

    private static int androidKeyCode(int which) {
        return which > 0 ? KeyEvent.KEYCODE_MEDIA_NEXT
                : which < 0 ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
    }

    private static int bestKeyCode(int which) {
        if (which > 0) return regKeyNext >= 0 ? regKeyNext : KeyEvent.KEYCODE_MEDIA_NEXT;
        if (which < 0) return regKeyPrev >= 0 ? regKeyPrev : KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        return regKeyPlayPause >= 0 ? regKeyPlayPause : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
    }

    private static String invokeMediaProxy(Object proxy, String tag, int which) {
        Method[] ms = proxy.getClass().getMethods();

        // A) Métodos directos sin parámetros (next(), prev(), playPause(), etc.)
        String[] directNames;
        if (which > 0) {
            directNames = new String[]{"next", "playnext", "skiptonext", "nexttrack", "medianext", "sendnext", "nextsong"};
        } else if (which < 0) {
            directNames = new String[]{"prev", "previous", "playprev", "playprevious", "skiptoprevious", "prevtrack", "mediaprev", "sendprev", "prevsong"};
        } else {
            directNames = new String[]{"playpause", "playorpause", "toggleplaypause", "toggle", "pauseorplay", "pp", "mediaplaypause", "play_pause"};
        }
        for (String want : directNames) {
            for (Method m : ms) {
                if (m.getParameterTypes().length != 0) continue;
                if (m.getName().toLowerCase(Locale.US).equals(want)) {
                    try {
                        m.invoke(proxy);
                        return tag + "." + m.getName() + "()";
                    } catch (Throwable e) {
                        log(tag + "." + m.getName() + " err: " + e.getClass().getSimpleName());
                    }
                }
            }
        }

        // B) Si es Play/Pause y existen play() + pause() por separado
        if (which == 0) {
            Method mPlay = null, mPause = null;
            for (Method m : ms) {
                if (m.getParameterTypes().length != 0) continue;
                String ml = m.getName().toLowerCase(Locale.US);
                if (ml.equals("play") || ml.equals("resume") || ml.equals("startplay")) mPlay = m;
                else if (ml.equals("pause") || ml.equals("pauseplay")) mPause = m;
            }
            if (mPlay != null && mPause != null) {
                try {
                    Method pick = isPlaying() ? mPause : mPlay;
                    pick.invoke(proxy);
                    return tag + "." + pick.getName() + "()";
                } catch (Throwable ignored) { }
            }
        }

        // C) Métodos de comando genérico con 1 parámetro (int, String o KeyEvent)
        int kc = bestKeyCode(which);
        String cmdStr = which > 0 ? "next" : which < 0 ? "prev" : "playpause";
        for (Method m : ms) {
            String mn = m.getName();
            String ml = mn.toLowerCase(Locale.US);
            if (!(ml.contains("cmd") || ml.contains("command") || ml.contains("key") || ml.contains("control") || ml.contains("action"))) {
                continue;
            }
            if (ml.startsWith("get") || ml.startsWith("is") || ml.startsWith("register") || ml.startsWith("unregister") || ml.startsWith("add") || ml.startsWith("remove")) {
                continue;
            }
            Class<?>[] pt = m.getParameterTypes();
            try {
                if (pt.length == 1 && pt[0] == int.class) {
                    m.invoke(proxy, kc);
                    return tag + "." + mn + "(" + kc + ")";
                } else if (pt.length == 1 && pt[0] == String.class) {
                    m.invoke(proxy, cmdStr);
                    return tag + "." + mn + "(\"" + cmdStr + "\")";
                } else if (pt.length == 1 && pt[0] == KeyEvent.class) {
                    long t = SystemClock.uptimeMillis();
                    int ak = androidKeyCode(which);
                    m.invoke(proxy, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, ak, 0));
                    m.invoke(proxy, new KeyEvent(t, t, KeyEvent.ACTION_UP, ak, 0));
                    return tag + "." + mn + "(KeyEvent:" + ak + ")";
                }
            } catch (Throwable e) {
                log(tag + "." + mn + " err: " + e.getClass().getSimpleName());
            }
        }
        return null;
    }

    private static String invokeKeyProxy(Object proxy, int which) {
        int kc = bestKeyCode(which);
        int ak = androidKeyCode(which);
        for (Method m : proxy.getClass().getMethods()) {
            String mn = m.getName();
            String ml = mn.toLowerCase(Locale.US);
            if (!(ml.contains("send") || ml.contains("dispatch") || ml.contains("inject") || ml.contains("post")
                    || ml.contains("simulate") || ml.contains("press") || ml.contains("click") || ml.contains("trigger")
                    || ml.equals("onkey") || ml.equals("key"))) {
                continue;
            }
            if (ml.startsWith("get") || ml.startsWith("is") || ml.startsWith("register") || ml.startsWith("unregister") || ml.contains("callback") || ml.contains("client")) {
                continue;
            }
            Class<?>[] pt = m.getParameterTypes();
            try {
                if (pt.length == 1 && pt[0] == int.class) {
                    m.invoke(proxy, kc);
                    return "Key." + mn + "(" + kc + ")";
                } else if (pt.length == 2 && pt[0] == int.class && pt[1] == int.class) {
                    m.invoke(proxy, kc, KeyEvent.ACTION_DOWN);
                    m.invoke(proxy, kc, KeyEvent.ACTION_UP);
                    return "Key." + mn + "(" + kc + ",DOWN/UP)";
                } else if (pt.length == 1 && pt[0] == KeyEvent.class) {
                    long t = SystemClock.uptimeMillis();
                    m.invoke(proxy, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, ak, 0));
                    m.invoke(proxy, new KeyEvent(t, t, KeyEvent.ACTION_UP, ak, 0));
                    return "Key." + mn + "(KeyEvent:" + ak + ")";
                }
            } catch (Throwable e) {
                log("Key." + mn + " err: " + e.getClass().getSimpleName());
            }
        }
        return null;
    }

    private static void sendReglinkBroadcasts(Context ctx, int which) {
        int ak = androidKeyCode(which);
        int kc = bestKeyCode(which);
        String cmd = which > 0 ? "next" : which < 0 ? "prev" : "playpause";
        String specificKeyAct = which > 0 ? "com.reglink.action.KEY_NEXT"
                : which < 0 ? "com.reglink.action.KEY_PREV"
                : "com.reglink.action.KEY_PLAY_PAUSE";
        String specificMediaAct = which > 0 ? "com.reglink.action.MEDIA_NEXT"
                : which < 0 ? "com.reglink.action.MEDIA_PREV"
                : "com.reglink.action.MEDIA_PLAY_PAUSE";
        String[] actions = {
            specificKeyAct,
            specificMediaAct,
            "com.reglink.action.MEDIA_CONTROL",
            "com.reglink.action.SEND_KEY"
        };
        for (String a : actions) {
            try {
                Intent i = new Intent(a);
                i.putExtra("command", cmd);
                i.putExtra("cmd", cmd);
                i.putExtra("key", kc);
                i.putExtra("keycode", ak);
                i.putExtra("code", kc);
                ctx.sendBroadcast(i);
            } catch (Throwable ignored) { }
        }
    }

    /** Resumen del puente Reglink para el diagnóstico del minireproductor. */
    static String diagReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("Puente Reglink Media: ").append(status);
        String hc = getCurrentHubClient();
        if (hc != null) sb.append("\nCliente Reglink MediaHub activo: ").append(hc);
        sb.append("\nÚltimo comando Reglink: ").append(lastCmdSummary);
        synchronized (diagLines) {
            if (!diagLines.isEmpty()) {
                int start = Math.max(0, diagLines.size() - 12);
                for (int i = start; i < diagLines.size(); i++) {
                    sb.append("\n  · ").append(diagLines.get(i));
                }
            }
        }
        return sb.toString();
    }

    // ────────────── Inspector profundo de apps Android Auto / CarPlay ──────────────

    /** Inspecciona APK + DEX + VDEX/ODEX + Manifest de la app de Android Auto / CarPlay elegida por el usuario. */
    static void inspectMediaAppAsync(final Context ctx, final String pkg, final KeyLights.ReportCallback cb) {
        if (ctx == null || pkg == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append("=== INSPECCIÓN DE APP ANDROID AUTO / CARPLAY ===\n");
                sb.append("Paquete: ").append(pkg).append('\n');
                sb.append("Dispositivo: ").append(Build.MANUFACTURER).append(" / ").append(Build.MODEL)
                  .append(" (").append(Build.DEVICE).append(", Android ").append(Build.VERSION.RELEASE).append(")\n");

                Set<String> actions = new LinkedHashSet<String>();
                Set<String> aidls = new LinkedHashSet<String>();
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
                        appendComp(sb, "Actividades", pi.activities, 15);
                        appendComp(sb, "Servicios", pi.services, 25);
                        appendComp(sb, "Receivers", pi.receivers, 25);
                    }

                    if (ai.sourceDir != null) {
                        File apk = new File(ai.sourceDir);
                        scanApk(apk, actions, aidls, keys, methods);
                        File parent = apk.getParentFile();
                        if (parent != null) {
                            String base = apk.getName();
                            if (base.endsWith(".apk")) base = base.substring(0, base.length() - 4);
                            File[] dirs = { new File(parent, "oat/arm"), new File(parent, "oat/arm64"), parent };
                            for (File d : dirs) {
                                if (!d.isDirectory()) continue;
                                for (String ext : new String[]{".vdex", ".odex"}) {
                                    File f = new File(d, base + ext);
                                    if (f.isFile() && f.canRead() && f.length() > 0 && f.length() <= 12 * 1024 * 1024) {
                                        scanRawFile(f, actions, aidls, keys, methods);
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable e) {
                    sb.append("Error leyendo paquete: ").append(e).append('\n');
                }

                appendSet(sb, "Acciones / Broadcasts multimedia y control", actions, 60);
                appendSet(sb, "Servicios / Interfaces AIDL", aidls, 40);
                appendSet(sb, "Claves / Comandos / Constantes", keys, 60);
                appendSet(sb, "Métodos de control / carátula", methods, 50);
                sb.append('\n').append(diagReport()).append('\n');

                String safe = pkg.replaceAll("[^a-zA-Z0-9._-]", "_");
                final String saved = saveFile(app, "aa_app_" + safe + ".txt", sb.toString());
                if (saved != null) sb.append("\nGuardado en: ").append(saved);
                final String rep = sb.toString();
                UI.post(new Runnable() {
                    public void run() { cb.onReport("Inspección AA: " + pkg, rep, saved); }
                });
            }
        }, "StradaAaInspect").start();
    }

    private static void appendComp(StringBuilder sb, String title, android.content.pm.ComponentInfo[] arr, int max) {
        if (arr == null || arr.length == 0) return;
        sb.append("\n[").append(title).append("] (").append(arr.length).append("):\n");
        int n = 0;
        for (android.content.pm.ComponentInfo c : arr) {
            if (c == null || c.name == null) continue;
            sb.append("  · ").append(c.name).append(c.exported ? " [exported]" : "").append('\n');
            if (++n >= max) break;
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

    private static void scanApk(File apk, Set<String> actions, Set<String> aidls, Set<String> keys, Set<String> methods) {
        if (!apk.isFile() || !apk.canRead()) return;
        ZipFile zf = null;
        try {
            zf = new ZipFile(apk);
            for (String entry : new String[]{"AndroidManifest.xml", "classes.dex", "classes2.dex", "classes3.dex"}) {
                ZipEntry ze = zf.getEntry(entry);
                if (ze == null || ze.getSize() <= 0 || ze.getSize() > 12 * 1024 * 1024) continue;
                InputStream in = null;
                try {
                    in = zf.getInputStream(ze);
                    byte[] data = readBounded(in, (int) Math.min(ze.getSize(), 12 * 1024 * 1024));
                    extractAscii(data, actions, aidls, keys, methods);
                    if ("AndroidManifest.xml".equals(entry)) {
                        extractUtf16(data, actions, aidls, keys, methods);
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

    private static void scanRawFile(File f, Set<String> actions, Set<String> aidls, Set<String> keys, Set<String> methods) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] data = readBounded(in, (int) Math.min(f.length(), 12 * 1024 * 1024));
            extractAscii(data, actions, aidls, keys, methods);
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    private static byte[] readBounded(InputStream in, int max) throws Exception {
        byte[] buf = new byte[Math.max(1024, max)];
        int off = 0, r;
        while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
        if (off == buf.length) return buf;
        byte[] out = new byte[off];
        System.arraycopy(buf, 0, out, 0, off);
        return out;
    }

    private static boolean isTok(int b) {
        return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
                || (b >= '0' && b <= '9') || b == '.' || b == '_' || b == '-';
    }

    private static void extractAscii(byte[] data, Set<String> actions, Set<String> aidls, Set<String> keys, Set<String> methods) {
        int n = data.length, start = -1;
        for (int i = 0; i <= n; i++) {
            int b = i < n ? (data[i] & 0xFF) : 0;
            if (isTok(b)) {
                if (start < 0) start = i;
            } else if (start >= 0) {
                int len = i - start;
                if (len >= 6 && len <= 120) classifyMediaToken(new String(data, start, len), actions, aidls, keys, methods);
                start = -1;
            }
        }
    }

    private static void extractUtf16(byte[] data, Set<String> actions, Set<String> aidls, Set<String> keys, Set<String> methods) {
        int n = data.length - 1;
        StringBuilder sb = new StringBuilder(120);
        for (int i = 0; i < n; i += 2) {
            int lo = data[i] & 0xFF, hi = data[i + 1] & 0xFF;
            if (hi == 0 && isTok(lo)) sb.append((char) lo);
            else {
                if (sb.length() >= 6 && sb.length() <= 120) classifyMediaToken(sb.toString(), actions, aidls, keys, methods);
                sb.setLength(0);
            }
        }
        if (sb.length() >= 6 && sb.length() <= 120) classifyMediaToken(sb.toString(), actions, aidls, keys, methods);
    }

    private static void classifyMediaToken(String s, Set<String> actions, Set<String> aidls, Set<String> keys, Set<String> methods) {
        if (s.startsWith(".") || s.endsWith(".") || s.contains("..")) return;
        String l = s.toLowerCase(Locale.US);
        if (l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".xml") || l.endsWith(".webp") || l.endsWith(".so")
                || l.startsWith("android.support.") || l.startsWith("androidx.") || l.startsWith("java.")
                || l.startsWith("javax.") || l.startsWith("kotlin.") || l.startsWith("com.google.protobuf")) return;

        boolean relevant = l.contains("media") || l.contains("music") || l.contains("play") || l.contains("pause")
                || l.contains("next") || l.contains("prev") || l.contains("track") || l.contains("song")
                || l.contains("album") || l.contains("cover") || l.contains("artwork") || l.contains("avrcp")
                || l.contains("keycode") || l.contains("spec_func") || l.contains("specfunc")
                || l.contains("zlink") || l.contains("tlink") || l.contains("carlink") || l.contains("carplay")
                || l.contains("phonemirror") || l.contains("speedplay") || l.contains("reglink")
                || l.contains("androidauto") || l.contains("headunit") || l.contains("steering") || l.contains("swc");
        if (!relevant) return;

        if ((s.contains(".I") || l.endsWith("service") || l.contains("reglink.services")) && s.indexOf('.') > 0) {
            if (aidls.size() < 60) aidls.add(s);
            return;
        }
        if (s.indexOf('.') > 0 && (l.contains(".action.") || l.contains(".intent.") || l.contains("broadcast")
                || l.startsWith("com.") || l.startsWith("cn.") || l.startsWith("android.intent."))) {
            if (actions.size() < 90) actions.add(s);
            return;
        }
        if (s.indexOf('_') > 0) {
            if (keys.size() < 90) keys.add(s);
            return;
        }
        if (!s.contains(".") && (l.startsWith("send") || l.startsWith("dispatch") || l.startsWith("on")
                || l.startsWith("play") || l.startsWith("pause") || l.startsWith("next") || l.startsWith("prev")
                || l.startsWith("skip") || l.startsWith("set") || l.startsWith("get") || l.startsWith("req"))) {
            if (methods.size() < 80) methods.add(s);
        }
    }

    private static String saveFile(Context app, String filename, String content) {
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
