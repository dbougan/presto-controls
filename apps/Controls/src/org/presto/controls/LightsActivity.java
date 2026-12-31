package org.presto.controls;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

public final class LightsActivity extends KioskActivity implements Lights.Listener {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private static final int[] SWATCHES = { // as on the server
        0xff0000, 0xff6a00, 0xffa200, 0xffe100, 0x00ff2a, 0x00ffbf, 0x0033ff, 0x7a00ff, 0xff3399, 0xff00e1};
    private static final String[] SWATCH_NAMES = {
        "Red", "Orange", "Amber", "Yellow", "Green", "Teal", "Blue", "Purple", "Pink", "Magenta"};

    private Lights lights;
    private boolean custom, dragging;
    private final Runnable goHome = this::finish;
    private SeekBar warmth;
    private LinearLayout advanced;
    private TextView room;
    private final java.util.List<Swatch> swatches = new java.util.ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        lights = Lights.get(this);
        super.onCreate(b);
    }

    @Override
    protected void onStart() {
        super.onStart();
        lights.listen(this);
    }

    @Override
    protected void onStop() {
        lights.unlisten(this);
        ui.removeCallbacks(goHome);
        super.onStop();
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
        room.setText(s.available ? s.room : "Lights");
        advanced.setVisibility(s.available ? View.VISIBLE : View.GONE);
        if (warmth != null && !dragging && s.kelvin > 0) warmth.setProgress((s.kelvin - Lights.MIN_KELVIN) / 100);
        for (Swatch w : swatches) w.setChosen(s.on && s.color >= 0 && LightSetting.close(w.rgb, s.color));
    }

    @Override View content() {
        swatches.clear();
        warmth = null;
        LinearLayout v = column();
        v.setPadding(dp(24), dp(48), dp(24), dp(26));
        LinearLayout header = row();
        TextView back = small("‹  Back", this::finish);
        back.setPadding(0, 0, dp(24), 0);
        header.addView(back);
        room = label("", 21, TEXT);
        room.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        header.addView(room, share());
        v.addView(header);
        v.addView(new LightPanel(this, null));
        advanced = column();
        TextView more = small(custom ? "Color and warmth  ▾" : "Color and warmth  ▸", () -> {
            custom = !custom;
            rebuild();
        });
        more.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        advanced.addView(more);
        if (custom) custom(advanced, landscape());
        v.addView(advanced);
        changed();
        return scroll(v);
    }

    private void custom(LinearLayout v, boolean land) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(land ? 10 : 5);
        for (int i = 0; i < SWATCHES.length; i++) {
            int c = SWATCHES[i];
            Swatch w = new Swatch(c);
            w.setContentDescription(SWATCH_NAMES[i]);
            tap(w, () -> {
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
            lights.kelvin(Lights.MIN_KELVIN + n * 100);
        });
        GradientDrawable track = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {
            0xff000000 | Lights.kelvinColor(Lights.MIN_KELVIN), 0xff000000 | Lights.kelvinColor(4000),
            0xff000000 | Lights.kelvinColor(Lights.MAX_KELVIN)});
        track.setCornerRadius(dp(4));
        track.setAlpha(150);
        warmth.setContentDescription("White temperature");
        warmth.setProgressDrawable(track);
        warmth.setPadding(dp(20), dp(20), dp(20), dp(20));
        row.addView(warmth, new LinearLayout.LayoutParams(0, dp(64), 1));
        row.addView(NowPlaying.line(this, "Cool", 16, NowPlaying.FAINT, Gravity.END));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = dp(12);
        v.addView(row, rl);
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
        tap(t, r);
        return t;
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
