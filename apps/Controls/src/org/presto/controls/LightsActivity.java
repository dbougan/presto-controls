package org.presto.controls;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Everything about the room's lights. */
public final class LightsActivity extends KioskActivity implements Lights.Listener {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen

    /** sent: what the lights get; shown: softer, for the screen. */
    private record Color(String name, int sent, int shown) {}
    private static final Color[] COLORS = {
        new Color("Red", 0xff0000, 0xffed7874), new Color("Orange", 0xff6a00, 0xffefac66),
        new Color("Yellow", 0xffe100, 0xfff3da75), new Color("Green", 0x00ff2a, 0xff82d999),
        new Color("Teal", 0x00ffbf, 0xff59cbd1), new Color("Blue", 0x0033ff, 0xff71a5ef),
        new Color("Purple", 0x7a00ff, 0xffb08bef), new Color("Pink", 0xff3399, 0xffe782bd)};

    private static final int WARM = 0xffffad58, NEUTRAL = 0xfff7eed9, COOL = 0xffb6dbff;

    private Lights lights;
    private boolean custom = true; // color and warmth are open
    private final Runnable goHome = this::finish;
    private Slider warmth;
    private TextView kelvin;
    private LinearLayout advanced;
    private String room = "";
    private final List<Swatch> swatches = new ArrayList<>();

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

    private String roomName() { return lights.state.available ? lights.state.room : "Lights"; }

    @Override
    public void changed() {
        if (!room.equals(roomName())) {
            rebuild();
            return;
        }
        Lights.State s = lights.state;
        advanced.setVisibility(s.available ? View.VISIBLE : View.GONE);
        if (warmth == null) return;
        boolean white = s.on && s.color < 0 && s.kelvin > 0;
        kelvin.setText(white ? s.kelvin + " K" : "");
        if (s.kelvin > 0) {
            if (!warmth.held()) warmth.setProgress(Math.round((s.kelvin - Lights.MIN_KELVIN) / 100f));
            warmth.color(railColor(s.kelvin));
        }
        for (Swatch w : swatches) w.setChosen(s.on && s.color >= 0 && LightSetting.close(w.color.sent, s.color));
    }

    @Override View content() {
        swatches.clear();
        warmth = null;
        room = roomName();
        Stack v = new Stack(this, 1, 26);
        v.wide(new View(this), top());
        v.wide(header(room, this::finish, null), 48);
        v.gap(landscape() ? 16 : 48).wide(new LightPanel(this, null, landscape() ? 0.6f : 1, 26), -2);
        Stack more = new Stack(this, 1, 26);
        advanced = more;
        more.gap(41).line();
        LinearLayout head = row();
        head.addView(Look.text(this, "Color and warmth", 21, Look.WHITE, 0.8f), share());
        ImageView arrow = Look.icon(this, R.drawable.ic_chevron, Look.GRAY);
        arrow.setRotation(custom ? -90 : 90);
        head.addView(arrow, new LinearLayout.LayoutParams(dp(19), dp(19)));
        head.setContentDescription(custom ? "Hide color and warmth" : "Show color and warmth");
        tap(head, () -> {
            custom = !custom;
            rebuild();
        });
        more.gap(25).add(head, 48);
        if (custom) custom(more);
        more.wide(new View(this), 20);
        v.wide(more, -2);
        changed();
        return scroll(v);
    }

    /** The rail's color where the thumb is. */
    private static int railColor(int kelvin) {
        float at = 2f * (kelvin - Lights.MIN_KELVIN) / (Lights.MAX_KELVIN - Lights.MIN_KELVIN);
        return at < 1 ? mix(WARM, NEUTRAL, Math.max(0, at)) : mix(NEUTRAL, COOL, Math.min(1, at - 1));
    }

    private static int mix(int a, int b, float t) {
        return android.graphics.Color.rgb(Math.round(android.graphics.Color.red(a) * (1 - t) + android.graphics.Color.red(b) * t),
                Math.round(android.graphics.Color.green(a) * (1 - t) + android.graphics.Color.green(b) * t),
                Math.round(android.graphics.Color.blue(a) * (1 - t) + android.graphics.Color.blue(b) * t));
    }

    private void custom(Stack v) {
        LinearLayout words = row();
        words.addView(label("Warm", 15, Look.GRAY), share());
        kelvin = Look.text(this, "", 16, Look.AMBER, 0.5f);
        words.addView(kelvin);
        TextView cool = label("Cool", 15, Look.GRAY);
        cool.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        words.addView(cool, share());
        v.gap(16).add(words, line(24));

        warmth = new Slider(this, "White temperature", 11, 28, 0xffffc784)
                .spectrum(11, 3.5f, WARM, NEUTRAL, COOL)
                .onMove(n -> lights.kelvin(Lights.MIN_KELVIN + n * 100), true); // the last position always goes out
        warmth.setMax((Lights.MAX_KELVIN - Lights.MIN_KELVIN) / 100);
        v.gap(2).add(warmth, 48);

        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(20), 0, dp(20), 0);
        for (Color c : COLORS) {
            Swatch w = new Swatch(c);
            w.setContentDescription(c.name);
            tap(w, () -> lights.color(c.sent));
            row.addView(w, new LinearLayout.LayoutParams(0, -1, 1));
            swatches.add(w);
        }
        v.gap(23).wide(row, 48);
    }

    /** A round color to tap; ringed when it's the lights' color. */
    private final class Swatch extends View {
        final Color color;
        private boolean chosen;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatch(Color color) {
            super(LightsActivity.this);
            this.color = color;
            fill.setColor(color.shown);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(Look.WHITE);
        }

        void setChosen(boolean c) {
            if (chosen == c) return;
            chosen = c;
            setSelected(c);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(16), fill);
            if (chosen) c.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(20), ring);
        }
    }
}
