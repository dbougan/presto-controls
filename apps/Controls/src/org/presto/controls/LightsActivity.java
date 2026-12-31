package org.presto.controls;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The room's lights: on/off, presets, brightness,
 * and Custom with color swatches and a warm-cool slider. Changes go out
 * while the finger moves; the real state comes back every 2 seconds.
 */
public final class LightsActivity extends KioskActivity implements Lights.Listener {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private static final long POLL_MS = 2_000;
    private static final int[] SWATCHES = { // as on the server
        0xff0000, 0xff6a00, 0xffa200, 0xffe100, 0x00ff2a, 0x00ffbf, 0x0033ff, 0x7a00ff, 0xff3399, 0xff00e1};
    private static final int LIT = 0xffeab968, UNLIT = 0xff505050; // the power button
    private static final String[] SWATCH_NAMES = {
        "Red", "Orange", "Amber", "Yellow", "Green", "Teal", "Blue", "Purple", "Pink", "Magenta"};

    private Lights lights;
    private boolean custom, dragging;
    private String chosen; // the preset last tapped, until something else changes the lights
    private String shape = ""; // what the screen was built for; rebuilt only when it changes
    private final Runnable goHome = this::finish;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            lights.refresh();
            ui.postDelayed(this, POLL_MS);
        }
    };

    // Kept to update in place, so a slider isn't rebuilt under the finger.
    private IconButton power;
    private TextView level;
    private SeekBar brightness, warmth;
    private final java.util.List<TextView> tiles = new java.util.ArrayList<>();
    private final java.util.List<Swatch> swatches = new java.util.ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        lights = new Lights(SystemLink.get(this), this);
        super.onCreate(b);
    }

    @Override
    protected void onStart() {
        super.onStart();
        poll.run();
    }

    @Override
    protected void onStop() {
        ui.removeCallbacks(poll);
        ui.removeCallbacks(goHome);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        lights.close();
        super.onDestroy();
    }

    @Override
    void touched() {
        super.touched();
        ui.removeCallbacks(goHome);
        ui.postDelayed(goHome, RETURN_AFTER_MS);
    }

    @Override
    public void changed() {
        Lights.State s = lights.state;
        if (!s.on) chosen = null;
        String now = s.loaded + "|" + s.available + "|" + s.room + "|" + custom + "|" + names(s);
        if (!now.equals(shape)) {
            shape = now;
            rebuild();
        } else {
            update();
        }
    }

    private static String names(Lights.State s) {
        StringBuilder b = new StringBuilder();
        for (Lights.Preset p : s.presets) b.append(p.name).append(p.kelvin).append(p.brightness).append(java.util.Arrays.toString(p.colors)).append(';');
        return b.toString();
    }

    @Override
    View content() {
        tiles.clear();
        swatches.clear();
        power = null;
        level = null;
        brightness = warmth = null;
        Lights.State s = lights.state;
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(28), dp(48), dp(28), dp(40)); // Back where the Music and Settings screens have it

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = small("‹  Back", this::finish);
        back.setPadding(0, 0, dp(24), 0); // the words at the edge as elsewhere, Back as wide as before
        top.addView(back, new LinearLayout.LayoutParams(-2, -2));
        TextView room = NowPlaying.line(this, s.available ? s.room : "Lights", 22, TEXT, Gravity.CENTER);
        top.addView(room, new LinearLayout.LayoutParams(0, -2, 1));
        // As wide as Back, so the room's name stays in the middle.
        FrameLayout right = new FrameLayout(this);
        if (s.available) {
            power = new IconButton(this, IconButton.Icon.POWER, "", dp(36), UNLIT, () -> lights.on(!lights.state.on));
            right.addView(power, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        }
        top.addView(right, new LinearLayout.LayoutParams(dp(96), -2));
        v.addView(top);

        if (!s.available) {
            TextView t = NowPlaying.line(this, s.loaded ? "Lights unavailable" : "Connecting…", 20, NowPlaying.FAINT, Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(80);
            v.addView(t, lp);
            return v;
        }

        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = dp(24);
        v.addView(NowPlaying.line(this, "Presets", 18, TEXT, Gravity.START), hl);

        GridLayout grid = new GridLayout(this);
        int cols = land ? 3 : 2;
        grid.setColumnCount(cols);
        for (Lights.Preset p : s.presets) {
            TextView t = NowPlaying.line(this, p.name, 22, TEXT, Gravity.CENTER);
            t.setTag(p.name);
            t.setCompoundDrawablePadding(dp(8));
            t.setCompoundDrawablesRelative(null, null, null, new Dots(p));
            t.setPadding(dp(8), dp(18), dp(8), dp(16));
            t.setOnClickListener(x -> {
                chosen = p.name;
                lights.preset(p);
            });
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            gp.width = 0;
            gp.setMargins(dp(6), dp(6), dp(6), dp(6));
            grid.addView(t, gp);
            tiles.add(t);
        }
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = dp(6);
        v.addView(grid, gl);

        level = NowPlaying.line(this, "", 18, TEXT, Gravity.START);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = dp(28);
        v.addView(level, ll);
        brightness = slider(99, n -> {
            chosen = null;
            lights.brightness(n + 1);
        });
        v.addView(brightness, new LinearLayout.LayoutParams(-1, dp(56)));

        TextView more = small(custom ? "Custom  ▾" : "Custom  ▸", () -> {
            custom = !custom;
            changed();
        });
        more.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
        ml.topMargin = dp(12);
        v.addView(more, ml);
        if (custom) custom(v, land);

        update();
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        return sv;
    }

    private void custom(LinearLayout v, boolean land) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(land ? 10 : 5);
        for (int i = 0; i < SWATCHES.length; i++) {
            int c = SWATCHES[i];
            Swatch w = new Swatch(c);
            w.setContentDescription(SWATCH_NAMES[i]);
            w.setOnClickListener(x -> {
                chosen = null;
                lights.color(c);
            });
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            gp.width = 0;
            gp.height = dp(64);
            g.addView(w, gp);
            swatches.add(w);
        }
        v.addView(g, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(NowPlaying.line(this, "Warm", 16, NowPlaying.FAINT, Gravity.START));
        warmth = slider((Lights.MAX_KELVIN - Lights.MIN_KELVIN) / 100, n -> {
            chosen = null;
            lights.kelvin(Lights.MIN_KELVIN + n * 100);
        });
        GradientDrawable track = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {
            0xff000000 | Lights.kelvinColor(Lights.MIN_KELVIN), 0xff000000 | Lights.kelvinColor(4000),
            0xff000000 | Lights.kelvinColor(Lights.MAX_KELVIN)});
        track.setCornerRadius(dp(4));
        track.setAlpha(150);
        warmth.setProgressDrawable(track);
        warmth.setPadding(dp(20), dp(20), dp(20), dp(20));
        row.addView(warmth, new LinearLayout.LayoutParams(0, dp(64), 1));
        row.addView(NowPlaying.line(this, "Cool", 16, NowPlaying.FAINT, Gravity.END));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = dp(12);
        v.addView(row, rl);
    }

    /** Shows the state without rebuilding. */
    private void update() {
        Lights.State s = lights.state;
        if (power == null) return;
        power.setColor(s.on ? LIT : UNLIT, s.on);
        power.setContentDescription(s.on ? "Lights on, tap to turn off" : "Lights off, tap to turn on");
        level.setText(s.on ? "Brightness  " + s.brightness + "%" : "Brightness  (off)");
        if (!dragging) brightness.setProgress(s.brightness - 1);
        if (warmth != null && !dragging && s.kelvin > 0) warmth.setProgress((s.kelvin - Lights.MIN_KELVIN) / 100);
        for (TextView t : tiles) t.setBackground(frame(t.getTag().equals(chosen) ? 0xff909090 : 0xff404040));
        for (Swatch w : swatches) w.setChosen(s.on && s.color >= 0 && close(w.rgb, s.color));
    }

    /** Home Assistant hands colors back slightly changed. */
    private static boolean close(int a, int b) {
        int d = 0;
        for (int sh = 0; sh <= 16; sh += 8) d += Math.abs(((a >> sh) & 0xff) - ((b >> sh) & 0xff));
        return d < 60;
    }

    private interface IntAction { void run(int n); }

    private SeekBar slider(int max, IntAction moved) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgressTintList(ColorStateList.valueOf(TEXT));
        s.setThumbTintList(ColorStateList.valueOf(TEXT));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int n, boolean user) {
                if (user) moved.run(n);
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) { dragging = true; }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                dragging = false;
                moved.run(b.getProgress()); // the last position always goes out
            }
        });
        return s;
    }

    private TextView small(String s, Runnable r) {
        TextView t = NowPlaying.line(this, s, 18, TEXT, Gravity.CENTER);
        t.setMinHeight(dp(56));
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private GradientDrawable frame(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.BLACK);
        g.setStroke(dp(color == 0xff404040 ? 1 : 2), color);
        g.setCornerRadius(dp(16));
        return g;
    }

    /** A preset's colors as a row of dots, a little dimmed like the rest. */
    private final class Dots extends android.graphics.drawable.Drawable {
        private final int[] colors;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Dots(Lights.Preset preset) {
            colors = preset.kelvin != 0 || preset.colors.length == 0
                    ? new int[] {Lights.kelvinColor(Math.max(preset.kelvin, Lights.MIN_KELVIN))} : preset.colors;
            setBounds(0, 0, dp(14) * colors.length + dp(8) * (colors.length - 1), dp(14));
        }

        @Override
        public void draw(Canvas c) {
            float r = dp(7);
            for (int i = 0; i < colors.length; i++) {
                p.setColor(0xb0000000 | colors[i]);
                c.drawCircle(r + i * (2 * r + dp(8)), r, r, p);
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** A round color to tap; ringed when it's the lights' color. */
    private final class Swatch extends View {
        final int rgb;
        private boolean chosen;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatch(int rgb) {
            super(LightsActivity.this);
            this.rgb = rgb;
            fill.setColor(0xc0000000 | rgb);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(TEXT);
        }

        void setChosen(boolean c) {
            if (chosen == c) return;
            chosen = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f - dp(10);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, fill);
            if (chosen) c.drawCircle(getWidth() / 2f, getHeight() / 2f, r + dp(5), ring);
        }
    }
}
