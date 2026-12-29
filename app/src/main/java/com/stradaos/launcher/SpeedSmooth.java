package com.stradaos.launcher;

import android.os.SystemClock;

/**
 * Suavizador de velocidad de segundo orden críticamente amortiguado (60 FPS).
 *
 * A diferencia de un filtro exponencial simple (que acelera de golpe al llegar cada lectura GPS y luego se frena casi
 * por completo hasta la siguiente), un resorte críticamente amortiguado mantiene continuidad en la velocidad de cambio
 * (sin tirones ni pausas entre lecturas GPS de 1 Hz) y nunca se pasa del valor objetivo (sin rebote ni sobreimpulso).
 *
 * Al llegar al objetivo se detiene y devuelve false en {@link #step()} para no redibujar en reposo.
 */
final class SpeedSmooth {
    // Frecuencia natural (rad/s): 9.0 rad/s alcanza ~87% en 0.40 s y ~97% en 0.58 s,
    // manteniendo fluidez a 60 FPS sin quedarse rezagado respecto a la velocidad real del vehículo.
    private static final float OMEGA_DEFAULT = 9.0f;
    // Frecuencia natural (rad/s): 12.0 rad/s alcanza ~90% en 0.32 s y ~97% en 0.44 s,
    // manteniendo fluidez a 60 FPS prácticamente pegado a la velocidad real del GPS.
    private static final float OMEGA_DEFAULT = 12.0f;

    private final float omega;
    private float target;
    private float val;
    private float vel;
    private long lastMs;
    private boolean active;

    SpeedSmooth() {
        this(OMEGA_DEFAULT);
    }

    SpeedSmooth(float omega) {
        this.omega = omega;
    }

    /** Fija un nuevo objetivo. Devuelve true si debe continuar animando. */
    boolean setTarget(float newTarget) {
        float t = Math.max(0f, newTarget);
        target = t;
        if (Math.abs(target - val) > 0.03f || Math.abs(vel) > 0.08f) {
            if (!active) {
                active = true;
                lastMs = SystemClock.uptimeMillis() - 16L;
            }
            return true;
        }
        val = target;
        vel = 0f;
        active = false;
        lastMs = 0L;
        return false;
    }

    /** Reinicia de inmediato a un valor sin animar (p. ej. al perder señal GPS). */
    void reset(float v) {
        target = val = Math.max(0f, v);
        vel = 0f;
        active = false;
        lastMs = 0L;
    }

    /** Avanza un fotograma. Devuelve true mientras siga en movimiento. */
    boolean step() {
        if (!active) return false;
        long now = SystemClock.uptimeMillis();
        float dt = lastMs > 0L ? (now - lastMs) / 1000f : 0.016f;
        if (dt < 0.001f) dt = 0.001f;
        else if (dt > 0.06f) dt = 0.06f;
        lastMs = now;

        // Solución analítica exacta del sistema críticamente amortiguado (estable para cualquier dt)
        float diff = val - target;
        float exp = (float) Math.exp(-omega * dt);
        float c2 = vel + omega * diff;
        val = target + (diff + c2 * dt) * exp;
        vel = (vel - omega * c2 * dt) * exp;

        if (val < 0f) {
            val = 0f;
            if (vel < 0f) vel = 0f;
        }

        if (Math.abs(target - val) < 0.03f && Math.abs(vel) < 0.08f) {
            val = target;
            vel = 0f;
            active = false;
            lastMs = 0L;
            return false;
        }
        return true;
    }

    float value() { return val; }

    float target() { return target; }

    boolean isActive() { return active; }

    /** Valor entero redondeado para mostrar en pantalla (evita que quede pegado en 1 al frenar a 0). */
    int displayInt() {
        return Math.round(val < 1.2f && target == 0f ? 0f : val);
    }
}
