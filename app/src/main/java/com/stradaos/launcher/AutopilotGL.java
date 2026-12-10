package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.opengl.GLES20;
import android.opengl.Matrix;
import android.os.SystemClock;
import android.view.TextureView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

/**
 * Motor 3D nativo en OpenGL ES 2.0 + Shaders GLSL para el tema «Autopilot».
 *
 * Diseñado específicamente para pantallas Android de carro (Oreo 4 núcleos /
 * GPU Mali o Adreno):
 * - Corre sobre TextureView + EGL10 en hilo dedicado a 60 FPS en movimiento y 0
 * % GPU/CPU detenido.
 * - 4 shaders GLSL especializados:
 * 1) Suelo 3D con sombra suave del vehículo, reflejo de freno LED y conos de
 * faros nocturnos.
 * 2) Calles transversales y derivaciones en mallas 3D continuas con
 * antialiasing de bordes y eje en shader.
 * 3) Carril ADAS principal con brillo degradado, rieles azules con bloom real,
 * guiones UV y pasos peatonales.
 * 4) Vehículo 3D esculpido (5 carrocerías × 6 colores) con iluminación metálica
 * PBR-lite (Fresnel + especular),
 * techo panorámico reflejante, luces de freno/direccionales emisivas y 4 ruedas
 * 3D que giran y doblan.
 */
final class AutopilotGL extends TextureView implements TextureView.SurfaceTextureListener {

    interface FrameHost {
        /**
         * Avanza la física (dt seg) y rellena el estado de escena para el frame actual.
         * Devuelve true si sigue animando.
         */
        boolean fillRenderState(float dt, SceneState out);
    }

    /**
     * Estado inmutable por cuadro compartido entre la física de RoadView y el hilo
     * OpenGL.
     */
    static final class SceneState {
        boolean light;
        boolean show3DCar = true;
        boolean overspeed;
        boolean braking;
        float speedKmh;
        float decelFrac; // 0..1
        float smoothYaw; // °/s
        float camSpeedZoom; // 0..1
        float camAheadShift; // -1..1
        float scrollMeters;
        float wheelRotDeg;
        float steerWheelDeg; // -26..+26°
        float blinkL; // 0..1
        float blinkR; // 0..1
        int currentLanes = 2;
        int weatherMode; // 0=ninguno, 1=sol, 2=noche, 3=nublado, 4=niebla, 5=lluvia, 6=tormenta, 7=nieve

        // Vía principal suavizada en metros (X lateral, Z hacia adelante positivo)
        int mainCount;
        final float[] mainX = new float[36];
        final float[] mainZ = new float[36];

        // Pasos peatonales detectados (Z en metros hacia adelante)
        int crosswalkCount;
        final float[] crosswalkZ = new float[3];

        // Malla de calles transversales y derivaciones lista en triángulos (posX, posY,
        // posZ, u, v, hasCenter)
        int crossVertCount;
        final float[] crossVerts = new float[14000 * 6];

        // Malla 3D de la ruta activa/calculada (rojo claro) sobre las calles a seguir (posX, posY, posZ, u, v)
        int routeVertCount;
        final float[] routeVerts = new float[4200 * 5];
    }

    private final FrameHost host;
    private final String bodyStyle;
    private final String carColor;
    private final boolean lightMode;

    private RenderThread thread;
    private volatile boolean paused;

    AutopilotGL(Context c, boolean light, String bodyStyle, String carColor, FrameHost host) {
        super(c);
        this.lightMode = light;
        this.bodyStyle = Autopilot.body(bodyStyle);
        this.carColor = Autopilot.color(carColor);
        this.host = host;
        setOpaque(true);
        setSurfaceTextureListener(this);
    }

    private synchronized void ensureThreadLocked() {
        if (thread == null && isAvailable()) {
            SurfaceTexture st = getSurfaceTexture();
            int w = getWidth(), h = getHeight();
            if (st != null && w > 0 && h > 0) {
                RenderThread t = new RenderThread(st, w, h, lightMode, bodyStyle, carColor, host);
                t.setPaused(paused);
                thread = t;
                t.start();
            }
        }
    }

    void requestRenderFrame() {
        RenderThread t;
        synchronized (this) {
            if (!paused) ensureThreadLocked();
            t = thread;
        }
        if (t != null)
            t.wake();
    }

    void onHostPause() {
        RenderThread t;
        synchronized (this) {
            paused = true;
            t = thread;
        }
        if (t != null)
            t.setPaused(true);
    }

    void onHostResume() {
        RenderThread t;
        synchronized (this) {
            paused = false;
            ensureThreadLocked();
            t = thread;
        }
        if (t != null) {
            t.setPaused(false);
            t.wake();
        }
    }

