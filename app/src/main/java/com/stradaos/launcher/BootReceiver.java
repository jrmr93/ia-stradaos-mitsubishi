package com.stradaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Recibe arranque en frío y QuickBoot (Inicio Rápido) de radios Android:
 * marca la bandera ACC para mostrar la Bienvenida al encender y, si «Abrir StradaOS al encender» está activo, abre el launcher.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        SharedPreferences p = c.getSharedPreferences("launcher", 0);
        String act = i != null ? i.getAction() : "";
        p.edit()
            .putBoolean("acc_was_off", true)
            .putString("acc_last_ev", "BootReceiver:" + act)
            .apply();
        boolean open = p.getBoolean("boot_open", false) || p.getBoolean("welcome_on", false);
        if (!open) return;
        try {
            Intent launch = new Intent(c, Main.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("acc_wake", true)
                .putExtra("acc_ev", "QuickBoot");
            c.startActivity(launch);
        } catch (Throwable ignored) { }
    }
}
