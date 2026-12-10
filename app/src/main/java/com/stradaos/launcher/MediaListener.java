package com.stradaos.launcher;

import android.app.Notification;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Necesario para leer las sesiones multimedia en Android 5+ (el usuario lo activa en "Acceso a notificaciones"). */
public class MediaListener extends NotificationListenerService {
    static boolean connected;
    private static volatile MediaListener instance;

    static boolean isMedia(StatusBarNotification n) {
        try {
            Notification nf = n.getNotification();
            if (nf == null) return false;
            if (nf.extras != null && nf.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true;
            if (Build.VERSION.SDK_INT >= 21 && Notification.CATEGORY_TRANSPORT.equals(nf.category)) return true;
            return false;
        } catch (Throwable e) { return false; }
    }

    /** 2.30 (#50): anota las apps de Android Auto / CarPlay y cualquier notificación multimedia con carátula, sesión y controles. */
    private void note(StatusBarNotification n) {
        if (n == null) return;
        String p = n.getPackageName();
        boolean isProj = Projection.isProjection(p);
        boolean media = isMedia(n);
        Notification notif = n.getNotification();
        boolean hasMediaControls = notif != null && NotifArt.looksLikeMediaNotification(notif);
        if (!isProj && !media && !hasMediaControls) return;
        if (isProj) {
            Projection.any.add(p);
            Projection.activePkg = p;
        }
        if (media || (isProj && hasMediaControls)) {
            if (isProj) Projection.media.add(p);
            try {
                if (Build.VERSION.SDK_INT >= 21 && notif != null && notif.extras != null) {
                    Object tok = notif.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
                    if (tok != null) {
                        if (isProj || Projection.mediaToken == null) Projection.mediaToken = tok;
                        MediaWatcher.kick(this);
                    }
                }
            } catch (Throwable ignored) { }
        }
        if (notif != null) {
            NotifArt.ingestNotification(this, p, notif);
        }
    }

    /** Vuelve a leer las notificaciones activas de Android Auto / CarPlay (ej. al regresar a StradaOS). */
    static void refreshProjection() {
        MediaListener ml = instance;
        if (!connected || ml == null) return;
        try {
            StatusBarNotification[] a = ml.getActiveNotifications();
            if (a != null) for (StatusBarNotification n : a) ml.note(n);
        } catch (Throwable ignored) { }
    }

    /** Resumen de notificaciones activas para el diagnóstico del minireproductor. */
    static String debugActiveNotifs() {
        MediaListener ml = instance;
        if (!connected || ml == null) return "desconectado (activa Acceso a notificaciones)";
        try {
            StatusBarNotification[] a = ml.getActiveNotifications();
            if (a == null || a.length == 0) return "ninguna";
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (StatusBarNotification n : a) {
                if (n == null) continue;
                String pkg = n.getPackageName();
                if ("android".equals(pkg) || "com.android.systemui".equals(pkg)) continue;
                Notification nf = n.getNotification();
                String title = "";
                try {
                    if (nf != null && nf.extras != null) {
                        CharSequence ct = nf.extras.getCharSequence(Notification.EXTRA_TITLE);
                        if (ct != null) title = ct.toString();
                    }
                } catch (Throwable ignored) { }
                sb.append("\n  · ").append(pkg)
                  .append(isMedia(n) ? " [MEDIA]" : "")
                  .append(title.length() > 0 ? (" «" + title + "»") : "");
                if (++shown >= 10) break;
            }
            return sb.length() == 0 ? "solo sistema" : sb.toString();
        } catch (Throwable e) {
            return "error: " + e.getClass().getSimpleName();
        }
    }

    @Override public void onListenerConnected() {
        connected = true;
        instance = this;
        MediaWatcher.kick(this);
        try {
            Projection.clear();
            StatusBarNotification[] a = getActiveNotifications();
            if (a != null) for (StatusBarNotification n : a) note(n);
        } catch (Throwable ignored) { }
    }
    @Override public void onListenerDisconnected() {
        connected = false;
        if (instance == this) instance = null;
        Projection.clear();
        NotifArt.clearProjection(null);
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        try { note(sbn); } catch (Throwable ignored) { }
    }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        try {
            String p = sbn.getPackageName();
            if (!Projection.isProjection(p)) return;
            StatusBarNotification[] a = getActiveNotifications();
            boolean still = false, media = false;
            if (a != null) {
                for (StatusBarNotification n : a) {
                    if (p.equals(n.getPackageName())) {
                        still = true;
                        if (isMedia(n)) media = true;
                    }
                }
            }
            if (!still) {
                Projection.any.remove(p);
                NotifArt.clearProjection(p);
                if (p.equals(Projection.activePkg)) Projection.activePkg = null;
            }
            if (!media) {
                Projection.media.remove(p);
                if (Projection.media.isEmpty()) Projection.mediaToken = null;
            }
        } catch (Throwable e) {
            Projection.any.remove(sbn.getPackageName());
            Projection.media.remove(sbn.getPackageName());
            NotifArt.clearProjection(sbn.getPackageName());
        }
    }
}
