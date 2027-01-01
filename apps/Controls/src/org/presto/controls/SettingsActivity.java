package org.presto.controls;

import android.bluetooth.BluetoothDevice;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

/** Speaker and local day/night brightness. */
public final class SettingsActivity extends KioskActivity {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private int listY; // how far down the page is; it is built again at every change
    private Speaker speaker;
    private boolean confirmForget;
    private final Runnable goHome = this::finish;

    @Override
    protected void onCreate(Bundle b) {
        speaker = Speaker.get(this);
        super.onCreate(b);
    }

    @Override
    protected void onStart() {
        super.onStart();
        speaker.setListener(this::rebuild);
        rebuild();
    }

    @Override
    protected void onStop() {
        speaker.setListener(null);
        speaker.stopScan();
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
    View content() {
        Stack v = new Stack(this, 1, 26);
        v.wide(new View(this), top());
        v.wide(header("Settings", this::finish, null), 48);
        v.gap(landscape() ? 16 : 44).add(section(R.drawable.ic_speaker, 27, "Bluetooth speaker"), 48);
        speaker(v);
        v.gap(20).line();
        v.gap(34).add(section(R.drawable.ic_sun, 26, "Screen brightness"), 48);
        displaySlider(v.gap(25), "Day", "7 am – 9 pm", false);
        displaySlider(v.gap(32), "Night", "9 pm – 7 am", true);
        v.wide(new View(this), 24);
        ScrollView page = scroll(v);
        if (listY > 0) page.post(() -> page.scrollTo(0, listY));
        page.setOnScrollChangeListener((x, l, t, ol, ot) -> listY = t);
        return page;
    }

    /** The speaker's part: which one, how it is, and what can be done. */
    private void speaker(Stack v) {
        if (speaker.saved() == null) {
            v.gap(19).add(label("No speaker yet. Music plays from the phone.", 15, Look.GRAY), line(26));
        } else {
            boolean on = speaker.connected();
            v.gap(19).add(Look.text(this, speaker.savedName(), 19, Look.WHITE, 0.6f), line(26));
            LinearLayout state = row();
            View dot = new View(this);
            dot.setBackground(Look.shape(this, on ? 0xff99c8ac : Look.QUIET, 0, 4));
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(dp(8), dp(8));
            place.setMargins(dp(1), 0, dp(9), 0);
            state.addView(dot, place);
            state.addView(label(on ? "Connected" : "Not connected", 15, Look.GRAY));
            v.gap(10).add(state, line(22));
            if (confirmForget) {
                v.gap(16).add(words("Forget this speaker? It has to be paired again to use it.", 16, Look.WHITE), -2);
                v.gap(16).add(two(button("Keep it", () -> { confirmForget = false; rebuild(); }),
                        button("Yes, forget it", () -> { confirmForget = false; speaker.forget(); })), 54);
            } else {
                v.gap(23).add(two(on ? button("Disconnect", speaker::disconnect) : button("Connect", speaker::connect),
                        button("Forget", () -> { confirmForget = true; rebuild(); })), 54);
            }
        }
        if (!speaker.message().isEmpty()) v.gap(16).add(words(speaker.message(), 16, Look.AMBER), -2);
        if (speaker.busy() || confirmForget) return;
        if (speaker.scanning()) {
            v.gap(16).add(words("Looking for speakers…\nPut the speaker in pairing mode.", 15, Look.GRAY), -2);
        } else {
            v.gap(15).add(link(speaker.saved() == null ? "Find a speaker" : "Find another speaker", 16, Look.GRAY, 0, speaker::scan), 48);
        }
        for (BluetoothDevice d : new ArrayList<>(speaker.found().values())) {
            v.gap(12).add(button(d.getName(), () -> speaker.pair(d)), 54);
        }
    }

    private void displaySlider(Stack v, String name, String hours, boolean night) {
        LinearLayout words = row();
        words.addView(Look.text(this, name, 18, Look.WHITE, 0.75f));
        TextView when = label(hours, 15, Look.GRAY);
        when.setPadding(dp(12), 0, 0, 0);
        words.addView(when, share());
        TextView value = Look.text(this, displayLevel(night) + "%", 17, Look.AMBER, 0.5f);
        words.addView(value);
        v.add(words, line(24));
        Slider slider = new Slider(this, name + " screen brightness", 8, 24, Look.AMBER).onMove(n -> {
            value.setText(n + "%");
            getSharedPreferences("display", 0).edit().putInt(night ? "night" : "day", n).apply();
            applyBrightness();
        }, false).floor(MIN_LEVEL);
        slider.setMax(100);
        slider.setProgress(displayLevel(night));
        v.gap(8).add(slider, 48);
    }

    @Override public void onBackPressed() { finish(); }

    private View section(int icon, float size, String name) {
        LinearLayout v = row();
        v.addView(Look.icon(this, icon, Look.WHITE), new LinearLayout.LayoutParams(dp(27), dp(size)));
        TextView t = Look.text(this, name, 25, Look.WHITE, 1);
        t.setPadding(dp(12), 0, 0, 0);
        v.addView(t);
        return v;
    }

    /** A line that leads somewhere. */
    private LinearLayout link(String s, float sp, int color, float weight, Runnable r) {
        LinearLayout v = row();
        v.addView(Look.text(this, s, sp, color, weight), share());
        v.addView(Look.icon(this, R.drawable.ic_chevron, Look.GRAY), new LinearLayout.LayoutParams(dp(18), dp(18)));
        v.setPadding(0, 0, dp(3), 0);
        v.setContentDescription(s);
        tap(v, r);
        return v;
    }

    /** More than one line, if needed. */
    private TextView words(String s, float sp, int color) {
        TextView t = label(s, sp, color);
        t.setSingleLine(false);
        t.setEllipsize(null);
        return t;
    }

    private Pill button(String s, Runnable r) { return new Pill(this, 0, 0, 0, s, 16, 0.65f, 15, 0, r); }

    private View two(View a, View b) {
        LinearLayout v = new LinearLayout(this);
        v.addView(a, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        p.leftMargin = dp(12);
        v.addView(b, p);
        return v;
    }
}
