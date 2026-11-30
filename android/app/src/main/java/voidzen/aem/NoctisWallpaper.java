package voidzen.aem;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Build;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewAssetLoader;

/**
 * Live wallpaper: the same page as the app, shown in wallpaper mode (closest zoom, no haptics).
 * The WebView lives on a private virtual display whose output is the wallpaper surface,
 * so it looks exactly like the app and keeps working with touch.
 */
public class NoctisWallpaper extends WallpaperService {
    @Override
    public Engine onCreateEngine() { return new NEngine(); }

    class NEngine extends Engine implements SensorEventListener {
        private VirtualDisplay vd;
        private Presentation pr;
        private WebView web;
        private SensorManager sm;
        private boolean visible = false, haveLin = false;
        private long lastPush = 0;
        private int sw = 0, sh = 0;   // surface size, for commands sent in screen pixels
        // Ambient (shown as a layer over the lock screen) asks for a wave by broadcast: x, y are 0..1
        private final android.content.BroadcastReceiver waveRx = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, android.content.Intent i) {
                if (web == null) return;
                float x = i.getFloatExtra("x", 0.5f), y = i.getFloatExtra("y", 0.5f);
                web.evaluateJavascript(String.format(java.util.Locale.US, "window.__wave&&__wave(%.4f,%.4f)", x, y), null);
            }
        };
        private final float[] acc = {0f, 0f, 9.81f}, lin = new float[3], gyr = new float[3], grav = {0f, 0f, 9.81f};

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setTouchEventsEnabled(true);
            android.content.IntentFilter f = new android.content.IntentFilter("voidzen.aem.WAVE");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(waveRx, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(waveRx, f);
        }

        private float systemRate() {
            try {
                DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                return d.getRefreshRate();   // whatever the system refresh setting currently gives
            } catch (Throwable t) { return 60f; }
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            super.onSurfaceChanged(holder, format, w, h);
            if (w <= 0 || h <= 0) return;
            sw = w; sh = h;
            Surface surf = holder.getSurface();
            float rate = systemRate();
            int dpi = getResources().getDisplayMetrics().densityDpi;
            if (Build.VERSION.SDK_INT >= 30) {
                try { surf.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); } catch (Throwable ignored) { }
            }
            if (vd == null) {
                DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
                if (Build.VERSION.SDK_INT >= 34) {
                    VirtualDisplayConfig cfg = new VirtualDisplayConfig.Builder("noctis-wallpaper", w, h, dpi)
                            .setSurface(surf).setFlags(0).setRequestedRefreshRate(rate).build();
                    vd = dm.createVirtualDisplay(cfg, null, null);
                } else {
                    vd = dm.createVirtualDisplay("noctis-wallpaper", w, h, dpi, surf, 0);
                }
                if (vd == null) return;
                pr = new Presentation(NoctisWallpaper.this, vd.getDisplay());
                web = new WebView(pr.getContext());
                web.setBackgroundColor(Color.BLACK);
                web.setOverScrollMode(View.OVER_SCROLL_NEVER);
                WebSettings s = web.getSettings();
                s.setJavaScriptEnabled(true);
                s.setDomStorageEnabled(true);
                s.setAllowFileAccess(false);
                final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                        .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(NoctisWallpaper.this))
                        .build();
                web.setWebViewClient(new WebViewClient() {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        return loader.shouldInterceptRequest(request.getUrl());
                    }
                });
                pr.setContentView(web);
                pr.show();
                web.loadUrl("https://appassets.androidplatform.net/assets/index.html#wall");
                if (!visible) { web.onPause(); }
            } else {
                vd.setSurface(surf);
                vd.resize(w, h, dpi);
            }
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            if (vd != null) vd.setSurface(null);
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onVisibilityChanged(boolean v) {
            visible = v;
            if (web == null) return;
            if (v) {
                web.onResume();
                startSensors();
                web.evaluateJavascript("window.__resume&&window.__resume()", null);
            } else {
                stopSensors();
                web.evaluateJavascript("window.__pause&&window.__pause()", null);
                web.onPause();
            }
        }

        /** Other apps can ask for a wave: Ambient sends "ambient.wave" at its icon when a notification wakes the screen. */
        @Override
        public android.os.Bundle onCommand(String action, int x, int y, int z, android.os.Bundle extras, boolean resultRequested) {
            if ("ambient.wave".equals(action) && web != null && sw > 0 && sh > 0) {
                web.evaluateJavascript(String.format(java.util.Locale.US,
                        "window.__wave&&__wave(%.4f,%.4f)", x / (float) sw, y / (float) sh), null);
            }
            return null;
        }

        @Override
        public void onTouchEvent(MotionEvent e) {
            if (web != null) web.dispatchTouchEvent(e);
        }

        @Override
        public void onDestroy() {
            try { unregisterReceiver(waveRx); } catch (Throwable ignored) { }
            stopSensors();
            try { if (pr != null) pr.dismiss(); } catch (Throwable ignored) { }
            try { if (web != null) web.destroy(); } catch (Throwable ignored) { }
            if (vd != null) vd.release();
            pr = null; web = null; vd = null;
            super.onDestroy();
        }

        // ---- motion, same as the app ----
        private void startSensors() {
            try {
                if (sm == null) sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
                if (sm == null) return;
                Sensor a = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                Sensor l = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
                Sensor g = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
                haveLin = l != null;
                if (a != null) sm.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
                if (l != null) sm.registerListener(this, l, SensorManager.SENSOR_DELAY_GAME);
                if (g != null) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME);
            } catch (Throwable ignored) { }
        }

        private void stopSensors() {
            try { if (sm != null) sm.unregisterListener(this); } catch (Throwable ignored) { }
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            int t = e.sensor.getType();
            if (t == Sensor.TYPE_LINEAR_ACCELERATION) { System.arraycopy(e.values, 0, lin, 0, 3); return; }
            if (t == Sensor.TYPE_GYROSCOPE) { System.arraycopy(e.values, 0, gyr, 0, 3); return; }
            if (t != Sensor.TYPE_ACCELEROMETER) return;
            System.arraycopy(e.values, 0, acc, 0, 3);
            for (int i = 0; i < 3; i++) {
                grav[i] = grav[i] * 0.9f + acc[i] * 0.1f;
                if (!haveLin) lin[i] = acc[i] - grav[i];
            }
            long now = SystemClock.uptimeMillis();
            if (now - lastPush < 14 || web == null) return;
            lastPush = now;
            web.evaluateJavascript(String.format(java.util.Locale.US,
                    "window.__m&&__m(%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f)",
                    acc[0], acc[1], acc[2], lin[0], lin[1], lin[2], gyr[0], gyr[1], gyr[2]), null);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    }
}
