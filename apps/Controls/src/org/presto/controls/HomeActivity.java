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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.presto.controls.music.Music;

import java.util.List;

/** The room remote. Only the music area changes when the track or its art arrives. */
public final class HomeActivity extends KioskActivity {
    private static final long ABOUT_MS = 2 * 60_000; // untouched: the card closes, and the screen is as dark as before
    private TextView name, status;
    private FrameLayout playback;
    private float quickTile; // a favorite's cover, dp
    private VolumePanel volume;
    private Music music;
    private boolean wifi = true;
    private boolean about; // the card with the code to scan is open
    private final Runnable closeAbout = () -> showAbout(false);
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
        showAbout(false);
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(net);
        super.onDestroy();
    }

    @Override View content() {
        View page = landscape() ? wide() : tall();
        if (!about) return page;
        page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        FrameLayout both = new FrameLayout(this);
        both.addView(page);
        both.addView(new AboutCard(this, closeAbout));
        return both;
    }

    private void showAbout(boolean show) {
        ui.removeCallbacks(closeAbout);
        if (about == show) return;
        about = show;
        if (show) ui.postDelayed(closeAbout, ABOUT_MS);
        applyBrightness();
        rebuild();
    }

    @Override boolean scanningCode() { return about; }

    @Override void touched() {
        super.touched();
        if (!about) return;
        ui.removeCallbacks(closeAbout);
        ui.postDelayed(closeAbout, ABOUT_MS);
    }

    private View tall() {
        float tile = (roomWidth() - 52 - 24) / 3, music = Math.max(125 + 72, 27 + line(22) + tile + 12 + line(20) + 2);
        float f = squeeze(top() + 48 + LightPanel.CONTROLS + 1 + 48 + music + 91 + 8, 49 + LightPanel.GAPS + 40 + 35 + 13 + 30);
        Stack v = new Stack(this, f, 26);
        v.gap(0).wide(corners(), top());
        v.wide(titleRow(), 48);
        v.wide(status, -2);
        v.gap(49).wide(new LightPanel(this, this::openLights, f, 26), -2);
        v.gap(40).line();
        v.gap(35).add(musicHead(), 48);
        quickTile = tile;
        v.gap(13).wide(playback, music);
        volume = new VolumePanel(this, 26);
        v.gap(30).wide(volume, -2);
        settingsChanged();
        return scroll(v);
    }

    /** Lights at the left, music at the right. */
    private View wide() {
        float column = Math.min(360, (roomWidth() - 2 * 17) / 2), between = Math.min(92, roomWidth() - 2 * column);
        float f = squeeze(397 - 46, 46);
        Stack v = new Stack(this, f, 0);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.gap(15).add(titleRow(), 48);
        v.add(status, -2);
        LinearLayout both = new LinearLayout(this);
        both.setClipChildren(false);
        both.setGravity(Gravity.CENTER_HORIZONTAL);
        both.addView(new LightPanel(this, this::openLights, 1, 0), new LinearLayout.LayoutParams(dp(column), -2));
        View rule = new View(this);
        rule.setBackgroundColor(Look.EDGE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(1), dp(275));
        int beside = dp((between - 1) / 2);
        rp.setMargins(beside, 0, beside, 0);
        both.addView(rule, rp);
        Stack sound = new Stack(this, 1, 0);
        sound.add(musicHead(), 48);
        quickTile = Math.min(96, (column - 24) / 3);
        sound.gap(3).add(playback, 98 + line(60));
        volume = new VolumePanel(this, 0);
        sound.gap(3).add(volume, -2);
        both.addView(sound, new LinearLayout.LayoutParams(dp(column), -2));
        v.gap(31).add(both, -2);
        View title = v.getChildAt(0);
        LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) title.getLayoutParams();
        tp.leftMargin = tp.rightMargin = dp((roomWidth() - 2 * column - between) / 2 - 12);
        settingsChanged();
        return scroll(v);
    }

    /** About at the left and Settings at the right, level with the front camera between them. */
    private View corners() {
        FrameLayout f = new FrameLayout(this);
        if (holeMiddle() > 0) corners(f, Gravity.TOP, 15, holeMiddle() - IconButton.TOUCH / 2f);
        return f;
    }

    private void corners(FrameLayout f, int gravity, float side, float down) {
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(-2, -2, Gravity.START | gravity);
        ap.setMargins(dp(side), dp(down), 0, 0);
        f.addView(new IconButton(this, R.drawable.ic_info, "About Presto", 25, Look.GRAY, () -> showAbout(true)), ap);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | gravity);
        gp.setMargins(0, dp(down), dp(side), 0);
        f.addView(new IconButton(this, R.drawable.ic_gear, "Settings", 25, Look.GRAY,
                () -> startActivity(new Intent(this, SettingsActivity.class))), gp);
    }

    /** The room's name in the middle, with the corner icons beside it if the front camera isn't above. */
    private View titleRow() {
        FrameLayout f = new FrameLayout(this);
        name = Look.text(this, "", 21, Look.WHITE, Look.STRONG);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(false); // a "single line" is cut off instead of getting smaller
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(14, 21, 1, TypedValue.COMPLEX_UNIT_SP);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, dp(28), Gravity.CENTER_VERTICAL);
        int beside = dp(holeMiddle() > 0 ? 26 : 66);
        np.setMargins(beside, 0, beside, 0);
        f.addView(name, np);
        if (holeMiddle() == 0) corners(f, Gravity.CENTER_VERTICAL, landscape() ? 0 : 15, 0);
        status = label("", 15, Look.AMBER);
        status.setGravity(Gravity.CENTER);
        setWifi(wifi);
        playback = new FrameLayout(this);
        playback.setClipChildren(false);
        return f;
    }

    private View musicHead() {
        LinearLayout head = row();
        LinearLayout title = row();
        title.setContentDescription("Open music");
        title.addView(Look.icon(this, R.drawable.ic_music, Look.WHITE), new LinearLayout.LayoutParams(dp(30), dp(30)));
        title.addView(heading("Music"));
        title.addView(chevron());
        tap(title, this::openMusic);
        head.addView(title, new LinearLayout.LayoutParams(-2, -1));
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Pill browse = new Pill(this, R.drawable.ic_grid, 16, 9, "Browse", 15, 0.6f, 21, 3,
                () -> startActivity(new Intent(this, MusicActivity.class).putExtra("browse", true)))
                .lead(15).paint(0xffcccccc, 0xffcccccc, Look.TILE, Look.EDGE);
        browse.setMinimumWidth(dp(110));
        head.addView(browse, new LinearLayout.LayoutParams(-2, -1));
        return head;
    }

    /** Always as high, so what is above and below stays where it is. */
    private void refreshMusic() {
        boolean land = landscape();
        int side = land ? 0 : 26;
        playback.removeAllViews();
        if (music.on()) {
            playback.addView(NowPlaying.bar(this, music, land, side, this::openMusic));
        } else {
            Stack v = new Stack(this, 1, side);
            playback.addView(v);
            List<Music.Playlist> lists = music.playlists();
            String line = music.starting() ? "Starting " + music.name() + "…" : music.failed() ? music.problem()
                    : lists.isEmpty() ? "" : "Quick play";
            TextView said = label(line, music.failed() ? 15 : 16, music.failed() ? Look.AMBER : Look.GRAY);
            if (music.failed()) { // may need two lines: into the gaps around it
                said.setSingleLine(false);
                said.setMaxLines(2);
                v.add(said, line(22) + (land ? 8 : 27));
            } else {
                v.gap(land ? 4 : 12).add(said, line(22)).gap(land ? 4 : 15);
            }
            if (music.starting()) {
                v.add(action("Cancel", music::stop), 60);
            } else if (lists.isEmpty()) {
                v.add(new Pill(this, R.drawable.ic_search, 20, 10, "Search Spotify", 16, Look.MEDIUM, 18, 0,
                        () -> startActivity(new Intent(this, MusicActivity.class).putExtra("search", true))), 60);
            } else {
                LinearLayout quick = new LinearLayout(this);
                for (int i = 0; i < 3; i++) {
                    Music.Playlist p = i < lists.size() ? lists.get(i) : null;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                    if (i > 0) lp.leftMargin = dp(12);
                    quick.addView(p == null ? new View(this) : NowPlaying.playlist(this, p, quickTile, "",
                            () -> music.play(p.uri(), p.name())), lp);
                }
                v.add(quick, -2);
            }
        }
        feedback(playback);
    }

    private void openLights() { startActivity(new Intent(this, LightsActivity.class)); }
    private void openMusic() { startActivity(new Intent(this, MusicActivity.class)); }
    @Override protected void volumeChanged() { volume.update(); }
    @Override protected int volumeTop() { return dp(top() + 52); }

    private void setWifi(boolean on) {
        wifi = on;
        status.setText(on ? "" : "No Wi-Fi");
        status.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() { showAbout(false); }
}