    void releaseGL() {
        RenderThread t;
        synchronized (this) {
            t = thread;
            thread = null;
        }
        if (t != null)
            t.stopSafely();
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        releaseGL();
        synchronized (this) {
            RenderThread t = new RenderThread(st, w, h, lightMode, bodyStyle, carColor, host);
            t.setPaused(paused);
            thread = t;
            t.start();
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        RenderThread t = thread;
        if (t != null)
            t.resize(w, h);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        releaseGL();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }

    // ───────────────────────── Hilo dedicado OpenGL ES 2.0 (VSync 60 FPS / 0 % en
    // reposo) ─────────────────────────

    private static final class RenderThread extends Thread {
        private final SurfaceTexture surfaceTex;
        private final boolean light;
        private final String bodyStyle;
        private final String carColor;
        private final FrameHost host;
        private final Object lock = new Object();

        private int width, height;
        private boolean sizeDirty = true;
        private boolean running = true;
        private boolean paused;
        private boolean dirty = true;

        private EGL10 egl;
        private EGLDisplay dpy = EGL10.EGL_NO_DISPLAY;
        private EGLContext ctx = EGL10.EGL_NO_CONTEXT;
        private EGLSurface surf = EGL10.EGL_NO_SURFACE;

        // Programas GLSL
        private int groundProg, streetProg, egoProg, routeProg, carProg;

        // Matrices 3D reutilizables
        private final float[] projM = new float[16];
        private final float[] viewM = new float[16];
        private final float[] vpM = new float[16];
        private final float[] modelM = new float[16];
        private final float[] mvpM = new float[16];

        // Buffers geométricos reutilizables (0 asignaciones en renderFrame)
        private FloatBuffer groundBuf;
        private FloatBuffer carBodyBuf;
        private int carBodyVerts;
        private FloatBuffer wheelBuf;
        private int wheelVerts;
        private final float[] wheelX = new float[4];
        private final float[] wheelZ = new float[4];
        private float wheelY, wheelRad;

        private FloatBuffer crossBuf;
        private FloatBuffer egoBuf;
        private FloatBuffer routeBuf;
        private final float[] egoVertsArr = new float[160 * 5]; // (x, y, z, u, v)

        private final SceneState st = new SceneState();

        RenderThread(SurfaceTexture stTex, int w, int h, boolean light, String bodyStyle, String carColor,
                FrameHost host) {
            super("autopilot-gl");
            this.surfaceTex = stTex;
            this.width = Math.max(1, w);
            this.height = Math.max(1, h);
            this.light = light;
            this.bodyStyle = bodyStyle;
            this.carColor = carColor;
            this.host = host;
        }

        void wake() {
            synchronized (lock) {
                dirty = true;
                lock.notifyAll();
            }
        }

        void resize(int w, int h) {
            synchronized (lock) {
                width = Math.max(1, w);
                height = Math.max(1, h);
                sizeDirty = true;
                dirty = true;
                lock.notifyAll();
            }
        }

        void setPaused(boolean p) {
            synchronized (lock) {
                paused = p;
                if (!p)
                    dirty = true;
                lock.notifyAll();
            }
        }

        void stopSafely() {
            synchronized (lock) {
                running = false;
                lock.notifyAll();
            }
            try {
                join(450);
            } catch (InterruptedException ignored) {
            }
        }

        @Override
        public void run() {
            if (!initEGL())
                return;
            try {
                if (!initGL())
                    return;
                long lastNs = SystemClock.elapsedRealtimeNanos();
                while (true) {
                    boolean doResize;
                    int curW, curH;
                    synchronized (lock) {
                        while (running && (paused || !dirty)) {
                            try {
                                lock.wait();
                            } catch (InterruptedException ignored) {
                            }
                        }
                        if (!running)
                            break;
                        dirty = false;
                        doResize = sizeDirty;
                        sizeDirty = false;
                        curW = width;
                        curH = height;
                    }
                    if (doResize)
                        GLES20.glViewport(0, 0, curW, curH);

                    long nowNs = SystemClock.elapsedRealtimeNanos();
                    float dt = (nowNs - lastNs) * 1e-9f;
                    lastNs = nowNs;
                    if (dt < 0.004f || dt > 0.1f)
                        dt = 0.016f;

                    boolean keepGoing = host.fillRenderState(dt, st);
                    renderFrame(curW, curH);
                    egl.eglSwapBuffers(dpy, surf);

                    if (keepGoing) {
                        synchronized (lock) {
                            dirty = true;
                        }
                    } else {
                        lastNs = SystemClock.elapsedRealtimeNanos();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                destroyEGL();
            }
        }

        private boolean initEGL() {
            try {
                egl = (EGL10) EGLContext.getEGL();
                dpy = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
                if (dpy == EGL10.EGL_NO_DISPLAY)
                    return false;
                int[] ver = new int[2];
                if (!egl.eglInitialize(dpy, ver))
                    return false;

                int[] attr8888 = {
                        EGL10.EGL_RENDERABLE_TYPE, 4, // EGL_OPENGL_ES2_BIT
                        EGL10.EGL_RED_SIZE, 8,
                        EGL10.EGL_GREEN_SIZE, 8,
                        EGL10.EGL_BLUE_SIZE, 8,
                        EGL10.EGL_ALPHA_SIZE, 8,
                        EGL10.EGL_DEPTH_SIZE, 16,
                        EGL10.EGL_NONE
                };
                int[] attr565 = {
                        EGL10.EGL_RENDERABLE_TYPE, 4,
                        EGL10.EGL_RED_SIZE, 5,
                        EGL10.EGL_GREEN_SIZE, 6,
                        EGL10.EGL_BLUE_SIZE, 5,
                        EGL10.EGL_DEPTH_SIZE, 16,
                        EGL10.EGL_NONE
                };
                EGLConfig[] configs = new EGLConfig[1];
                int[] num = new int[1];
                if (!egl.eglChooseConfig(dpy, attr8888, configs, 1, num) || num[0] == 0) {
                    if (!egl.eglChooseConfig(dpy, attr565, configs, 1, num) || num[0] == 0)
                        return false;
                }
                int[] ctxAttr = { 0x3098, 2, EGL10.EGL_NONE }; // EGL_CONTEXT_CLIENT_VERSION = 2
                ctx = egl.eglCreateContext(dpy, configs[0], EGL10.EGL_NO_CONTEXT, ctxAttr);
                if (ctx == null || ctx == EGL10.EGL_NO_CONTEXT)
                    return false;

                surf = egl.eglCreateWindowSurface(dpy, configs[0], surfaceTex, null);
                if (surf == null || surf == EGL10.EGL_NO_SURFACE)
                    return false;
                return egl.eglMakeCurrent(dpy, surf, surf, ctx);
            } catch (Throwable t) {
                return false;
            }
        }

        private void destroyEGL() {
            try {
                if (egl != null && dpy != EGL10.EGL_NO_DISPLAY) {
                    egl.eglMakeCurrent(dpy, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);
                    if (surf != EGL10.EGL_NO_SURFACE)
                        egl.eglDestroySurface(dpy, surf);
                    if (ctx != EGL10.EGL_NO_CONTEXT)
                        egl.eglDestroyContext(dpy, ctx);
                    egl.eglTerminate(dpy);
                }
            } catch (Throwable ignored) {
            }
            surf = EGL10.EGL_NO_SURFACE;
            ctx = EGL10.EGL_NO_CONTEXT;
            dpy = EGL10.EGL_NO_DISPLAY;
        }

        private boolean initGL() {
            groundProg = compileProgram(VS_GROUND, FS_GROUND);
            streetProg = compileProgram(VS_STREET, FS_STREET);
            egoProg = compileProgram(VS_EGO, FS_EGO);
            routeProg = compileProgram(VS_ROUTE, FS_ROUTE);
            carProg = compileProgram(VS_CAR, FS_CAR);
            if (groundProg == 0 || streetProg == 0 || egoProg == 0 || carProg == 0)
                return false;

            // Plano de suelo grande (360m × 360m)
            float g = 180f;
            float[] gVerts = {
                    -g, -0.02f, -g, g, -0.02f, -g, -g, -0.02f, g,
                    g, -0.02f, -g, g, -0.02f, g, -g, -0.02f, g
            };
            groundBuf = allocFloats(gVerts.length);
            groundBuf.put(gVerts).position(0);

            // Buffers dinámicos para vías transversales, carril ADAS y ruta activa en rojo claro
            crossBuf = allocFloats(st.crossVerts.length);
            egoBuf = allocFloats(egoVertsArr.length);
            routeBuf = allocFloats(st.routeVerts.length);

            // Construir mallas 3D del vehículo y ruedas una sola vez
            CarMesh3D mesh = CarMesh3D.build(bodyStyle);
            carBodyBuf = allocFloats(mesh.bodyData.length);
            carBodyBuf.put(mesh.bodyData).position(0);
            carBodyVerts = mesh.bodyData.length / 7;

            wheelBuf = allocFloats(mesh.wheelData.length);
            wheelBuf.put(mesh.wheelData).position(0);
            wheelVerts = mesh.wheelData.length / 7;
            System.arraycopy(mesh.wheelX, 0, wheelX, 0, 4);
            System.arraycopy(mesh.wheelZ, 0, wheelZ, 0, 4);
            wheelY = mesh.wheelY;
            wheelRad = mesh.wheelRad;

            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthFunc(GLES20.GL_LEQUAL);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            return true;
        }

        private void renderFrame(int w, int h) {
            int bg = Autopilot.base(light);
            float bgR = Color.red(bg) / 255f;
            float bgG = Color.green(bg) / 255f;
            float bgB = Color.blue(bg) / 255f;

            GLES20.glClearColor(bgR, bgG, bgB, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

            // 1. Cámara 3D dinámica estilo Tesla FSD
            float aspect = Math.max(0.4f, w / (float) Math.max(1, h));
            float fov = 43f + st.camSpeedZoom * 5.5f;
            Matrix.perspectiveM(projM, 0, fov, aspect, 0.5f, 225f);

            float carYawDeg = Math.max(-10f, Math.min(10f, -st.smoothYaw * 0.24f));
            float carRollDeg = Math.max(-3.8f, Math.min(3.8f, st.smoothYaw * 0.12f));
            float carPitchDeg = st.decelFrac * 2.2f - st.camSpeedZoom * 0.8f;
            float carShiftX = Math.max(-0.65f, Math.min(0.65f, st.smoothYaw * 0.018f));

            float camX = -st.camAheadShift * 1.45f + carShiftX * 0.5f;
            float camY = 3.30f + st.camSpeedZoom * 0.45f;
            float camZ = 6.70f + st.camSpeedZoom * 1.20f;
            float lookX = st.camAheadShift * 5.8f;
            float lookY = 1.32f;
            float lookZ = -26.0f;

            Matrix.setLookAtM(viewM, 0, camX, camY, camZ, lookX, lookY, lookZ, 0f, 1f, 0f);
            Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0);

            // 2. Suelo 3D + sombra suave del vehículo + reflejo de freno + faros nocturnos
            drawGround(bgR, bgG, bgB, carShiftX, carYawDeg);

            // 3. Calles transversales, derivaciones e intersecciones en 3D con antialiasing
            // por shader
            if (st.crossVertCount >= 3) {
                drawCrossStreets(bgR, bgG, bgB);
            }

            // 4. Carril principal ADAS luminoso + rieles azules con bloom + pasos
            // peatonales 3D
            if (st.mainCount >= 2) {
                drawEgoLane(bgR, bgG, bgB);
            }

            // 4b. Calles de la ruta activa/calculada resaltadas en rojo claro 3D (incluye giros e intersecciones)
            if (st.routeVertCount >= 3) {
                drawRouteRibbon(bgR, bgG, bgB);
            }

            // 5. Vehículo 3D esculpido + 4 ruedas animadas (giro + dirección)
            if (st.show3DCar) {
                draw3DCar(bgR, bgG, bgB, camX, camY, camZ, carShiftX, carYawDeg, carRollDeg, carPitchDeg);
            }
        }

        private void drawGround(float bgR, float bgG, float bgB, float carX, float carYawDeg) {
            GLES20.glUseProgram(groundProg);
            GLES20.glDepthMask(false);

            int aPos = GLES20.glGetAttribLocation(groundProg, "aPos");
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(groundProg, "uVP"), 1, false, vpM, 0);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(groundProg, "uFogColor"), bgR, bgG, bgB);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uLightMode"), light ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uScroll"), st.scrollMeters);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(groundProg, "uCarXZ"), carX, 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uCarYaw"), (float) Math.toRadians(carYawDeg));
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uBrake"), st.braking ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uShowCarFx"), 1f);
            float wet = (st.weatherMode == 5 || st.weatherMode == 6) ? 1f : 0f;
            float fogMult = st.weatherMode == 4 ? 1.85f : (st.weatherMode == 5 || st.weatherMode == 6 ? 1.25f : 1f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uWet"), wet);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProg, "uFogMult"), fogMult);

            groundBuf.position(0);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, groundBuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDepthMask(true);
        }

        private void drawCrossStreets(float bgR, float bgG, float bgB) {
            GLES20.glUseProgram(streetProg);
            GLES20.glDepthMask(false);

            int count = Math.min(st.crossVertCount, st.crossVerts.length / 6);
            crossBuf.position(0);
            crossBuf.put(st.crossVerts, 0, count * 6);
            crossBuf.position(0);

            int stride = 24;
            int aPos = GLES20.glGetAttribLocation(streetProg, "aPos");
            int aUV = GLES20.glGetAttribLocation(streetProg, "aUV");
            int aFlag = GLES20.glGetAttribLocation(streetProg, "aFlag");

            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(streetProg, "uVP"), 1, false, vpM, 0);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(streetProg, "uFogColor"), bgR, bgG, bgB);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(streetProg, "uLightMode"), light ? 1f : 0f);

            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glEnableVertexAttribArray(aUV);
            GLES20.glEnableVertexAttribArray(aFlag);
            crossBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, crossBuf);
            crossBuf.position(3);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, stride, crossBuf);
            crossBuf.position(5);
            GLES20.glVertexAttribPointer(aFlag, 1, GLES20.GL_FLOAT, false, stride, crossBuf);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);

            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aUV);
            GLES20.glDisableVertexAttribArray(aFlag);
            GLES20.glDepthMask(true);
        }

        private void drawEgoLane(float bgR, float bgG, float bgB) {
            int n = Math.min(st.mainCount, 36);
            if (n < 2)
                return;
            float laneHalfW = st.currentLanes >= 3 ? 3.55f : 3.05f;
            float ribbonHalfW = laneHalfW * 1.38f; // margen exterior suave para el halo azul de los rieles

            int o = 0;
            float accV = 0f;
            for (int i = 0; i < n; i++) {
                float x = st.mainX[i];
                float zFwd = st.mainZ[i]; // positivo hacia adelante
                float wz = -zFwd; // OpenGL: -Z hacia adelante
                if (i > 0) {
                    float dx = x - st.mainX[i - 1];
                    float dz = zFwd - st.mainZ[i - 1];
                    accV += (float) Math.sqrt(dx * dx + dz * dz);
                }
                // Tangente suavizada para ancho perpendicular limpio en curvas
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                float tx = st.mainX[i1] - st.mainX[i0];
                float tz = -(st.mainZ[i1] - st.mainZ[i0]);
                float tl = (float) Math.sqrt(tx * tx + tz * tz);
                float nx = tl > 1e-4f ? -tz / tl : 1f;
                float nz = tl > 1e-4f ? tx / tl : 0f;
                if (nx < 0) {
                    nx = -nx;
                    nz = -nz;
                }

                // Izquierda (u = -1.38) y Derecha (u = +1.38)
                egoVertsArr[o++] = x - nx * ribbonHalfW;
                egoVertsArr[o++] = 0.028f;
                egoVertsArr[o++] = wz - nz * ribbonHalfW;
                egoVertsArr[o++] = -1.38f;
                egoVertsArr[o++] = zFwd;

                egoVertsArr[o++] = x + nx * ribbonHalfW;
                egoVertsArr[o++] = 0.028f;
                egoVertsArr[o++] = wz + nz * ribbonHalfW;
                egoVertsArr[o++] = 1.38f;
                egoVertsArr[o++] = zFwd;
            }
            int vertCount = n * 2;
            egoBuf.position(0);
            egoBuf.put(egoVertsArr, 0, o);
            egoBuf.position(0);

            GLES20.glUseProgram(egoProg);
            GLES20.glDepthMask(false);

            int aPos = GLES20.glGetAttribLocation(egoProg, "aPos");
            int aUV = GLES20.glGetAttribLocation(egoProg, "aUV");
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(egoProg, "uVP"), 1, false, vpM, 0);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(egoProg, "uFogColor"), bgR, bgG, bgB);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(egoProg, "uLightMode"), light ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(egoProg, "uScroll"), st.scrollMeters);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(egoProg, "uOverspeed"), st.overspeed ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(egoProg, "uLanes"), (float) st.currentLanes);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(egoProg, "uCrossZ"),
                    st.crosswalkCount > 0 ? st.crosswalkZ[0] : -999f,
                    st.crosswalkCount > 1 ? st.crosswalkZ[1] : -999f,
                    st.crosswalkCount > 2 ? st.crosswalkZ[2] : -999f);

            int stride = 20;
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glEnableVertexAttribArray(aUV);
            egoBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, egoBuf);
            egoBuf.position(3);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, stride, egoBuf);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, vertCount);

            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aUV);
            GLES20.glDepthMask(true);
        }

        private void drawRouteRibbon(float bgR, float bgG, float bgB) {
            if (routeProg == 0)
                return;
            int count = Math.min(st.routeVertCount, st.routeVerts.length / 5);
            if (count < 3)
                return;
            routeBuf.position(0);
            routeBuf.put(st.routeVerts, 0, count * 5);
            routeBuf.position(0);

            GLES20.glUseProgram(routeProg);
            GLES20.glDepthMask(false);

            int stride = 20;
            int aPos = GLES20.glGetAttribLocation(routeProg, "aPos");
            int aUV = GLES20.glGetAttribLocation(routeProg, "aUV");
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(routeProg, "uVP"), 1, false, vpM, 0);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(routeProg, "uFogColor"), bgR, bgG, bgB);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(routeProg, "uLightMode"), light ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(routeProg, "uScroll"), st.scrollMeters);

            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glEnableVertexAttribArray(aUV);
            routeBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, routeBuf);
            routeBuf.position(3);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, stride, routeBuf);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);

            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aUV);
            GLES20.glDepthMask(true);
        }

        private void draw3DCar(float bgR, float bgG, float bgB, float camX, float camY, float camZ,
                float carX, float yawDeg, float rollDeg, float pitchDeg) {
            GLES20.glUseProgram(carProg);
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);

            int[] pal = paintRgb(carColor);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(carProg, "uPaint"), pal[0] / 255f, pal[1] / 255f,
                    pal[2] / 255f);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(carProg, "uCamPos"), camX, camY, camZ);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(carProg, "uFogColor"), bgR, bgG, bgB);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(carProg, "uLightMode"), light ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(carProg, "uBrake"), st.braking ? 1f : 0f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(carProg, "uBlinkL"), st.blinkL);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(carProg, "uBlinkR"), st.blinkR);

            int aPos = GLES20.glGetAttribLocation(carProg, "aPos");
            int aNorm = GLES20.glGetAttribLocation(carProg, "aNorm");
            int aMat = GLES20.glGetAttribLocation(carProg, "aMat");
            int uMVP = GLES20.glGetUniformLocation(carProg, "uMVP");
            int uModel = GLES20.glGetUniformLocation(carProg, "uModel");

            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glEnableVertexAttribArray(aNorm);
            GLES20.glEnableVertexAttribArray(aMat);

            // 1. Carrocería principal 3D (con inclinación, cabeceo y giro suaves)
            Matrix.setIdentityM(modelM, 0);
            Matrix.translateM(modelM, 0, carX, 0f, 0f);
            Matrix.rotateM(modelM, 0, yawDeg, 0f, 1f, 0f);
            Matrix.rotateM(modelM, 0, rollDeg, 0f, 0f, 1f);
            Matrix.rotateM(modelM, 0, pitchDeg, 1f, 0f, 0f);
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0);

            GLES20.glUniformMatrix4fv(uMVP, 1, false, mvpM, 0);
            GLES20.glUniformMatrix4fv(uModel, 1, false, modelM, 0);

            int stride = 28;
            carBodyBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, carBodyBuf);
            carBodyBuf.position(3);
            GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, stride, carBodyBuf);
            carBodyBuf.position(6);
            GLES20.glVertexAttribPointer(aMat, 1, GLES20.GL_FLOAT, false, stride, carBodyBuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, carBodyVerts);

            // 2. Las 4 ruedas 3D independientes (todas giran por km/h; delanteras doblan
            // con el volante)
            wheelBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, wheelBuf);
            wheelBuf.position(3);
            GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, stride, wheelBuf);
            wheelBuf.position(6);
            GLES20.glVertexAttribPointer(aMat, 1, GLES20.GL_FLOAT, false, stride, wheelBuf);

            for (int wi = 0; wi < 4; wi++) {
                boolean isFront = wi < 2;
                Matrix.setIdentityM(modelM, 0);
                Matrix.translateM(modelM, 0, carX, 0f, 0f);
                Matrix.rotateM(modelM, 0, yawDeg, 0f, 1f, 0f);
                Matrix.translateM(modelM, 0, wheelX[wi], wheelY, wheelZ[wi]);
                if (isFront)
                    Matrix.rotateM(modelM, 0, -st.steerWheelDeg, 0f, 1f, 0f);
                Matrix.rotateM(modelM, 0, -st.wheelRotDeg, 1f, 0f, 0f);
                Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0);

                GLES20.glUniformMatrix4fv(uMVP, 1, false, mvpM, 0);
                GLES20.glUniformMatrix4fv(uModel, 1, false, modelM, 0);
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, wheelVerts);
            }

            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aNorm);
            GLES20.glDisableVertexAttribArray(aMat);
        }

        private static int[] paintRgb(String id) {
            if ("white".equals(id))
                return new int[] { 236, 240, 247 };
            if ("obsidian".equals(id))
                return new int[] { 42, 47, 56 };
            if ("blue".equals(id))
                return new int[] { 42, 122, 224 };
            if ("red".equals(id))
                return new int[] { 214, 42, 48 };
            if ("emerald".equals(id))
                return new int[] { 32, 166, 120 };
            return new int[] { 184, 194, 208 }; // Plata titanio metálico
        }

        private static FloatBuffer allocFloats(int count) {
            return ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }

        private static int compileProgram(String vs, String fs) {
            int v = compileShader(GLES20.GL_VERTEX_SHADER, vs);
            int f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs);
            if (v == 0 || f == 0)
                return 0;
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, v);
            GLES20.glAttachShader(p, f);
            GLES20.glLinkProgram(p);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
            GLES20.glDeleteShader(v);
            GLES20.glDeleteShader(f);
            if (ok[0] == 0) {
                GLES20.glDeleteProgram(p);
                return 0;
            }
            return p;
        }

        private static int compileShader(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) {
                GLES20.glDeleteShader(s);
                return 0;
            }
            return s;
        }
    }

    // ───────────────────────── Shaders GLSL (OpenGL ES 2.0)
    // ─────────────────────────

    // 1. Suelo 3D + sombra suave bajo el chasis + reflejo de freno + conos de faros
    // nocturnos
    private static final String VS_GROUND = "uniform mat4 uVP;\n" +
            "attribute vec3 aPos;\n" +
            "varying vec3 vWorld;\n" +
            "void main() {\n" +
            "  vWorld = aPos;\n" +
            "  gl_Position = uVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS_GROUND = "precision mediump float;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uLightMode;\n" +
            "uniform float uScroll;\n" +
            "uniform vec2 uCarXZ;\n" +
            "uniform float uCarYaw;\n" +
            "uniform float uBrake;\n" +
            "uniform float uShowCarFx;\n" +
            "uniform float uWet;\n" +
            "uniform float uFogMult;\n" +
            "varying vec3 vWorld;\n" +
            "void main() {\n" +
            "  float dist = length(vWorld.xz);\n" +
            "  // Suelo cerámico limpio (ligeramente más húmedo/reflejante si llueve)\n" +
            "  vec3 floorCol = mix(uFogColor, uFogColor * mix(vec3(0.84, 0.88, 0.96), vec3(0.92, 0.94, 0.97), uLightMode), uWet * 0.55);\n"
            +
            "  // Coordenadas locales del vehículo para sombra realista, faros nocturnos y reflejo de freno\n" +
            "  vec2 d = vWorld.xz - uCarXZ;\n" +
            "  float cs = cos(-uCarYaw), sn = sin(-uCarYaw);\n" +
            "  vec2 loc = vec2(d.x * cs - d.y * sn, d.x * sn + d.y * cs);\n" +
            "  if (uShowCarFx > 0.5) {\n" +
            "    // Sombra de contacto suave y realista justo debajo del carro\n" +
            "    float sh = length(vec2(loc.x / 1.38, loc.y / 2.55));\n" +
            "    float shadow = 1.0 - smoothstep(0.45, 1.15, sh);\n" +
            "    floorCol *= mix(1.0, mix(0.20, 0.72, uLightMode), shadow);\n" +
            "    // Conos sutiles de faros delanteros en modo oscuro\n" +
            "    if (uLightMode < 0.5 && loc.y < -1.8) {\n" +
            "      float fwd = -loc.y - 1.8;\n" +
            "      float beamW = 0.90 + fwd * 0.22;\n" +
            "      float bL = exp(-pow((loc.x + 0.65 + fwd * 0.08) / beamW, 2.0));\n" +
            "      float bR = exp(-pow((loc.x - 0.65 - fwd * 0.08) / beamW, 2.0));\n" +
            "      float atten = smoothstep(30.0, 1.0, fwd) * smoothstep(0.0, 1.8, fwd);\n" +
            "      floorCol += vec3(0.18, 0.22, 0.28) * (bL + bR) * atten * (0.48 + uWet * 0.28);\n" +
            "    }\n" +
            "    // Reflejo rojo discreto detrás del parachoques al frenar (más notorio sobre asfalto mojado)\n" +
            "    if (uBrake > 0.1 && loc.y > 1.7) {\n" +
            "      float bk = exp(-pow(loc.x / 1.35, 2.0)) * exp(-pow((loc.y - 2.55) / (1.15 + uWet * 0.8), 2.0));\n" +
            "      floorCol += vec3(0.42, 0.05, 0.05) * bk * uBrake * (1.0 - uLightMode * 0.65 + uWet * 0.45);\n" +
            "    }\n" +
            "  }\n" +
            "  float fog = clamp(1.0 - exp(-pow(dist * 0.0135 * uFogMult, 2.0)), 0.0, 1.0);\n" +
            "  vec3 col = mix(floorCol, uFogColor, fog);\n" +
            "  gl_FragColor = vec4(col, 1.0);\n" +
            "}\n";

    // 2. Calles transversales y derivaciones 3D en estética arquitectónica limpia
    // (cerámico / grafito)
    private static final String VS_STREET = "uniform mat4 uVP;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec2 aUV;\n" +
            "attribute float aFlag;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "varying float vFlag;\n" +
            "void main() {\n" +
            "  vUV = aUV;\n" +
            "  vDist = length(aPos.xz);\n" +
            "  vFlag = aFlag;\n" +
            "  gl_Position = uVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS_STREET = "precision mediump float;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uLightMode;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "varying float vFlag;\n" +
            "void main() {\n" +
            "  float au = abs(vUV.x);\n" +
            "  // Calzada sutil en tono cerámico-gris (claro) o pizarra limpia (oscuro)\n" +
            "  vec3 asph = mix(vec3(0.11, 0.13, 0.17), vec3(0.81, 0.83, 0.86), uLightMode);\n" +
            "  asph *= (1.0 - au * 0.06);\n" +
            "  // Líneas de borde elegantes y definidas (mayor contraste solo en modo claro)\n" +
            "  float edge = smoothstep(0.84, 0.91, au) * smoothstep(1.0, 0.95, au);\n" +
            "  vec3 edgeCol = mix(vec3(0.42, 0.47, 0.56), vec3(0.22, 0.27, 0.36), uLightMode);\n" +
            "  vec3 col = mix(asph, edgeCol, edge * mix(0.90, 0.96, uLightMode));\n" +
            "  if (vFlag > 0.5) {\n" +
            "    float centerLine = (1.0 - smoothstep(0.022, 0.052, au)) * step(0.45, fract(vUV.y / 7.5));\n" +
            "    col = mix(col, mix(vec3(0.55, 0.60, 0.70), vec3(0.20, 0.25, 0.35), uLightMode), centerLine * mix(0.45, 0.88, uLightMode));\n"
            +
            "  }\n" +
            "  float fog = clamp(1.0 - exp(-pow(vDist * 0.0145, 2.0)), 0.0, 1.0);\n" +
            "  float alpha = smoothstep(1.0, 0.94, au) * (1.0 - fog * 0.98);\n" +
            "  gl_FragColor = vec4(mix(col, uFogColor, fog * 0.85), alpha);\n" +
            "}\n";

    // 3. Carril principal minimalista estilo EV (líneas convergentes discontinuas
    // limpias + superficie sutil)
    private static final String VS_EGO = "uniform mat4 uVP;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec2 aUV;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "void main() {\n" +
            "  vUV = aUV;\n" +
            "  vDist = length(aPos.xz);\n" +
            "  gl_Position = uVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS_EGO = "precision mediump float;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uLightMode;\n" +
            "uniform float uScroll;\n" +
            "uniform float uOverspeed;\n" +
            "uniform float uLanes;\n" +
            "uniform vec3 uCrossZ;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "void main() {\n" +
            "  float au = abs(vUV.x);\n" +
            "  float z = vUV.y;\n" +
            "  // Superficie de carril ultra limpia (ligeramente más definida en claro para resaltar señalización)\n" +
            "  float inside = 1.0 - smoothstep(0.92, 0.99, au);\n" +
            "  vec3 surfCol = mix(vec3(0.10, 0.125, 0.165), vec3(0.80, 0.825, 0.865), uLightMode);\n" +
            "  // Rieles laterales largos discontinuos (grafito-pizarra oscuro en claro, plata-azul intacto en oscuro)\n"
            +
            "  float dRail = abs(au - 0.95);\n" +
            "  float railLine = exp(-pow(dRail * 34.0, 2.0));\n" +
            "  // Tramos largos con pequeña pausa periódica (fiel a las líneas de la imagen adjunta)\n" +
            "  float railDash = smoothstep(0.14, 0.20, fract((z + uScroll) / 22.0));\n" +
            "  vec3 railCol = uOverspeed > 0.5 ? vec3(0.92, 0.28, 0.26)\n" +
            "               : mix(vec3(0.56, 0.63, 0.75), vec3(0.16, 0.21, 0.30), uLightMode);\n" +
            "  // Guiones interiores de división de carril (alta legibilidad en modo claro, igual en oscuro)\n" +
            "  float dashPhase = step(0.52, fract((z + uScroll) / 14.0));\n" +
            "  float innerDash = (uLanes > 2.5 ? exp(-pow(abs(au - 0.36) * 30.0, 2.0)) : 0.0) * dashPhase * mix(0.42, 0.88, uLightMode);\n" +
            "  // Pasos peatonales / paso cebra (nítidos en modo claro, igual en oscuro)\n" +
            "  float cw = 0.0;\n" +
            "  if (au < 0.84) {\n" +
            "    float stripes = step(0.45, fract((vUV.x + 1.0) * 3.0));\n" +
            "    float c0 = step(abs(z - uCrossZ.x), 1.15);\n" +
            "    float c1 = step(abs(z - uCrossZ.y), 1.15);\n" +
            "    float c2 = step(abs(z - uCrossZ.z), 1.15);\n" +
            "    cw = max(c0, max(c1, c2)) * stripes * mix(0.40, 0.92, uLightMode);\n" +
            "  }\n" +
            "  vec3 markCol = mix(vec3(0.75, 0.80, 0.88), vec3(0.18, 0.23, 0.33), uLightMode);\n" +
            "  float markAmt = clamp(innerDash + cw, 0.0, mix(0.72, 0.95, uLightMode));\n" +
            "  vec3 col = mix(surfCol, markCol, markAmt);\n" +
            "  float railMask = railLine * (0.25 + 0.75 * railDash);\n" +
            "  col = mix(col, railCol, clamp(railMask * 1.15, 0.0, 1.0));\n" +
            "  float fog = clamp(1.0 - exp(-pow(vDist * 0.0155, 2.0)), 0.0, 1.0);\n" +
            "  float rearFade = smoothstep(-9.0, -3.5, z);\n" +
            "  float baseAlpha = inside * mix(0.48, 0.56, uLightMode);\n" +
            "  float markAlpha = markAmt * uLightMode * 0.92;\n" +
            "  float alpha = clamp(max(max(baseAlpha, markAlpha), railMask * 0.95), 0.0, 1.0) * (1.0 - fog) * rearFade;\n" +
            "  gl_FragColor = vec4(mix(col, uFogColor, fog * 0.75), alpha);\n" +
            "}\n";

    // 3b. Corredor 3D de ruta activa/calculada en rojo claro luminoso sobre las calles a seguir
    private static final String VS_ROUTE = "uniform mat4 uVP;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec2 aUV;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "varying float vWorldZ;\n" +
            "void main() {\n" +
            "  vUV = aUV;\n" +
            "  vDist = length(aPos.xz);\n" +
            "  vWorldZ = aPos.z;\n" +
            "  gl_Position = uVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS_ROUTE = "precision mediump float;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uLightMode;\n" +
            "uniform float uScroll;\n" +
            "varying vec2 vUV;\n" +
            "varying float vDist;\n" +
            "varying float vWorldZ;\n" +
            "void main() {\n" +
            "  float au = abs(vUV.x);\n" +
            "  vec3 baseCol = mix(vec3(1.00, 0.43, 0.45), vec3(0.97, 0.36, 0.39), uLightMode);\n" +
            "  float edgeBand = smoothstep(0.76, 0.90, au) * (1.0 - smoothstep(0.93, 1.00, au));\n" +
            "  vec3 edgeCol = mix(vec3(1.00, 0.64, 0.66), vec3(0.94, 0.24, 0.28), uLightMode);\n" +
            "  float chevPhase = fract((vUV.y + au * 2.2 - uScroll * 1.15) / 11.5);\n" +
            "  float chev = smoothstep(0.08, 0.16, chevPhase) * (1.0 - smoothstep(0.24, 0.34, chevPhase));\n" +
            "  chev *= (1.0 - smoothstep(0.30, 0.50, au));\n" +
            "  vec3 chevCol = mix(vec3(1.00, 0.88, 0.89), vec3(1.00, 0.94, 0.95), uLightMode);\n" +
            "  vec3 col = mix(baseCol, edgeCol, edgeBand * 0.88);\n" +
            "  col = mix(col, chevCol, chev * 0.42);\n" +
            "  float fog = clamp(1.0 - exp(-pow(vDist * 0.0142, 2.0)), 0.0, 1.0);\n" +
            "  float rearFade = 1.0 - smoothstep(3.5, 9.5, vWorldZ);\n" +
            "  float bodyMask = 1.0 - smoothstep(0.90, 1.0, au);\n" +
            "  float fillAlpha = mix(0.62, 0.56, uLightMode);\n" +
            "  float alpha = clamp(max(bodyMask * fillAlpha, edgeBand * 0.92), 0.0, 1.0) * (1.0 - fog * 0.96) * rearFade;\n" +
            "  gl_FragColor = vec4(mix(col, uFogColor, fog * 0.72), alpha);\n" +
            "}\n";

    // 4. Vehículo 3D con iluminación metálica automotriz (Fresnel + doble especular
    // + vidrio + LEDs)
    private static final String VS_CAR = "uniform mat4 uMVP;\n" +
            "uniform mat4 uModel;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec3 aNorm;\n" +
            "attribute float aMat;\n" +
            "varying vec3 vWorldPos;\n" +
            "varying vec3 vWorldNorm;\n" +
            "varying float vMat;\n" +
            "void main() {\n" +
            "  vec4 wp = uModel * vec4(aPos, 1.0);\n" +
            "  vWorldPos = wp.xyz;\n" +
            "  vWorldNorm = normalize((uModel * vec4(aNorm, 0.0)).xyz);\n" +
            "  vMat = aMat;\n" +
            "  gl_Position = uMVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS_CAR = "precision mediump float;\n" +
            "uniform vec3 uPaint;\n" +
            "uniform vec3 uCamPos;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uLightMode;\n" +
            "uniform float uBrake;\n" +
            "uniform float uBlinkL;\n" +
            "uniform float uBlinkR;\n" +
            "varying vec3 vWorldPos;\n" +
            "varying vec3 vWorldNorm;\n" +
            "varying float vMat;\n" +
            "void main() {\n" +
            "  vec3 N = normalize(vWorldNorm);\n" +
            "  vec3 V = normalize(uCamPos - vWorldPos);\n" +
            "  vec3 L1 = normalize(vec3(0.35, 0.88, 0.35));\n" +
            "  vec3 L2 = normalize(vec3(-0.55, 0.45, -0.65));\n" +
            "  float ndl1 = max(dot(N, L1), 0.0);\n" +
            "  float ndl2 = max(dot(N, L2), 0.0);\n" +
            "  float fres = pow(1.0 - max(dot(N, V), 0.0), 3.0);\n" +
            "  vec3 H1 = normalize(L1 + V);\n" +
            "  float spec1 = pow(max(dot(N, H1), 0.0), 42.0);\n" +
            "  float specSoft = pow(max(dot(N, H1), 0.0), 10.0);\n" +
            "  vec3 skyCol = mix(vec3(0.28, 0.44, 0.62), vec3(0.92, 0.96, 1.0), uLightMode);\n" +
            "  vec3 col;\n" +
            "  if (vMat < 0.5) {\n" +
            "    // Pintura automotriz metálica con barniz especular y reflejo Fresnel\n" +
            "    vec3 amb = uPaint * (0.28 + 0.20 * N.y + 0.12 * uLightMode);\n" +
            "    col = amb + uPaint * (ndl1 * 0.66 + ndl2 * 0.24) + mix(uPaint, vec3(1.0), 0.55) * specSoft * 0.22 + vec3(1.0) * spec1 * 0.65 + skyCol * fres * 0.48;\n"
            +
            "  } else if (vMat < 1.5) {\n" +
            "    // Techo panorámico y vidrios ahumados reflectantes\n" +
            "    vec3 glassBase = vec3(0.045, 0.06, 0.09);\n" +
            "    float refl = smoothstep(-0.1, 0.8, reflect(-V, N).y);\n" +
            "    col = glassBase + skyCol * (0.14 + refl * 0.26 + fres * 0.55) + vec3(1.0) * spec1 * 0.95;\n" +
            "  } else if (vMat < 2.5) {\n" +
            "    // Neumáticos, difusor y molduras mate oscuras\n" +
            "    col = vec3(0.08, 0.09, 0.11) * (0.45 + ndl1 * 0.75 + fres * 0.25);\n" +
            "  } else if (vMat < 3.5) {\n" +
            "    // Visor trasero ahumado continuo (fiel al estilo EV de lujo; se ilumina rojo al frenar)\n" +
            "    vec3 idleTail = mix(vec3(0.58, 0.08, 0.08), vec3(0.16, 0.17, 0.20), uLightMode);\n" +
            "    col = mix(idleTail, vec3(0.95, 0.22, 0.18), uBrake);\n" +
            "  } else if (vMat < 4.5) {\n" +
            "    // Direccional LED izquierda\n" +
            "    col = mix(vec3(0.20, 0.16, 0.12), vec3(1.0, 0.66, 0.05), uBlinkL);\n" +
            "  } else if (vMat < 5.5) {\n" +
            "    // Direccional LED derecha\n" +
            "    col = mix(vec3(0.20, 0.16, 0.12), vec3(1.0, 0.66, 0.05), uBlinkR);\n" +
            "  } else {\n" +
            "    // Rines de aleación metálica\n" +
            "    col = vec3(0.68, 0.72, 0.78) * (0.35 + ndl1 * 0.65) + vec3(1.0) * spec1 * 0.5;\n" +
            "  }\n" +
            "  // Sutil rebote de luz de estudio en la parte baja del chasis\n" +
            "  float underBounce = clamp(1.0 - vWorldPos.y * 1.4, 0.0, 1.0) * max(0.0, -N.y * 0.5 + 0.5);\n" +
            "  col += mix(vec3(0.08, 0.10, 0.14), vec3(0.10, 0.11, 0.13), uLightMode) * underBounce * 0.35;\n" +
            "  gl_FragColor = vec4(col, 1.0);\n" +
            "}\n";

    // ───────────────────────── Generador de Malla 3D Esculpida (5 carrocerías + 4
    // ruedas) ─────────────────────────

    private static final class CarMesh3D {
        final float[] bodyData; // 7 floats/vert: x, y, z, nx, ny, nz, mat
        final float[] wheelData; // 7 floats/vert
        final float[] wheelX;
        final float[] wheelZ;
        final float wheelY;
        final float wheelRad;

        private CarMesh3D(float[] bodyData, float[] wheelData, float[] wx, float[] wz, float wy, float wr) {
            this.bodyData = bodyData;
            this.wheelData = wheelData;
            this.wheelX = wx;
            this.wheelZ = wz;
            this.wheelY = wy;
            this.wheelRad = wr;
        }

        static CarMesh3D build(String style) {
            boolean isSuv = "suv".equals(style);
            boolean isHatch = "hatch".equals(style);
            boolean isPickup = "pickup".equals(style);
            boolean isSport = "sport".equals(style);

            float hw = isSport ? 0.99f : isSuv || isPickup ? 0.98f : 0.93f;
            float roofH = isSuv ? 1.56f : isPickup ? 1.58f : isSport ? 1.18f : isHatch ? 1.40f : 1.34f;
            float beltH = isSuv || isPickup ? 0.94f : isSport ? 0.74f : 0.82f;
            float groundH = isSuv || isPickup ? 0.28f : isSport ? 0.17f : 0.21f;

            // Estaciones longitudinales (Z negativo = frente del carro, Z positivo = parte
            // trasera)
            // {z, anchoFactor, altoBajo, altoBelt, altoTecho, anchoTechoFactor,
            // matTecho(0=pintura,1=vidrio,2=platón)}
            float[][] st;
            if (isPickup) {
                st = new float[][] {
                        { -2.32f, 0.78f, groundH + 0.08f, beltH - 0.14f, beltH - 0.12f, 0.62f, 0f },
                        { -2.10f, 0.96f, groundH, beltH - 0.04f, beltH - 0.02f, 0.82f, 0f },
                        { -1.30f, 1.00f, groundH, beltH, beltH + 0.04f, 0.86f, 0f },
                        { -0.95f, 1.00f, groundH, beltH, beltH + 0.06f, 0.86f, 1f },
                        { -0.45f, 0.99f, groundH, beltH, roofH, 0.74f, 1f },
                        { 0.35f, 0.99f, groundH, beltH, roofH, 0.74f, 0f },
                        { 0.55f, 1.00f, groundH, beltH, roofH - 0.04f, 0.74f, 1f },
                        { 0.68f, 1.00f, groundH, beltH, beltH + 0.02f, 0.84f, 2f },
                        { 1.95f, 1.00f, groundH, beltH, beltH + 0.02f, 0.84f, 2f },
                        { 2.34f, 0.94f, groundH + 0.04f, beltH - 0.02f, beltH - 0.02f, 0.82f, 0f },
                        { 2.40f, 0.84f, groundH + 0.10f, beltH - 0.12f, beltH - 0.12f, 0.72f, 0f }
                };
            } else if (isSuv) {
                st = new float[][] {
                        { -2.28f, 0.76f, groundH + 0.06f, beltH - 0.16f, beltH - 0.14f, 0.60f, 0f },
                        { -2.02f, 0.96f, groundH, beltH - 0.04f, beltH - 0.02f, 0.82f, 0f },
                        { -1.22f, 1.00f, groundH, beltH, beltH + 0.04f, 0.86f, 0f },
                        { -0.52f, 1.00f, groundH, beltH + 0.02f, roofH, 0.74f, 1f },
                        { 0.65f, 1.00f, groundH, beltH + 0.03f, roofH, 0.74f, 1f },
                        { 1.55f, 0.99f, groundH, beltH + 0.04f, roofH - 0.04f, 0.72f, 1f },
                        { 2.08f, 0.96f, groundH + 0.02f, beltH + 0.02f, beltH + 0.12f, 0.82f, 1f },
                        { 2.26f, 0.88f, groundH + 0.08f, beltH - 0.08f, beltH - 0.08f, 0.74f, 0f }
                };
            } else if (isHatch) {
                st = new float[][] {
                        { -2.06f, 0.74f, groundH + 0.05f, beltH - 0.14f, beltH - 0.12f, 0.58f, 0f },
                        { -1.80f, 0.96f, groundH, beltH - 0.04f, beltH - 0.02f, 0.80f, 0f },
                        { -1.08f, 1.00f, groundH, beltH, beltH + 0.04f, 0.84f, 0f },
                        { -0.38f, 1.00f, groundH, beltH + 0.02f, roofH, 0.72f, 1f },
                        { 0.72f, 1.00f, groundH, beltH + 0.04f, roofH - 0.02f, 0.70f, 1f },
                        { 1.48f, 0.98f, groundH, beltH + 0.05f, roofH - 0.10f, 0.68f, 1f },
                        { 1.92f, 0.94f, groundH + 0.03f, beltH + 0.02f, beltH + 0.08f, 0.80f, 1f },
                        { 2.06f, 0.85f, groundH + 0.09f, beltH - 0.09f, beltH - 0.09f, 0.72f, 0f }
                };
            } else if (isSport) {
                st = new float[][] {
                        { -2.28f, 0.72f, groundH + 0.04f, beltH - 0.18f, beltH - 0.16f, 0.54f, 0f },
                        { -1.95f, 0.95f, groundH, beltH - 0.06f, beltH - 0.04f, 0.78f, 0f },
                        { -1.10f, 0.99f, groundH, beltH, beltH + 0.04f, 0.82f, 0f },
                        { -0.30f, 0.98f, groundH, beltH + 0.02f, roofH, 0.66f, 1f },
                        { 0.52f, 1.02f, groundH, beltH + 0.05f, roofH - 0.02f, 0.62f, 1f },
                        { 1.38f, 1.03f, groundH, beltH + 0.07f, beltH + 0.16f, 0.74f, 1f },
                        { 2.05f, 0.96f, groundH + 0.02f, beltH + 0.04f, beltH + 0.06f, 0.82f, 0f },
                        { 2.22f, 0.86f, groundH + 0.07f, beltH - 0.08f, beltH - 0.08f, 0.74f, 0f }
                };
            } else {
                // Sedán Fastback estilo Tesla Model 3 / Model S
                st = new float[][] {
                        { -2.26f, 0.74f, groundH + 0.05f, beltH - 0.18f, beltH - 0.16f, 0.56f, 0f },
                        { -1.96f, 0.96f, groundH, beltH - 0.06f, beltH - 0.04f, 0.80f, 0f },
                        { -1.14f, 1.00f, groundH, beltH, beltH + 0.04f, 0.84f, 0f },
                        { -0.38f, 1.00f, groundH, beltH + 0.02f, roofH, 0.70f, 1f },
                        { 0.48f, 1.00f, groundH, beltH + 0.04f, roofH - 0.01f, 0.68f, 1f },
                        { 1.44f, 0.99f, groundH, beltH + 0.06f, beltH + 0.22f, 0.74f, 1f },
                        { 2.04f, 0.95f, groundH + 0.02f, beltH + 0.04f, beltH + 0.08f, 0.82f, 0f },
                        { 2.22f, 0.85f, groundH + 0.08f, beltH - 0.09f, beltH - 0.09f, 0.72f, 0f }
                };
            }

            // Cada estación tiene 9 puntos simétricos de izquierda (-X) a derecha (+X)
            int S = st.length, P = 9;
            float[][][] grid = new float[S][P][3];
            for (int i = 0; i < S; i++) {
                float z = st[i][0], w = hw * st[i][1], y0 = st[i][2], yb = st[i][3], yt = st[i][4], wt = hw * st[i][5];
                float midY = (y0 + yb) * 0.55f;
                float shoulderX = w * 1.02f;
                float glassMidX = (w * 0.93f + wt) * 0.5f;
                float glassMidY = (yb + yt) * 0.52f;
                float[] xs = { -w * 0.88f, -shoulderX, -w * 0.94f, -glassMidX, 0f, glassMidX, w * 0.94f, shoulderX,
                        w * 0.88f };
                float[] ys = { y0, midY, yb, glassMidY, yt, glassMidY, yb, midY, y0 };
                for (int j = 0; j < P; j++) {
                    grid[i][j][0] = xs[j];
                    grid[i][j][1] = ys[j];
                    grid[i][j][2] = z;
                }
            }

            // Normales suavizadas por vértice
            float[][][] norm = new float[S][P][3];
            for (int i = 0; i < S; i++) {
                for (int j = 0; j < P; j++) {
                    int i0 = Math.max(0, i - 1), i1 = Math.min(S - 1, i + 1);
                    int j0 = Math.max(0, j - 1), j1 = Math.min(P - 1, j + 1);
                    float dzx = grid[i1][j][0] - grid[i0][j][0], dzy = grid[i1][j][1] - grid[i0][j][1],
                            dzz = grid[i1][j][2] - grid[i0][j][2];
                    float dpx = grid[i][j1][0] - grid[i][j0][0], dpy = grid[i][j1][1] - grid[i][j0][1],
                            dpz = grid[i][j1][2] - grid[i][j0][2];
                    // Producto cruzado (dZ × dP) apuntando hacia afuera/arriba
                    float nx = dzy * dpz - dzz * dpy;
                    float ny = dzz * dpx - dzx * dpz;
                    float nz = dzx * dpy - dzy * dpx;
                    float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (nl < 1e-5f) {
                        nx = 0;
                        ny = 1;
                        nz = 0;
                    } else {
                        nx /= nl;
                        ny /= nl;
                        nz /= nl;
                    }
                    norm[i][j][0] = nx;
                    norm[i][j][1] = ny;
                    norm[i][j][2] = nz;
                }
            }

            FloatList tris = new FloatList(12000);
            for (int i = 0; i < S - 1; i++) {
                float topMat = (st[i][6] == 2f && st[i + 1][6] == 2f) ? 2f
                        : (st[i][6] == 1f || st[i + 1][6] == 1f) ? 1f : 0f;
                for (int j = 0; j < P - 1; j++) {
                    // Segmentos centrales (3..5) son vidrio panorámico o platón; laterales (0..2,
                    // 6..7) son pintura metálica
                    float mat = (j >= 2 && j <= 5) ? topMat : 0f;
                    if (topMat == 1f && (j == 2 || j == 5))
                        mat = 1f;
                    else if (j == 2 || j == 5)
                        mat = 0f;
                    addQuadSmooth(tris, grid[i][j], norm[i][j], grid[i + 1][j], norm[i + 1][j],
                            grid[i + 1][j + 1], norm[i + 1][j + 1], grid[i][j + 1], norm[i][j + 1], mat);
                }
            }

            // Tapa trasera cerrada (cara mirando +Z) y frontal cerrada (cara mirando -Z)
            int last = S - 1;
            addCap(tris, grid[last], 0f, 0f, 1f, 0f, false);
            addCap(tris, grid[0], 0f, 0f, -1f, 0f, true);

            // Detalles 3D traseros: difusor oscuro, barra LED trasera, focos de freno y
            // direccionales L/R
            float rz = st[last][0] + 0.012f;
            float rw = hw * st[last][1];
            float yLow = st[last][2];
            float yTail = st[last][3];
            // Difusor inferior oscuro
            addBox(tris, 0f, yLow + 0.07f, rz - 0.01f, rw * 0.62f, 0.09f, 0.05f, 2f);
            // Barra LED trasera roja continua (se enciende fuerte al frenar)
            addBox(tris, 0f, yTail - 0.02f, rz + 0.015f, rw * 0.72f, 0.032f, 0.03f, 3f);
            // Focos LED traseros izquierdo y derecho
            addBox(tris, -rw * 0.62f, yTail - 0.015f, rz + 0.022f, rw * 0.22f, 0.058f, 0.035f, 3f);
            addBox(tris, rw * 0.62f, yTail - 0.015f, rz + 0.022f, rw * 0.22f, 0.058f, 0.035f, 3f);
            // Direccionales LED ámbar izquierda (mat 4) y derecha (mat 5)
            addBox(tris, -rw * 0.80f, yTail - 0.015f, rz + 0.024f, rw * 0.11f, 0.052f, 0.036f, 4f);
            addBox(tris, rw * 0.80f, yTail - 0.015f, rz + 0.024f, rw * 0.11f, 0.052f, 0.036f, 5f);

            // Espejos laterales 3D + repetidores direccionales
            float mirZ = -0.82f, mirY = beltH + 0.07f;
            addBox(tris, -(hw + 0.11f), mirY, mirZ, 0.12f, 0.055f, 0.08f, 0f);
            addBox(tris, (hw + 0.11f), mirY, mirZ, 0.12f, 0.055f, 0.08f, 0f);
            addBox(tris, -(hw + 0.17f), mirY, mirZ - 0.01f, 0.04f, 0.025f, 0.06f, 4f);
            addBox(tris, (hw + 0.17f), mirY, mirZ - 0.01f, 0.04f, 0.025f, 0.06f, 5f);

            // Alerón 3D deportivo / hatchback o barras de techo en SUV
            if (isSport) {
                addBox(tris, 0f, beltH + 0.17f, st[last - 1][0] - 0.05f, hw * 0.88f, 0.025f, 0.16f, 2f);
                addBox(tris, -hw * 0.45f, beltH + 0.10f, st[last - 1][0] - 0.05f, 0.03f, 0.07f, 0.10f, 2f);
                addBox(tris, hw * 0.45f, beltH + 0.10f, st[last - 1][0] - 0.05f, 0.03f, 0.07f, 0.10f, 2f);
            } else if (isSuv) {
                addBox(tris, -hw * 0.62f, roofH + 0.035f, 0.45f, 0.028f, 0.032f, 1.05f, 6f);
                addBox(tris, hw * 0.62f, roofH + 0.035f, 0.45f, 0.028f, 0.032f, 1.05f, 6f);
            }

            // Rueda 3D (cilindro suave de 18 segmentos + rin metálico exterior)
            float wRad = isSuv || isPickup ? 0.39f : 0.34f;
            float wHalfT = isSport || isSuv ? 0.145f : 0.125f;
            float[] wheelData = buildWheelMesh(wRad, wHalfT);
            float trackX = hw - 0.05f;
            float frontZ = isHatch ? -1.26f : -1.38f;
            float rearZ = isHatch ? 1.24f : 1.38f;
            float[] wx = { -trackX, trackX, -trackX, trackX };
            float[] wz = { frontZ, frontZ, rearZ, rearZ };

            return new CarMesh3D(tris.toArray(), wheelData, wx, wz, wRad, wRad);
        }

        private static float[] buildWheelMesh(float r, float halfW) {
            int segs = 18;
            FloatList out = new FloatList(segs * 4 * 3 * 7);
            float rimR = r * 0.62f;
            for (int i = 0; i < segs; i++) {
                double a0 = 2.0 * Math.PI * i / segs;
                double a1 = 2.0 * Math.PI * (i + 1) / segs;
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                // Banda de rodamiento (mat 2)
                float[] p00 = { -halfW, c0 * r, s0 * r }, p01 = { halfW, c0 * r, s0 * r };
                float[] p11 = { halfW, c1 * r, s1 * r }, p10 = { -halfW, c1 * r, s1 * r };
                float[] n0 = { 0, c0, s0 }, n1 = { 0, c1, s1 };
                addQuadSmooth(out, p00, n0, p01, n0, p11, n1, p10, n1, 2f);
                // Caras laterales con rin metálico (mat 6 interior, mat 2 neumático)
                float sideMat = (i % 3 == 0) ? 2f : 6f;
                addTriFlat(out, -halfW, 0, 0, -halfW, c1 * rimR, s1 * rimR, -halfW, c0 * rimR, s0 * rimR, -1, 0, 0,
                        sideMat);
                addTriFlat(out, halfW, 0, 0, halfW, c0 * rimR, s0 * rimR, halfW, c1 * rimR, s1 * rimR, 1, 0, 0,
                        sideMat);
                // Flanco del neumático (anillo exterior)
                addTriFlat(out, -halfW, c0 * rimR, s0 * rimR, -halfW, c1 * r, s1 * r, -halfW, c0 * r, s0 * r, -1, 0, 0,
                        2f);
                addTriFlat(out, -halfW, c0 * rimR, s0 * rimR, -halfW, c1 * rimR, s1 * rimR, -halfW, c1 * r, s1 * r, -1,
                        0, 0, 2f);
                addTriFlat(out, halfW, c0 * rimR, s0 * rimR, halfW, c0 * r, s0 * r, halfW, c1 * r, s1 * r, 1, 0, 0, 2f);
                addTriFlat(out, halfW, c0 * rimR, s0 * rimR, halfW, c1 * r, s1 * r, halfW, c1 * rimR, s1 * rimR, 1, 0,
                        0, 2f);
            }
            return out.toArray();
        }

        private static void addCap(FloatList out, float[][] ring, float nx, float ny, float nz, float mat,
                boolean flip) {
            float cx = 0, cy = 0, cz = 0;
            for (float[] p : ring) {
                cx += p[0];
                cy += p[1];
                cz += p[2];
            }
            cx /= ring.length;
            cy /= ring.length;
            cz /= ring.length;
            for (int j = 0; j < ring.length - 1; j++) {
                float[] a = ring[j], b = ring[j + 1];
                if (flip)
                    addTriFlat(out, cx, cy, cz, b[0], b[1], b[2], a[0], a[1], a[2], nx, ny, nz, mat);
                else
                    addTriFlat(out, cx, cy, cz, a[0], a[1], a[2], b[0], b[1], b[2], nx, ny, nz, mat);
            }
            float[] a = ring[ring.length - 1], b = ring[0];
            if (flip)
                addTriFlat(out, cx, cy, cz, b[0], b[1], b[2], a[0], a[1], a[2], nx, ny, nz, mat);
            else
                addTriFlat(out, cx, cy, cz, a[0], a[1], a[2], b[0], b[1], b[2], nx, ny, nz, mat);
        }

        private static void addBox(FloatList out, float cx, float cy, float cz, float hx, float hy, float hz,
                float mat) {
            float x0 = cx - hx, x1 = cx + hx, y0 = cy - hy, y1 = cy + hy, z0 = cz - hz, z1 = cz + hz;
            addQuadFlat(out, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, mat); // +Z
            addQuadFlat(out, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, mat); // -Z
            addQuadFlat(out, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, mat); // +Y
            addQuadFlat(out, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, mat); // -Y
            addQuadFlat(out, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, mat); // +X
            addQuadFlat(out, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, mat); // -X
        }

        private static void addQuadFlat(FloatList o, float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, float dx, float dy, float dz,
                float nx, float ny, float nz, float mat) {
            addTriFlat(o, ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz, mat);
            addTriFlat(o, ax, ay, az, cx, cy, cz, dx, dy, dz, nx, ny, nz, mat);
        }

        private static void addTriFlat(FloatList o, float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, float nx, float ny, float nz, float mat) {
            o.add7(ax, ay, az, nx, ny, nz, mat);
            o.add7(bx, by, bz, nx, ny, nz, mat);
            o.add7(cx, cy, cz, nx, ny, nz, mat);
        }

        private static void addQuadSmooth(FloatList o, float[] a, float[] na, float[] b, float[] nb,
                float[] c, float[] nc, float[] d, float[] nd, float mat) {
            o.add7(a[0], a[1], a[2], na[0], na[1], na[2], mat);
            o.add7(b[0], b[1], b[2], nb[0], nb[1], nb[2], mat);
            o.add7(c[0], c[1], c[2], nc[0], nc[1], nc[2], mat);
            o.add7(a[0], a[1], a[2], na[0], na[1], na[2], mat);
            o.add7(c[0], c[1], c[2], nc[0], nc[1], nc[2], mat);
            o.add7(d[0], d[1], d[2], nd[0], nd[1], nd[2], mat);
        }
    }

    private static final class FloatList {
        private float[] data;
        private int size;

        FloatList(int cap) {
            data = new float[cap];
        }

        void add7(float a, float b, float c, float d, float e, float f, float g) {
            if (size + 7 > data.length) {
                float[] n = new float[data.length * 2];
                System.arraycopy(data, 0, n, 0, size);
                data = n;
            }
            data[size++] = a;
            data[size++] = b;
            data[size++] = c;
            data[size++] = d;
            data[size++] = e;
            data[size++] = f;
            data[size++] = g;
        }

        float[] toArray() {
            float[] out = new float[size];
            System.arraycopy(data, 0, out, 0, size);
            return out;
        }
    }
}
