package org.presto.controls;

import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.presto.controls.music.Music;

import java.util.List;

/** The room remote. Only the music area changes when the track or its art arrives. */
public final class HomeActivity extends KioskActivity {
    private TextView name, status;
    private LinearLayout playback;
    private VolumePanel volume;
    private Music music;
    private boolean wifi = true;
    private final Runnable musicChanged = this::refreshMusic;
    private final ConnectivityManager.NetworkCallback net = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { setWifi(true); }
        @Override public void onLost(Network n) { setWifi(false); }
    };

    @Override protected void onCreate(Bundle b) {
        music = Music.get(this);
        super.onCreate(b);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        ui.postDelayed(() -> { if (cm.getActiveNetwork() == null) setWifi(false); }, 30_000);
        cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), net, ui);
    }

    @Override void settingsChanged() {
        JSONObject home = SystemLink.get(this).settings("home");
        name.setText(home == null ? "" : home.optString("title").trim());
        refreshMusic();
    }

    @Override protected void onStart() {
        super.onStart();
        music.listen(musicChanged);
        Lights.get(this).refresh();
        volume.update();
        refreshMusic();
    }

    @Override protected void onStop() {
        music.unlisten(musicChanged);
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(net);
        super.onDestroy();
    }

    @Override View content() {
        boolean land = landscape();
        LinearLayout page = column();
        page.setPadding(dp(land ? 16 : 24), dp(land ? 4 : 76), dp(land ? 16 : 24), dp(12));
        LinearLayout top = row();
        top.addView(new View(this), new LinearLayout.LayoutParams(dp(54), 1));
        name = label("", 27, TEXT);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(false);
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(16, 27, 1, TypedValue.COMPLEX_UNIT_SP);
        top.addView(name, share());
        top.addView(new IconButton(this, IconButton.Icon.SETTINGS, "Settings", dp(30), NowPlaying.FAINT,
                () -> startActivity(new Intent(this, SettingsActivity.class))));
        page.addView(top);
        status = label("", 16, GOLD);
        setWifi(wifi);
        page.addView(status);

        LinearLayout panels = land ? row() : column();
        panels.setGravity(Gravity.CENTER);
        LightPanel lights = new LightPanel(this, () -> startActivity(new Intent(this, LightsActivity.class)));
        panels.addView(lights, land ? share() : new LinearLayout.LayoutParams(-1, -2));
        View rule = new View(this);
        rule.setBackgroundColor(0xff323235);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(land ? dp(1) : -1, land ? dp(220) : dp(1));
        int gap = dp(land ? 16 : 24);
        line.setMargins(land ? gap : 0, land ? 0 : gap, land ? gap : 0, land ? 0 : gap);
        panels.addView(rule, line);

        LinearLayout sound = column();
        LinearLayout head = row();
        head.addView(new IconButton(this, IconButton.Icon.MUSIC, "Open music", dp(27), TEXT, this::openMusic));
        TextView heading = label("Music  ›", 23, TEXT);
        heading.setMinHeight(dp(50));
        tap(heading, this::openMusic);
        head.addView(heading, share());
        head.addView(action("Browse", () -> startActivity(new Intent(this, MusicActivity.class)
                .putExtra("browse", true))), new LinearLayout.LayoutParams(dp(90), -2));
        sound.addView(head);
        playback = column();
        playback.setGravity(Gravity.CENTER);
        playback.setMinimumHeight(dp(land ? 113 : 147));
        sound.addView(playback);
        volume = new VolumePanel(this);
        sound.addView(volume);
        panels.addView(sound, land ? share() : new LinearLayout.LayoutParams(-1, -2));
        page.addView(panels, new LinearLayout.LayoutParams(-1, -2, 1));
        settingsChanged();
        return scroll(page);
    }

    private void refreshMusic() {
        playback.removeAllViews();
        if (music.on()) {
            playback.addView(NowPlaying.bar(this, music, this::openMusic));
        } else if (music.starting()) {
            playback.addView(label("Starting " + music.name() + "…", 17, TEXT));
            playback.addView(action("Cancel", music::stop));
        } else {
            if (music.failed()) {
                TextView problem = label(music.problem(), 15, GOLD);
                problem.setSingleLine(false);
                playback.addView(problem);
            }
            List<Music.Playlist> lists = music.playlists();
            if (lists.isEmpty()) {
                TextView search = action("Search Spotify", () -> startActivity(new Intent(this, MusicActivity.class)
                        .putExtra("search", true)));
                search.setBackground(tile(false));
                playback.addView(search);
            } else {
                LinearLayout quick = row();
                for (Music.Playlist p : lists.subList(0, Math.min(3, lists.size()))) {
                    TextView t = action("▶\n" + p.name(), () -> music.play(p.uri(), p.name()));
                    t.setSingleLine(false);
                    t.setMaxLines(3);
                    t.setTextSize(16);
                    t.setContentDescription("Play " + p.name());
                    t.setBackground(tile(false));
                    t.setPadding(dp(5), 0, dp(5), 0);
                    LinearLayout.LayoutParams lp = share();
                    lp.height = dp(96);
                    lp.setMargins(dp(4), 0, dp(4), 0);
                    quick.addView(t, lp);
                }
                playback.addView(quick);
            }
        }
        feedback(playback);
    }

    private void openMusic() { startActivity(new Intent(this, MusicActivity.class)); }
    @Override protected void volumeChanged() { volume.update(); }
    @Override protected int volumeTop() { return dp(landscape() ? 60 : 132); }

    private void setWifi(boolean on) {
        wifi = on;
        status.setText(on ? "" : "No Wi-Fi");
        status.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() {}
}
