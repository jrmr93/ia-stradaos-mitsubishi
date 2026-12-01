package com.stradaos.launcher;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cliente de sincronización local Wi-Fi en tiempo real entre StradaOS y ia-parkia.
 * Compatible automáticamente con:
 *  1) Hotspot del celular (puerta de enlace DHCP)
 *  2) Wi-Fi de Android Auto inalámbrico creado por el radio (tabla ARP /proc/net/arp + interfaces ap0/p2p/wlan)
 *  3) Wi-Fi local compartido (broadcast UDP :8766 por todas las interfaces activas)
 *
 * Velocidad en tiempo real:
 *  - Escucha avisos UDP instantáneos en :8767 ("PARKIA_CHANGED_V1") enviados por ia-parkia (< 150 ms).
 *  - Verificación ligera GET /parkia/ver (25 bytes) cada 4 s como respaldo si se pierde un UDP.
 *  - Empuje inmediato (pushNow) en cada cambio local desde StradaOS (< 100 ms).
 */
final class ParkiaSync {
    private static final String TAG = "ParkiaSync";
    static final int HTTP_PORT = 8765;
    static final int UDP_PORT = 8766;
    static final int UDP_NOTIFY_PORT = 8767;
    private static final String AUTH_TOKEN = "strada-parkia-v1";
    private static final String UDP_QUERY = "PARKIA_DISCOVER_V1";
    private static final String UDP_PREFIX = "PARKIA_HERE_V1:";
    private static final String UDP_CHANGED = "PARKIA_CHANGED_V1";

    private static final long AUTO_COOLDOWN_MS = 700L;
    private static final long DISCOVERY_RETRY_MS = 7500L;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static final AtomicBoolean PUSH_LISTENER_STARTED = new AtomicBoolean(false);
    private static volatile long lastAttemptMs = 0L;
    private static volatile long lastFullDiscoveryMs = 0L;
    static volatile long lastPullElapsedMs = 0L;
    private static volatile Context pushCtx;
    private static volatile Listener pushListener;

    interface Listener {
        void onResult(boolean ok, boolean changed, String message);
    }

    private ParkiaSync() {
    }

