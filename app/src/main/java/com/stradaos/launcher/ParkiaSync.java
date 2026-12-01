package com.stradaos.launcher;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cliente de sincronización local Wi-Fi / Hotspot entre StradaOS y la app móvil ia-parkia.
 * Descubre automáticamente la IP del teléfono mediante:
 *  1) Última IP válida guardada en caché
 *  2) Puerta de enlace DHCP del Hotspot Wi-Fi (ej. 192.168.43.1 / 192.168.137.1)
 *  3) Broadcast UDP en puerto 8766 (cuando ambos están en el mismo Wi-Fi de casa/garaje)
 * Luego realiza un POST JSON bidireccional a http://<ip>:8765/parkia/sync y aplica el merge.
 */
final class ParkiaSync {
    private static final String TAG = "ParkiaSync";
    static final int HTTP_PORT = 8765;
    static final int UDP_PORT = 8766;
    private static final String AUTH_TOKEN = "strada-parkia-v1";
    private static final String UDP_QUERY = "PARKIA_DISCOVER_V1";
    private static final String UDP_PREFIX = "PARKIA_HERE_V1:";

    private static final long AUTO_COOLDOWN_MS = 4000L;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static volatile long lastAttemptMs = 0L;
    static volatile long lastPullElapsedMs = 0L;

    interface Listener {
        void onResult(boolean ok, boolean changed, String message);
    }

    private ParkiaSync() {
    }

    static void pushNow(final Context ctx, final Listener listener) {
        if (SystemClock.elapsedRealtime() - lastPullElapsedMs < 1500L) return;
        syncInternal(ctx, false, true, listener);
    }

    static void syncAsync(final Context ctx, final boolean manual, final Listener listener) {
        syncInternal(ctx, manual, manual, listener);
    }

    private static void syncInternal(final Context ctx, final boolean manual, final boolean bypassCooldown, final Listener listener) {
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
                String msg = "No se encontró ia-parkia en la red Wi-Fi";
                try {
                    String payload = ParkiaStore.exportSyncJson(app);
                    List<String> candidates = gatherCandidates(app);
                    String syncedIp = null;
                    String responseJson = null;

                    // 1. Probar caché y puerta de enlace del Hotspot
                    for (String ip : candidates) {
                        String resp = postSync(ip, HTTP_PORT, payload, manual ? 1500 : 1000);
                        if (resp != null) {
                            syncedIp = ip;
                            responseJson = resp;
                            break;
                        }
                    }

                    // 2. Fallback: descubrimiento UDP en la red Wi-Fi local
                    if (responseJson == null) {
                        String[] discovered = discoverViaUdp(app);
                        if (discovered != null) {
                            String dIp = discovered[0];
                            int dPort = HTTP_PORT;
                            try {
                                dPort = Integer.parseInt(discovered[1]);
                            } catch (Throwable ignored) {
                            }
                            String resp = postSync(dIp, dPort, payload, 1800);
                            if (resp != null) {
                                syncedIp = dIp;
                                responseJson = resp;
                            }
                        }
                    }

                    if (responseJson != null) {
                        changed = ParkiaStore.mergeSyncJson(app, responseJson);
                        if (changed) lastPullElapsedMs = SystemClock.elapsedRealtime();
                        ParkiaStore.recordSynced(app, syncedIp);
                        ok = true;
                        msg = changed
                                ? "Parkia sincronizado y actualizado (" + syncedIp + ")"
                                : "Parkia ya está al día (" + syncedIp + ")";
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

    static String statusShort(Context c) {
        long ts = ParkiaStore.lastSyncAt(c);
        if (ts <= 0L) return "";
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        return "Sinc. " + fmt.format(new Date(ts));
    }

    private static List<String> gatherCandidates(Context ctx) {
        LinkedHashSet<String> ips = new LinkedHashSet<String>();
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null) {
                    String gw = intToIp(dhcp.gateway);
                    if (isValidLocalIp(gw)) ips.add(gw);
                    String srv = intToIp(dhcp.serverAddress);
                    if (isValidLocalIp(srv)) ips.add(srv);
                }
            }
        } catch (Throwable ignored) {
        }
        String cached = ParkiaStore.lastSyncIp(ctx);
        if (isValidLocalIp(cached)) {
            // Priorizar la puerta de enlace del Hotspot actual y luego la caché (o viceversa si coincide)
            ips.add(cached);
        }
        return new ArrayList<String>(ips);
    }

    private static String[] discoverViaUdp(Context ctx) {
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket();
            ds.setBroadcast(true);
            ds.setSoTimeout(1100);
            byte[] q = UDP_QUERY.getBytes("UTF-8");

            LinkedHashSet<String> targets = new LinkedHashSet<String>();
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
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            ds.receive(pkt);
            String resp = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), "UTF-8").trim();
            if (resp.startsWith(UDP_PREFIX) && pkt.getAddress() != null) {
                String portStr = resp.substring(UDP_PREFIX.length()).trim();
                String hostIp = pkt.getAddress().getHostAddress();
                if (isValidLocalIp(hostIp)) {
                    return new String[] { hostIp, portStr };
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (ds != null) {
                try {
                    ds.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static String postSync(String ip, int port, String jsonBody, int connectTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + ":" + port + "/parkia/sync");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(3800);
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
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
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
