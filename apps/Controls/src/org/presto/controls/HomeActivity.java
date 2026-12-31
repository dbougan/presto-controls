package org.presto.controls;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.presto.controls.music.Music;

/** The black home screen: the room's name, Music, Lights and a small gear. */
public final class HomeActivity extends KioskActivity {
    private static final int TITLE_HEIGHT = 44; // dp

    private TextView status;
    private String title = "";
    private boolean wifi = true;
    private String brief; // a short-lived message, wins over the standing one
    private Music music;
    private final Runnable musicChanged = this::musicChanged;
    private final Runnable clearBrief = () -> { brief = null; showStatus(); };
    private final Runnable checkWifi = () -> {
        if (getSystemService(ConnectivityManager.class).getActiveNetwork() == null) setWifi(false);
    };
    private final ConnectivityManager.NetworkCallback net = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network n) { setWifi(true); }

        @Override
        public void onLost(Network n) { setWifi(false); }
    };

    @Override
    protected void onCreate(Bundle b) {
        music = Music.get(this);
        super.onCreate(b);
        // At boot Wi-Fi needs a moment: only complain if it stays away.
        ui.postDelayed(checkWifi, 30_000);
        getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), net, ui);
    }

    /** A new title shows at once: this screen can stay up for weeks. */
    @Override
    void settingsChanged() {
        if (!title.equals(roomTitle())) rebuild();
    }

    @Override
    protected void onStart() {
        super.onStart();
        music.listen(musicChanged);
        rebuild();
    }

    @Override
    protected void onStop() {
        music.unlisten(musicChanged);
        super.onStop();
    }

    private void musicChanged() {
        if (music.failed()) say("Music unavailable");
        rebuild();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(net);
        super.onDestroy();
    }

    @Override
    boolean wholeScreen() { return true; }

    @Override
    View content() {
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout f = new FrameLayout(this);
        // Music and Lights stay in the middle, whether or not a song is on.
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        main.setGravity(Gravity.CENTER);
        main.addView(new IconButton(this, IconButton.Icon.MUSIC, "Music", dp(90), TEXT, this::openMusic));
        main.addView(new View(this), new LinearLayout.LayoutParams(dp(40), dp(40)));
        main.addView(new IconButton(this, IconButton.Icon.LIGHTS, "Lights", dp(90), TEXT,
                () -> startActivity(new Intent(this, LightsActivity.class))));
        f.addView(main, new FrameLayout.LayoutParams(-1, -1));

        // The room's name. A long one gets smaller.
        title = roomTitle();
        TextView name = NowPlaying.line(this, title, 32, TEXT, Gravity.CENTER);
        name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        name.setSingleLine(false); // a "single line" scrolls instead of shrinking
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(16, 32, 1, TypedValue.COMPLEX_UNIT_SP);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, dp(TITLE_HEIGHT), Gravity.TOP);
        np.setMargins(dp(land ? 88 : 28), titleTop(land), dp(land ? 88 : 28), 0);
        f.addView(name, np);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        gp.setMargins(0, dp(12), dp(9), 0); // in the corner, beside the camera; above the song's X
        f.addView(new IconButton(this, IconButton.Icon.SETTINGS, "Settings", dp(34), NowPlaying.FAINT,
                () -> startActivity(new Intent(this, SettingsActivity.class))), gp);

        boolean song = music.on(); // along the bottom
        int bottom = dp(12); // above the banner
        if (song) {
            int wide = getResources().getDisplayMetrics().widthPixels;
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(Math.min(dp(land ? 670 : 450), wide - dp(18)), -2,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            bp.bottomMargin = bottom;
            f.addView(NowPlaying.bar(this, music, land, this::openMusic), bp);
        }

        status = new TextView(this);
        status.setTextColor(Color.rgb(0x70, 0x70, 0x70));
        status.setTextSize(15);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        tp.setMargins(dp(land ? 88 : 28), 0, 0, bottom + dp(!song ? 12 : land ? 80 : 144)); // above the song
        f.addView(status, tp);
        showStatus();
        return f;
    }

    /** Upright below the front camera, which reaches 68 dp down. */
    private int titleTop(boolean land) { return dp(land ? 20 : 76); }

    @Override
    protected int volumeTop() {
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return title.isEmpty() ? 0 : titleTop(land) + dp(TITLE_HEIGHT + 8);
    }

    /** Set on the server's page; none until then. */
    private String roomTitle() {
        JSONObject home = SystemLink.get(this).settings("home");
        return home == null ? "" : home.optString("title").trim();
    }

    private void openMusic() { startActivity(new Intent(this, MusicActivity.class)); }

    private void setWifi(boolean on) {
        wifi = on;
        showStatus();
    }

    private void say(String s) {
        brief = s;
        showStatus();
        ui.removeCallbacks(clearBrief);
        ui.postDelayed(clearBrief, 5_000);
    }

    private void showStatus() { status.setText(brief != null ? brief : wifi ? "" : "No Wi-Fi"); }

    /** This is the root: Back goes nowhere. */
    @Override
    public void onBackPressed() {}
}