    /** Inicia un hilo liviano (0% CPU en reposo) que recibe avisos UDP inmediatos de cambios en ia-parkia. */
    static void startPushListener(Context ctx, Listener listener) {
        if (ctx != null) pushCtx = ctx.getApplicationContext();
        if (listener != null) pushListener = listener;
        if (!PUSH_LISTENER_STARTED.compareAndSet(false, true)) return;

        Thread t = new Thread(new Runnable() {
            public void run() {
                byte[] buf = new byte[128];
                while (PUSH_LISTENER_STARTED.get()) {
                    DatagramSocket ds = null;
                    try {
                        ds = new DatagramSocket(null);
                        ds.setReuseAddress(true);
                        ds.setBroadcast(true);
                        ds.bind(new InetSocketAddress(UDP_NOTIFY_PORT));
                        while (PUSH_LISTENER_STARTED.get() && !ds.isClosed()) {
                            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                            ds.receive(pkt);
                            String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), "UTF-8").trim();
                            if (UDP_CHANGED.equals(msg)) {
                                Context app = pushCtx;
                                Listener cb = pushListener;
                                String senderIp = pkt.getAddress() != null ? pkt.getAddress().getHostAddress() : "";
                                if (app != null) {
                                    syncWithHint(app, senderIp, cb);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                        try { Thread.sleep(2500L); } catch (InterruptedException ie) { break; }
                    } finally {
                        if (ds != null) {
                            try { ds.close(); } catch (Throwable ignored) { }
                        }
                    }
                }
            }
        }, "ParkiaSyncPush");
        t.setDaemon(true);
        t.start();
    }

    static void pushNow(final Context ctx, final Listener listener) {
        if (SystemClock.elapsedRealtime() - lastPullElapsedMs < 1200L) return;
        syncInternal(ctx, false, true, null, listener);
    }

    static void syncAsync(final Context ctx, final boolean manual, final Listener listener) {
        syncInternal(ctx, manual, manual, null, listener);
    }

    private static void syncWithHint(final Context ctx, final String hintIp, final Listener listener) {
        syncInternal(ctx, false, true, isValidLocalIp(hintIp) ? hintIp : null, listener);
    }

    /**
     * Verificación ultrarrápida (cada ~4 s): consulta GET /parkia/ver (~25 bytes, < 5 ms) en la IP conocida.
     * Solo hace POST /parkia/sync si cambió la versión remota o si venció el intervalo de descubrimiento.
     */
    static void quickCheckAsync(final Context ctx, final Listener listener) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        if (!IN_FLIGHT.compareAndSet(false, true)) return;

        EXEC.execute(new Runnable() {
            public void run() {
                boolean ok = false;
                boolean changed = false;
                String msg = "";
                try {
                    String cached = ParkiaStore.lastSyncIp(app);
                    long localU = ParkiaStore.getUpdatedAt(app);
                    long localR = ParkiaStore.getResetAt(app);
                    boolean needFull = false;

                    if (isValidLocalIp(cached)) {
                        long[] ver = fetchRemoteVersion(cached, HTTP_PORT, 380);
                        if (ver != null) {
                            if (ver[0] == localU && ver[1] == localR) {
                                // Ya está 100% al día — cero tráfico extra
                                ok = true;
                                return;
                            }
                            // Cambió algo en el teléfono o en el radio: sincronizar al instante
                            String resp = postSync(cached, HTTP_PORT, ParkiaStore.exportSyncJson(app), 900);
                            if (resp != null) {
                                changed = ParkiaStore.mergeSyncJson(app, resp);
                                if (changed) lastPullElapsedMs = SystemClock.elapsedRealtime();
                                ParkiaStore.recordSynced(app, cached);
                                ok = true;
                                msg = "Parkia sincronizado (" + cached + ")";
                                return;
                            }
                        } else {
                            needFull = true;
                        }
                    } else {
                        needFull = true;
                    }

                    long now = SystemClock.elapsedRealtime();
                    if (needFull && (now - lastFullDiscoveryMs) >= DISCOVERY_RETRY_MS) {
                        lastFullDiscoveryMs = now;
                        String[] res = runFullSyncLocked(app, false, null);
                        if (res != null) {
                            ok = true;
                            changed = "1".equals(res[0]);
                            msg = res[1];
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    IN_FLIGHT.set(false);
                }

                if (changed && listener != null) {
                    final boolean fOk = ok;
                    final String fMsg = msg;
                    MAIN.post(new Runnable() {
                        public void run() {
                            listener.onResult(fOk, true, fMsg);
                        }
                    });
                }
            }
        });
    }

    private static void syncInternal(final Context ctx, final boolean manual, final boolean bypassCooldown,
                                     final String hintIp, final Listener listener) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        if (!bypassCooldown && (now - lastAttemptMs) < AUTO_COOLDOWN_MS) {
            return;
        }
        if (!IN_FLIGHT.compareAndSet(false, true)) {
            if (manual && listener != null) {
                MAIN.post(new Runnable() {
                    public void run() {
                        listener.onResult(false, false, "Sincronización en curso...");
                    }
                });
            }
            return;
        }
        lastAttemptMs = now;

        EXEC.execute(new Runnable() {
            public void run() {
                boolean ok = false;
                boolean changed = false;
                String msg = "No se encontró ia-parkia en Wi-Fi / Android Auto";
                try {
                    lastFullDiscoveryMs = SystemClock.elapsedRealtime();
                    String[] res = runFullSyncLocked(app, manual, hintIp);
                    if (res != null) {
                        ok = true;
                        changed = "1".equals(res[0]);
                        msg = res[1];
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Sync error: " + t.getMessage());
                    msg = "Error al sincronizar con ia-parkia";
                } finally {
                    IN_FLIGHT.set(false);
                }

                final boolean fOk = ok;
                final boolean fChanged = changed;
                final String fMsg = msg;
                if (listener != null) {
                    MAIN.post(new Runnable() {
                        public void run() {
                            listener.onResult(fOk, fChanged, fMsg);
                        }
                    });
                }
            }
        });
    }

    private static String[] runFullSyncLocked(Context app, boolean manual, String hintIp) {
        String payload = ParkiaStore.exportSyncJson(app);
        Set<String> localIps = gatherLocalIpv4s();
        List<String> candidates = gatherCandidates(app, localIps, hintIp);
        String syncedIp = null;
        String responseJson = null;

        int timeout = manual ? 950 : 480;
        for (String ip : candidates) {
            String resp = postSync(ip, HTTP_PORT, payload, timeout);
            if (resp != null) {
                syncedIp = ip;
                responseJson = resp;
                break;
            }
        }

        if (responseJson == null) {
            String[] discovered = discoverViaUdp(app, localIps, manual ? 1200 : 750);
            if (discovered != null) {
                String dIp = discovered[0];
                int dPort = HTTP_PORT;
                try { dPort = Integer.parseInt(discovered[1]); } catch (Throwable ignored) { }
                String resp = postSync(dIp, dPort, payload, 1200);
                if (resp != null) {
                    syncedIp = dIp;
                    responseJson = resp;
                }
            }
        }

        if (responseJson != null) {
            boolean changed = ParkiaStore.mergeSyncJson(app, responseJson);
            if (changed) lastPullElapsedMs = SystemClock.elapsedRealtime();
            ParkiaStore.recordSynced(app, syncedIp);
            String msg = changed
                    ? "Parkia sincronizado y actualizado (" + syncedIp + ")"
                    : "Parkia ya está al día (" + syncedIp + ")";
            return new String[] { changed ? "1" : "0", msg };
        }
        return null;
    }

    static String statusShort(Context c) {
        long ts = ParkiaStore.lastSyncAt(c);
        if (ts <= 0L) return "";
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        return "Sinc. " + fmt.format(new Date(ts));
    }

    private static Set<String> gatherLocalIpv4s() {
        HashSet<String> set = new HashSet<String>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (isValidLocalIp(ip)) set.add(ip);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return set;
    }

    private static List<String> gatherCandidates(Context ctx, Set<String> localIps, String hintIp) {
        LinkedHashSet<String> ips = new LinkedHashSet<String>();

        if (isValidLocalIp(hintIp) && !localIps.contains(hintIp)) {
            ips.add(hintIp);
        }

        String cached = ParkiaStore.lastSyncIp(ctx);
        if (isValidLocalIp(cached) && !localIps.contains(cached)) {
            ips.add(cached);
        }

        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null) {
                    String gw = intToIp(dhcp.gateway);
                    if (isValidLocalIp(gw) && !localIps.contains(gw)) ips.add(gw);
                    String srv = intToIp(dhcp.serverAddress);
                    if (isValidLocalIp(srv) && !localIps.contains(srv)) ips.add(srv);
                }
            }
        } catch (Throwable ignored) {
        }

