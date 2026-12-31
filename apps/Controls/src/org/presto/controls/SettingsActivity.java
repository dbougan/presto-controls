package org.presto.controls;

import android.bluetooth.BluetoothDevice;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

/** Settings: the Bluetooth speaker and nothing else. */
public final class SettingsActivity extends KioskActivity {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private static final int FAINT = 0xff707070;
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
        back.setOnClickListener(x -> finish());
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
        ScrollView s = new ScrollView(this);
        s.addView(v);
        return s;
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
        t.setOnClickListener(x -> r.run());
        return t;
    }
}
