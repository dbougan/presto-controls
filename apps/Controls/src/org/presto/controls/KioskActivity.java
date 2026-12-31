package org.presto.controls;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * What our screens share: true black, bars hidden, screen always on at a
 * fixed low brightness, dimming after a minute without a
 * touch, and slow pixel shifting against burn-in. Every one of them
 * shows the system app's banner, if there is one. It is for notices that
 * people near the phone must be able to see.
 */
abstract class KioskActivity extends Activity {
    static final int TEXT = Color.rgb(0x9a, 0x9a, 0x9a);
    private static final float BRIGHTNESS = 0.25f;
    private static final float DIM_ALPHA = 0.4f;
    private static final long DIM_AFTER_MS = 60_000;
    private static final long SHIFT_EVERY_MS = 3 * 60_000;
    private static final int SHIFT_PX = 12;
    private static final int BANNER_HEIGHT = 40; // dp
    private static final long REPORT_EVERY_MS = 10_000;

    final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout frame;
    private ProgressBar volume;
    private TextView banner;
    private SystemLink system;
    private int keyboard; // its height, px
    private boolean front;
    private final Rect cutout = new Rect();
    /**
     * How far the front camera reaches in from each edge; it moves as the phone is turned.
     * Never from the bottom: with a banner, that keeps clear of the camera itself.
     */
    final Rect camera = new Rect();
    private final Runnable hideVolume = () -> volume.setVisibility(View.GONE);
    private boolean dimmed, swallow;
    private final Runnable dim = () -> setDimmed(true);
    private final Runnable shift = new Runnable() {
        @Override
        public void run() {
            frame.setTranslationX((float) (Math.random() * 2 - 1) * SHIFT_PX);
            frame.setTranslationY((float) (Math.random() * 2 - 1) * SHIFT_PX);
            banner.setTranslationX((float) (Math.random() * 2 - 1) * SHIFT_PX);
            ui.postDelayed(this, SHIFT_EVERY_MS);
        }
    };

    // On the very first boot we become device owner only once Android is up.
    private final Runnable enterKiosk = new Runnable() {
        @Override
        public void run() {
            if (!enterKiosk()) ui.postDelayed(this, 3_000);
        }
    };

