package voidzen.aem;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewAssetLoader;

public class MainActivity extends Activity implements SensorEventListener {
    private WebView web;
    private Vibrator vib;
    private AudioAttributes attrs;
    private boolean tickPrim, clickPrim;
    private SensorManager sm;
    private long lastPush = 0;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        w.setNavigationBarColor(Color.BLACK);
        w.setStatusBarColor(Color.BLACK);
        try {   // highest refresh rate at the current resolution
            Display d = getWindowManager().getDefaultDisplay();
            Display.Mode cur = d.getMode(), best = cur;
            for (Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate()) best = m;
            }
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            lp.preferredRefreshRate = best.getRefreshRate();
            w.setAttributes(lp);
        } catch (Exception ignored) { }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }

        vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib != null && !vib.hasVibrator()) vib = null;
        if (vib != null && Build.VERSION.SDK_INT >= 30) {
            try {
                tickPrim = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK);
                clickPrim = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK);
            } catch (Throwable t) { tickPrim = clickPrim = false; }
        }
        attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setHapticFeedbackEnabled(false);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "Native");
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
        });
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        hideBars();
    }

    private void hideBars() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    // ---- motion: raw accelerometer (tilt, face down), linear acceleration (slosh, shake), gyroscope (twist) ----
    private final float[] acc = {0f, 0f, 9.81f}, lin = new float[3], gyr = new float[3], grav = {0f, 0f, 9.81f};
    private boolean haveLin = false;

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
        if (now - lastPush < 14) return;
        lastPush = now;
        web.evaluateJavascript(String.format(java.util.Locale.US,
                "window.__m&&__m(%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f)",
                acc[0], acc[1], acc[2], lin[0], lin[1], lin[2], gyr[0], gyr[1], gyr[2]), null);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override
    protected void onPause() {
        super.onPause();
        try { if (sm != null) sm.unregisterListener(this); } catch (Throwable ignored) { }
        if (vib != null) vib.cancel();
        web.evaluateJavascript("window.__pause&&window.__pause()", null);
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        startSensors();
        web.evaluateJavascript("window.__resume&&window.__resume()", null);
    }

    // ---- haptics ----
    private void play(VibrationEffect e) {
        if (vib == null || e == null) return;
        vib.vibrate(e, attrs);
    }

    private static float clamp(float s) { return s < 0.05f ? 0.05f : (s > 1f ? 1f : s); }

    public class Bridge {
        /** Light texture tick, scale 0..1. */
        @JavascriptInterface
        public void tick(float s) {
            try {
                if (vib == null) return;
                s = clamp(s);
                if (Build.VERSION.SDK_INT >= 30 && tickPrim) {
                    play(VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, s).compose());
                } else if (Build.VERSION.SDK_INT >= 29) {
                    play(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
                } else {
                    play(VibrationEffect.createOneShot(6, vib.hasAmplitudeControl() ? Math.max(1, Math.round(s * 255)) : VibrationEffect.DEFAULT_AMPLITUDE));
                }
            } catch (Throwable ignored) { }
        }

        /** Firmer single knock (flick shockwave), scale 0..1. */
        @JavascriptInterface
        public void thud(float s) {
            try {
                if (vib == null) return;
                s = clamp(s);
                if (Build.VERSION.SDK_INT >= 30 && clickPrim) {
                    play(VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, s).compose());
                } else if (Build.VERSION.SDK_INT >= 29) {
                    play(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK));
                } else {
                    play(VibrationEffect.createOneShot(18, vib.hasAmplitudeControl() ? Math.max(1, Math.round(s * 255)) : VibrationEffect.DEFAULT_AMPLITUDE));
                }
            } catch (Throwable ignored) { }
        }
    }
}
