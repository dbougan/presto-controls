package org.presto.controls;

import android.bluetooth.BluetoothDevice;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

/** Speaker, About and local day/night brightness. */
public final class SettingsActivity extends KioskActivity {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private static final int FAINT = NowPlaying.FAINT;
    private boolean about;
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
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(28), dp(48), dp(28), dp(48));
        // Plain words, where the Music screen has its Back.
        TextView back = NowPlaying.line(this, "‹  Back", 18, TEXT, Gravity.CENTER_VERTICAL);
        back.setMinHeight(dp(56));
        tap(back, this::finish);
        v.addView(back);
        v.addView(text("Settings", 28, TEXT));
        v.addView(text("Speaker", 18, FAINT));
        if (speaker.saved() == null) {
            v.addView(text("No speaker yet. Music plays from the phone.", 17, FAINT));
        } else {
            boolean on = speaker.connected();
            v.addView(text(speaker.savedName(), 22, TEXT));
            v.addView(text(on ? "Connected" : "Not connected", 17, FAINT));
            if (confirmForget) {
                v.addView(text("Forget this speaker? It has to be paired again to use it.", 17, TEXT));
                v.addView(button("Yes, forget it", () -> { confirmForget = false; speaker.forget(); }));
                v.addView(button("Keep it", () -> { confirmForget = false; rebuild(); }));
            } else {
                v.addView(on ? button("Disconnect", speaker::disconnect) : button("Connect", speaker::connect));
                v.addView(button("Forget", () -> { confirmForget = true; rebuild(); }));
            }
        }
        if (!speaker.message().isEmpty()) v.addView(text(speaker.message(), 17, TEXT));
        if (!speaker.busy() && !confirmForget) {
            if (speaker.scanning()) {
                v.addView(text("Looking for speakers…", 17, FAINT));
                v.addView(text("Put the speaker in pairing mode.", 15, FAINT));
            } else {
                v.addView(button(speaker.saved() == null ? "Find a speaker" : "Find a different speaker", speaker::scan));
            }
            for (BluetoothDevice d : new ArrayList<>(speaker.found().values())) {
                v.addView(button(d.getName(), () -> speaker.pair(d)));
            }
        }
        v.addView(button("ⓘ   About Presto   ›", () -> showAbout(true)));
        v.addView(text("Screen brightness", 18, FAINT));
        displaySlider(v, false);
        displaySlider(v, true);
        ScrollView page = scroll(v);
        if (!about) return page;
        page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        page.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        FrameLayout overlay = new FrameLayout(this);
        overlay.addView(page);
        View shade = new View(this);
        shade.setBackgroundColor(0xc0000000);
        tap(shade, () -> showAbout(false));
        overlay.addView(shade);
        overlay.addView(aboutCard(), new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        return overlay;
    }

    private void displaySlider(LinearLayout v, boolean night) {
        String when = night ? "Night (9 pm to 7 am)" : "Day (7 am to 9 pm)";
        TextView value = text(when + "   " + displayLevel(night) + "%", 16, TEXT);
        v.addView(value);
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(when + " screen brightness");
        slider.setMin(MIN_LEVEL);
        slider.setMax(100);
        slider.setProgress(displayLevel(night));
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(GOLD));
        slider.setThumbTintList(android.content.res.ColorStateList.valueOf(GOLD));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int n, boolean user) {
                if (!user) return;
                value.setText(when + "   " + n + "%");
                getSharedPreferences("display", 0).edit().putInt(night ? "night" : "day", n).apply();
                applyBrightness();
            }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
        });
        v.addView(slider, new LinearLayout.LayoutParams(-1, dp(52)));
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
        card.setClickable(true);
        card.setAccessibilityPaneTitle("About Presto");
        card.setPadding(dp(20), dp(16), dp(20), dp(18));
        GradientDrawable bg = tile(false);
        bg.setColor(0xff171719);
        bg.setCornerRadius(dp(24));
        card.setBackground(bg);
        LinearLayout words = column();
        words.setGravity(Gravity.CENTER);
        ImageView qr = new ImageView(this);
        qr.setImageResource(R.drawable.presto_source);
        qr.setContentDescription("QR code for Presto on GitHub");
        int side = dp(185);
        if (wide) {
            card.addView(qr, new LinearLayout.LayoutParams(side, side));
            words.setPadding(dp(20), 0, 0, 0);
        }
        words.addView(text("Presto", 27, TEXT));
        TextView description = text("Presto is an open-source remote for this room. It controls the lights through Home Assistant and plays music from Spotify.", 16, FAINT);
        description.setGravity(Gravity.CENTER);
        words.addView(description);
        if (!wide) words.addView(qr, new LinearLayout.LayoutParams(side, side));
        words.addView(text("Scan to view the code on GitHub", 16, TEXT));
        TextView url = text("github.com/dbougan/presto-os", 14, FAINT);
        url.setPadding(0, 0, 0, dp(14));
        words.addView(url);
        TextView done = action("Done", () -> showAbout(false));
        done.setTextColor(GOLD);
        done.setBackground(tile(true));
        words.addView(done);
        card.addView(words, wide ? share() : new LinearLayout.LayoutParams(-1, -2));
        int margin = Math.max(dp(14), (getResources().getDisplayMetrics().widthPixels - dp(wide ? 750 : 348)) / 2);
        ScrollView host = new ScrollView(this);
        host.setPadding(margin, wide ? dp(8) : camera.top, margin, dp(8));
        host.addView(card);
        tap(host, () -> showAbout(false));
        return host;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, dp(10), 0, dp(10));
        return t;
    }

    private TextView button(String s, Runnable r) {
        TextView t = text(s, 19, TEXT);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(60));
        t.setPadding(dp(20), 0, dp(20), 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.BLACK);
        g.setStroke(dp(1), 0xff404040);
        g.setCornerRadius(dp(12));
        t.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(8), 0, dp(8));
        t.setLayoutParams(p);
        tap(t, r);
        return t;
    }
}