    private boolean enterKiosk() {
        if (!getSystemService(DevicePolicyManager.class).isLockTaskPermitted(getPackageName())) return false;
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            if (am.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_LOCKED) startLockTask();
        } catch (RuntimeException e) {
            Log.e("Presto.Kiosk", "kiosk lock failed", e); // a usable screen beats a crash loop
        }
        return true;
    }

    private final Runnable systemChanged = () -> {
        showBanner();
        settingsChanged();
    };
    private final Runnable report = new Runnable() {
        @Override
        public void run() {
            ui.removeCallbacks(this);
            if (!front) return;
            system.bannerShown(bannerVisible() ? banner.getText().toString() : "");
            ui.postDelayed(this, REPORT_EVERY_MS);
        }
    };

    /** The server's settings may have changed. */
    void settingsChanged() {}

    /** For a screen that lays itself out around the camera. */
    boolean wholeScreen() { return false; }

    /** Builds the screen; called again when the phone is turned. */
    abstract View content();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        system = SystemLink.get(this);
        getWindow().setDecorFitsSystemWindows(false); // we make room for the keyboard ourselves
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = BRIGHTNESS;
        getWindow().setAttributes(p);
        getWindow().getDecorView().setBackgroundColor(Color.BLACK);
        frame = new FrameLayout(this);
        FrameLayout root = new FrameLayout(this);
        root.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        // Beside the frame, not in it: it doesn't dim with the rest.
        banner = new TextView(this);
        banner.setTextColor(0xffd0d0d0);
        banner.setTextSize(17);
        banner.setMaxLines(2);
        banner.setAutoSizeTextTypeUniformWithConfiguration(12, 17, 1, TypedValue.COMPLEX_UNIT_SP);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(16), 0, dp(16), 0);
        banner.addOnLayoutChangeListener((x, l, t, r, b2, ol, ot, or, ob) -> ui.post(report));
        root.addView(banner, new FrameLayout.LayoutParams(-1, dp(BANNER_HEIGHT), Gravity.BOTTOM));
        showBanner();
        volume = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        volume.setProgressTintList(ColorStateList.valueOf(TEXT));
        volume.setProgressBackgroundTintList(ColorStateList.valueOf(0xff2a2a2a));
        volume.setProgressBackgroundTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
        volume.setContentDescription("Volume");
        volume.setVisibility(View.GONE);
        FrameLayout.LayoutParams v = new FrameLayout.LayoutParams(dp(220), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(volume, v);
        // Keep clear of the front camera: upright the volume bar goes below it,
        // upside down the screen ends above it, on its side both edges get the
        // same margin, so things stay centred.
        root.setOnApplyWindowInsetsListener((x, in) -> {
            android.view.DisplayCutout c = in.getDisplayCutout();
            Rect now = c == null ? new Rect()
                    : new Rect(c.getSafeInsetLeft(), c.getSafeInsetTop(), c.getSafeInsetRight(), c.getSafeInsetBottom());
            int kb = in.getInsets(WindowInsets.Type.ime()).bottom;
            if (kb != keyboard) {
                keyboard = kb;
                placeBanner();
            }
            if (now.equals(cutout)) return in;
            cutout.set(now);
            camera.set(now.left, now.top, now.right, 0);
            placeBanner();
            if (wholeScreen()) {
                ui.post(this::rebuild); // turning it upside down doesn't change the configuration
            } else {
                int side = Math.max(camera.left, camera.right);
                if (side != 0) side += dp(12);
                frame.setPadding(side, 0, side, 0);
            }
            return in;
        });
        setContentView(root);
        rebuild();
    }

    private void showBanner() {
        boolean room = banner.length() == 0 != system.banner().isEmpty();
        banner.setText(system.banner());
        banner.setVisibility(system.banner().isEmpty() ? View.GONE : View.VISIBLE);
        placeBanner();
        ui.post(report);
        if (room && frame.getChildCount() > 0) rebuild(); // more or less height than before
    }

    /** At the bottom, above the keyboard and, upside down, the camera; the screen ends above it. */
    private void placeBanner() {
        FrameLayout.LayoutParams n = (FrameLayout.LayoutParams) banner.getLayoutParams();
        int below = Math.max(cutout.bottom, keyboard);
        n.bottomMargin = below + dp(4);
        banner.setLayoutParams(n);
        FrameLayout.LayoutParams f = (FrameLayout.LayoutParams) frame.getLayoutParams();
        f.bottomMargin = below + bannerSpace();
        frame.setLayoutParams(f);
    }

    /** What the banner takes from the height of the screen, in px. */
    final int bannerSpace() { return system.banner().isEmpty() ? 0 : dp(BANNER_HEIGHT + 4); }

    /** All of its text, on the screen and not covered by the keyboard. */
    private boolean bannerVisible() {
        android.text.Layout l = banner.getLayout();
        Rect r = new Rect();
        if (!banner.isShown() || l == null || banner.length() == 0 || !banner.getGlobalVisibleRect(r)) return false;
        int last = l.getLineCount() - 1;
        return r.height() >= banner.getHeight() && l.getHeight() <= banner.getHeight() && last < banner.getMaxLines()
                && l.getEllipsisCount(last) == 0 && l.getLineEnd(last) == banner.length()
                && r.bottom <= getWindow().getDecorView().getHeight() - keyboard;
    }

    final void rebuild() {
        frame.removeAllViews();
        frame.addView(content());
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        rebuild();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        WindowInsetsController c = getWindow().getInsetsController();
        if (!focus || c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
    }

    @Override
    protected void onResume() {
        super.onResume();
        front = true;
        system.listen(systemChanged);
        systemChanged.run(); // it may have changed while another screen was in front
        enterKiosk.run();
        touched();
        ui.postDelayed(shift, SHIFT_EVERY_MS);
    }

    @Override
    protected void onPause() {
        front = false;
        system.unlisten(systemChanged);
        ui.removeCallbacks(report);
        system.bannerShown(""); // the next screen says its own
        ui.removeCallbacks(shift);
        ui.removeCallbacks(dim);
        ui.removeCallbacks(enterKiosk);
        super.onPause();
    }

    /** Our own dim volume bar instead of the system's bright panel. */
    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
        if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(key, e);
        AudioManager am = getSystemService(AudioManager.class);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, key == KeyEvent.KEYCODE_VOLUME_UP
                ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        touched();
        volume.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volume.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        FrameLayout.LayoutParams v = (FrameLayout.LayoutParams) volume.getLayoutParams();
        v.topMargin = Math.max(Math.max(dp(48), camera.top + dp(20)), volumeTop());
        volume.setLayoutParams(v);
        volume.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideVolume);
        ui.postDelayed(hideVolume, 2_000);
        volumeChanged();
        return true;
    }

    /** Where the volume bar may start at the earliest, for a screen with something at the top. */
    protected int volumeTop() { return 0; }

    /** After the volume keys changed the music volume, for screens that show it. */
    protected void volumeChanged() {}

    @Override
    public boolean onKeyUp(int key, KeyEvent e) {
        return key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(key, e);
    }

    /** The first touch on a dimmed screen only brightens it. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) swallow = dimmed;
        system.inUse();
        touched();
        return swallow || super.dispatchTouchEvent(e);
    }

    void touched() {
        setDimmed(false);
        ui.removeCallbacks(dim);
        ui.postDelayed(dim, DIM_AFTER_MS);
    }

    private void setDimmed(boolean d) {
        if (dimmed == d) return;
        dimmed = d;
        frame.animate().alpha(d ? DIM_ALPHA : 1f).setDuration(d ? 1500 : 150);
    }

    final int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
