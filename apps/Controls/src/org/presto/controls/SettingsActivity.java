package org.presto.controls;

import android.bluetooth.BluetoothDevice;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

/** Speaker, About and local day/night brightness. */
public final class SettingsActivity extends KioskActivity {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private boolean about;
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
        LinearLayout more = link("About Presto", 20, Look.WHITE, 0.75f, () -> showAbout(true));
        more.addView(Look.icon(this, R.drawable.ic_info, Look.GRAY), 0, new LinearLayout.LayoutParams(dp(26), dp(24)));
        more.getChildAt(1).setPadding(dp(15), 0, 0, 0);
        v.gap(23).add(more, 48);
        v.gap(23).line();
        v.gap(34).add(section(R.drawable.ic_sun, 26, "Screen brightness"), 48);
        displaySlider(v.gap(25), "Day", "7 am – 9 pm", false);
        displaySlider(v.gap(32), "Night", "9 pm – 7 am", true);
        v.wide(new View(this), 24);
        ScrollView page = scroll(v);
        if (listY > 0) page.post(() -> page.scrollTo(0, listY));
        page.setOnScrollChangeListener((x, l, t, ol, ot) -> listY = t);
        if (!about) return page;
        page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        page.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        FrameLayout overlay = new FrameLayout(this);
        overlay.addView(page);
        View shade = new View(this);
        shade.setBackgroundColor(0xb7000000);
        shade.setContentDescription("Close");
        tap(shade, () -> showAbout(false));
        overlay.addView(shade);
        // No wider than the card, so a touch beside it reaches the shade.
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(Math.min(landscape() ? 640 : 356, roomWidth() - 28)),
                -2, Gravity.CENTER);
        ScrollView host = new ScrollView(this);
        host.setVerticalScrollBarEnabled(false);
        host.addView(aboutCard());
        cp.topMargin = cp.bottomMargin = dp(8);
        overlay.addView(host, cp);
        return overlay;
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

    @Override boolean scanningCode() { return about; }

    @Override public void onBackPressed() {
        if (about) showAbout(false);
        else finish();
    }

    private void showAbout(boolean show) {
        about = show;
        applyBrightness();
        rebuild();
    }

    private View aboutCard() {
        boolean wide = landscape();
        LinearLayout card = wide ? row() : column();
        card.setGravity(Gravity.CENTER);
        card.setClickable(true); // a touch on it doesn't close it
        card.setAccessibilityPaneTitle("About Presto");
        card.setBackground(Look.shape(this, 0xff171719, 0xff333336, 30));
        card.setPadding(dp(24), dp(24), dp(24), dp(25));
        ImageView qr = new ImageView(this);
        qr.setImageResource(R.drawable.presto_source);
        qr.setContentDescription("QR code for Presto on GitHub");
        qr.setPadding(dp(8), dp(8), dp(8), dp(8));
        qr.setBackground(Look.shape(this, 0xffffffff, 0, 17));
        LinearLayout.LayoutParams code = new LinearLayout.LayoutParams(dp(201), dp(201));
        Stack words = new Stack(this, 1, 0);
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        words.add(centred(Look.text(this, "Presto", 32, Look.WHITE, 1.1f)), line(wide ? 40 : 50));
        TextView what = centred(words("An open-source remote for this room. Control the lights with Home Assistant and play music with Spotify.",
                16, 0xffc3c3c8));
        what.setLineHeight(dp(25));
        what.setPadding(dp(8), 0, dp(8), 0);
        words.gap(wide ? 4 : 10).add(what, -2);
        if (wide) {
            card.addView(qr, code);
            LinearLayout.LayoutParams wp = share();
            wp.leftMargin = dp(24);
            card.addView(words, wp);
        } else {
            FrameLayout place = new FrameLayout(this);
            place.addView(qr, new FrameLayout.LayoutParams(dp(201), dp(201), Gravity.CENTER));
            words.gap(24).add(place, 201);
            card.addView(words, new LinearLayout.LayoutParams(-1, -2));
        }
        words.gap(wide ? 8 : 26).add(centred(Look.text(this, "Scan to view the code", 17, Look.WHITE, 0.75f)), line(22));
        words.gap(6).add(centred(label("github.com/dbougan/presto-os", 15, Look.GRAY)), line(20));
        words.gap(wide ? 12 : 26).add(new Pill(this, 0, 0, 0, "Done", 17, 0.9f, 17, 0, () -> showAbout(false))
                .paint(0, Look.AMBER, 0xff33261a, 0xff6e502f), 56);
        return card;
    }

    private static TextView centred(TextView t) {
        t.setGravity(Gravity.CENTER);
        return t;
    }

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
