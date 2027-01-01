package org.presto.controls;

import android.app.Activity;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.content.res.Configuration;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
 * What our screens share: true black, bars hidden, screen always on at
 * day or night brightness, dimming after a minute without a
 * touch, and slow pixel shifting against burn-in. Every one of them
 * shows the system app's banner, if there is one. It is for notices that
 * people near the phone must be able to see.
 */
abstract class KioskActivity extends Activity {
    private final Runnable displayClock = new Runnable() {
        @Override public void run() {
            applyBrightness();
            ui.postDelayed(this, 60_000);
        }
    };

    /** Percent. Lower, the banner would be hard to read. */
    static final int MIN_LEVEL = 15;

    final int displayLevel(boolean night) {
        return getSharedPreferences("display", 0).getInt(night ? "night" : "day", night ? 15 : 25);
    }

    boolean scanningCode() { return false; }

    final void applyBrightness() {
        int hour = java.time.LocalTime.now().getHour();
        float target = displayLevel(hour >= 21 || hour < 7) / 100f;
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = scanningCode() ? Math.max(target, 0.65f) : target;
        getWindow().setAttributes(p);
    }
    private static final float DIM_ALPHA = 0.55f;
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
    private boolean dimmed;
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

    /** Builds the screen; called again when the phone is turned. */
    abstract View content();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        system = SystemLink.get(this);
        getWindow().setDecorFitsSystemWindows(false); // we make room for the keyboard ourselves
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyBrightness();
        getWindow().getDecorView().setBackgroundColor(Color.BLACK);
        frame = new FrameLayout(this);
        FrameLayout root = new FrameLayout(this);
        root.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        // Beside the frame, not in it: it doesn't dim with the rest.
        banner = new TextView(this);
        banner.setTextColor(Color.WHITE); // brighter than everything else
        banner.setTextSize(17);
        banner.setMaxLines(2);
        banner.setAutoSizeTextTypeUniformWithConfiguration(12, 17, 1, TypedValue.COMPLEX_UNIT_SP);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(16), 0, dp(16), 0);
        banner.addOnLayoutChangeListener((x, l, t, r, b2, ol, ot, or, ob) -> ui.post(report));
        root.addView(banner, new FrameLayout.LayoutParams(-1, dp(BANNER_HEIGHT), Gravity.BOTTOM));
        showBanner();
        volume = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        volume.setProgressTintList(ColorStateList.valueOf(Look.WHITE));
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
            frame.setPadding(side(), 0, side(), 0);
            ui.post(this::rebuild); // turning it upside down doesn't change the configuration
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
        View next = content();
        feedback(next);
        frame.addView(next);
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
        displayClock.run();
        if (frame.getChildCount() != 0) {
            View v = frame.getChildAt(0);
            v.setAlpha(0.7f);
            v.animate().alpha(1).setDuration(160);
        }
        system.listen(systemChanged);
        systemChanged.run(); // it may have changed while another screen was in front
        enterKiosk.run();
        touched();
        ui.postDelayed(shift, SHIFT_EVERY_MS);
    }

    @Override
    protected void onPause() {
        front = false;
        ui.removeCallbacks(displayClock);
        system.unlisten(systemChanged);
        ui.removeCallbacks(report);
        system.bannerShown(""); // the next screen says its own
        ui.removeCallbacks(shift);
        ui.removeCallbacks(dim);
        ui.removeCallbacks(enterKiosk);
        super.onPause();
    }

    /** Our own dim volume bar instead of the system's bright panel; none where the volume slider is in view. */
    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
        if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(key, e);
        AudioManager am = getSystemService(AudioManager.class);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, key == KeyEvent.KEYCODE_VOLUME_UP
                ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        touched();
        VolumePanel slider = volumePanel();
        if (slider != null) slider.update();
        if (slider != null && slider.inView()) {
            volume.setVisibility(View.GONE);
            return true;
        }
        volume.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volume.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        FrameLayout.LayoutParams v = (FrameLayout.LayoutParams) volume.getLayoutParams();
        v.topMargin = dp(top() + 52); // below the title
        volume.setLayoutParams(v);
        volume.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideVolume);
        ui.postDelayed(hideVolume, 2_000);
        return true;
    }

    /** The screen's volume slider, or null. */
    VolumePanel volumePanel() { return null; }

    @Override
    public boolean onKeyUp(int key, KeyEvent e) {
        return key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(key, e);
    }

    /** Wake and dispatch the same gesture, including a drag on the first touch. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        system.inUse();
        touched();
        return super.dispatchTouchEvent(e);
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

    // Apply press feedback without replacing any touch handlers (e.g. sorting).
    final void feedback(View v) {
        if (v.hasOnClickListeners() && !(v instanceof ScrollView)
                && !(v instanceof android.widget.EditText) && !(v instanceof SeekBar)) {
            StateListAnimator states = new StateListAnimator();
            states.addState(new int[]{android.R.attr.state_pressed},
                    ObjectAnimator.ofFloat(v, "scaleX", 0.94f).setDuration(65));
            states.addState(new int[]{}, ObjectAnimator.ofFloat(v, "scaleX", 1f).setDuration(110));
            v.setStateListAnimator(states);
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) feedback(g.getChildAt(i));
        }
    }

    static void tick(View v) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }

    final void tap(View v, Runnable action) {
        v.setOnClickListener(x -> { tick(x); action.run(); });
    }

    final LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    final LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    final LinearLayout.LayoutParams share() { return new LinearLayout.LayoutParams(0, -2, 1); }

    final TextView label(String text, float size, int color) {
        return Look.text(this, text, size, color, Look.REGULAR);
    }

    /** Beside a 30 dp icon. */
    final TextView heading(String s) {
        TextView t = Look.text(this, s, 29, Look.WHITE, 1.15f);
        t.setPadding(dp(12), 0, dp(1), 0);
        return t;
    }

    /** After a heading that leads somewhere. */
    final View chevron() {
        android.widget.ImageView v = Look.icon(this, R.drawable.ic_chevron, Look.QUIET);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(17), dp(17));
        p.setMargins(dp(7), dp(2), dp(8), 0);
        v.setLayoutParams(p);
        return v;
    }

    /** A word on a tile, in the middle. */
    final Pill action(String text, Runnable run) {
        return new Pill(this, 0, 0, 0, text, 16, Look.MEDIUM, 18, 0, run);
    }

    /** From a screen's title to what is below it: the same everywhere, so nothing jumps between screens. */
    final float belowTitle() { return landscape() ? 16 : 20; }

    /** A screen's title, in the middle of the lowest 48 dp of its top; a long one gets smaller. beside: free, dp. */
    final TextView title(FrameLayout f, String s, float beside) {
        TextView t = Look.text(this, s, 26, Look.WHITE, Look.STRONG);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(false); // a "single line" is cut off instead of getting smaller
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(14, 26, 1, TypedValue.COMPLEX_UNIT_SP);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, dp(36), Gravity.BOTTOM);
        p.setMargins(dp(beside), 0, dp(beside), dp(6));
        f.addView(t, p);
        return t;
    }

    /**
     * The top of a screen: Back at the left and what it has at the right (or null), level with the hole in the
     * screen and the title below it; all in one row if the hole is elsewhere. Without a title it is less high.
     */
    final void header(Stack v, String title, Runnable back, View right) {
        boolean above = holeMiddle() > 0;
        float height = above && title.isEmpty() ? top() : top() + 48;
        int row = dp(above ? holeMiddle() - 24 : top());
        FrameLayout f = new FrameLayout(this);
        title(f, title, above ? 26 : 100);
        LinearLayout b = row();
        b.setPadding(dp(20.5f), 0, dp(20), 0);
        b.setContentDescription("Back");
        b.addView(Look.icon(this, R.drawable.ic_back, Look.GRAY), new LinearLayout.LayoutParams(dp(21), dp(21)));
        TextView word = label("Back", 17, Look.GRAY);
        word.setPadding(dp(5.5f), 0, 0, 0);
        b.addView(word);
        tap(b, back);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, dp(48), Gravity.START);
        bp.topMargin = row;
        f.addView(b, bp);
        if (right != null) {
            FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-2, dp(48), Gravity.END);
            rp.topMargin = row;
            f.addView(right, rp);
        }
        v.wide(f, height);
    }

    // ---------------------------------------------------------------- the room on the screen, in dp

    /** From the top to a screen's first row, which has something in the middle: below the front camera. */
    final float top() { return landscape() ? 8 : Math.max(32, camera.top / density() - 4); }

    /** How far down the front camera's middle is; 0 if it isn't at the top. */
    final float holeMiddle() { return camera.top / 2f / density(); }

    /** The height of a line of text: more for someone who set the text larger. */
    final float line(float dp) { return dp * Math.max(1, getResources().getConfiguration().fontScale); }

    /** Between the margins beside the camera. */
    final float roomWidth() { return getWindowManager().getCurrentWindowMetrics().getBounds().width() / density() - 2 * side() / density(); }

    /** Above the banner. */
    final float roomHeight() {
        return (getWindowManager().getCurrentWindowMetrics().getBounds().height() - cutout.bottom - bannerSpace()) / density();
    }

    /** How much of its gaps a screen can have: all of them (1) or less. */
    final float squeeze(float controls, float gaps) {
        return Math.max(0.4f, Math.min(1, (roomHeight() - controls) / gaps));
    }

    /** Both sides get the same margin, so things stay centred. */
    private int side() {
        int side = Math.max(camera.left, camera.right);
        return side == 0 ? 0 : side + dp(12);
    }

    private float density() { return getResources().getDisplayMetrics().density; }

    final ScrollView scroll(View child) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        s.addView(child);
        return s;
    }

    final boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    final int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