        List<String> arpPeers = readArpPeers(localIps);
        for (String peer : arpPeers) {
            ips.add(peer);
            if (ips.size() >= 8) break;
        }

        return new ArrayList<String>(ips);
    }

    private static List<String> readArpPeers(Set<String> localIps) {
        ArrayList<String> priority = new ArrayList<String>();
        ArrayList<String> others = new ArrayList<String>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/net/arp"));
            String line = br.readLine();
            while ((line = br.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 6) continue;
                String ip = parts[0];
                String flags = parts[2];
                String mac = parts[3];
                String dev = parts[5].toLowerCase(Locale.US);
                if (!isValidLocalIp(ip) || localIps.contains(ip)) continue;
                if ("0x0".equals(flags) || "00:00:00:00:00:00".equals(mac)) continue;
                if (dev.contains("ap") || dev.contains("p2p") || dev.contains("wlan") || dev.contains("swlan")) {
                    priority.add(ip);
                } else {
                    others.add(ip);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) { }
            }
        }
        priority.addAll(others);
        return priority;
    }

    private static String[] discoverViaUdp(Context ctx, Set<String> localIps, int timeoutMs) {
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket();
            ds.setBroadcast(true);
            ds.setSoTimeout(timeoutMs);
            byte[] q = UDP_QUERY.getBytes("UTF-8");

            LinkedHashSet<String> targets = new LinkedHashSet<String>();
            try {
                Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
                while (ifaces != null && ifaces.hasMoreElements()) {
                    NetworkInterface nif = ifaces.nextElement();
                    if (nif == null || nif.isLoopback() || !nif.isUp()) continue;
                    List<InterfaceAddress> list = nif.getInterfaceAddresses();
                    if (list == null) continue;
                    for (InterfaceAddress ia : list) {
                        if (ia == null) continue;
                        InetAddress b = ia.getBroadcast();
                        if (b instanceof Inet4Address) {
                            String bIp = b.getHostAddress();
                            if (isValidLocalIp(bIp)) targets.add(bIp);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            try {
                WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    DhcpInfo dhcp = wm.getDhcpInfo();
                    if (dhcp != null && dhcp.ipAddress != 0 && dhcp.netmask != 0) {
                        int bcast = (dhcp.ipAddress & dhcp.netmask) | (~dhcp.netmask);
                        String bIp = intToIp(bcast);
                        if (isValidLocalIp(bIp)) targets.add(bIp);
                    }
                }
            } catch (Throwable ignored) {
            }
            targets.add("255.255.255.255");

            for (String target : targets) {
                try {
                    InetAddress addr = InetAddress.getByName(target);
                    ds.send(new DatagramPacket(q, q.length, addr, UDP_PORT));
                } catch (Throwable ignored) {
                }
            }

            byte[] buf = new byte[256];
            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
            while (SystemClock.elapsedRealtime() < deadline) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                ds.receive(pkt);
                String resp = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), "UTF-8").trim();
                if (resp.startsWith(UDP_PREFIX) && pkt.getAddress() != null) {
                    String portStr = resp.substring(UDP_PREFIX.length()).trim();
                    String hostIp = pkt.getAddress().getHostAddress();
                    if (isValidLocalIp(hostIp) && !localIps.contains(hostIp)) {
                        return new String[] { hostIp, portStr };
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (ds != null) {
                try { ds.close(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static long[] fetchRemoteVersion(String ip, int port, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + ":" + port + "/parkia/ver");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(700);
            conn.setUseCaches(false);
            conn.setRequestProperty("X-Parkia-Token", AUTH_TOKEN);
            if (conn.getResponseCode() != 200) return null;
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
            byte[] buf = new byte[256];
            int n;
            while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
            is.close();
            JSONObject o = new JSONObject(new String(baos.toByteArray(), "UTF-8"));
            return new long[] { o.optLong("u", 0L), o.optLong("r", 0L) };
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String postSync(String ip, int port, String jsonBody, int connectTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + ":" + port + "/parkia/sync");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(2500);
            conn.setDoInput(true);
            conn.setDoOutput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("X-Parkia-Token", AUTH_TOKEN);

            byte[] outBytes = jsonBody.getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(outBytes.length);
            OutputStream os = conn.getOutputStream();
            os.write(outBytes);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code != 200) return null;

            InputStream is = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream(2048);
            byte[] buf = new byte[2048];
            int n;
            while ((n = is.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            is.close();
            return new String(baos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String intToIp(int ip) {
        if (ip == 0) return "";
        return (ip & 0xFF) + "."
                + ((ip >> 8) & 0xFF) + "."
                + ((ip >> 16) & 0xFF) + "."
                + ((ip >> 24) & 0xFF);
    }

    private static boolean isValidLocalIp(String ip) {
        return ip != null && ip.length() >= 7 && !"0.0.0.0".equals(ip) && !"127.0.0.1".equals(ip);
    }
}
