package org.presto.controls;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.presto.controls.music.Music;

/** What the home and the music screen show of a song or a playlist. */
final class NowPlaying {
    private NowPlaying() {}

    /** Song and controls on Home. side: from the edge to the cover, dp. */
    static View bar(KioskActivity a, Music m, boolean land, float side, Runnable open) {
        FrameLayout f = new FrameLayout(a);
        f.setClipChildren(false);
        int art = land ? 68 : 86;
        LinearLayout song = a.row();
        song.setContentDescription("Open the player");
        a.tap(song, open);
        song.addView(cover(a, m, land ? 10 : 12), new LinearLayout.LayoutParams(a.dp(art), a.dp(art)));
        LinearLayout words = a.column();
        words.setGravity(Gravity.CENTER_VERTICAL);
        words.setPadding(a.dp(land ? 16 : 18), 0, 0, 0);
        words.addView(Look.text(a, m.title(), land ? 19 : 21, Look.WHITE, 0.95f), new LinearLayout.LayoutParams(-1, a.dp(a.line(land ? 24 : 28))));
        words.addView(Look.text(a, m.artist(), land ? 15 : 16, 0xffbebec4, Look.REGULAR), new LinearLayout.LayoutParams(-1, a.dp(a.line(land ? 24 : 29))));
        words.addView(source(a, "Spotify", land ? 14 : 15, land ? 12 : 13), new LinearLayout.LayoutParams(-1, a.dp(a.line(land ? 23 : 29))));
        song.addView(words, new LinearLayout.LayoutParams(0, -1, 1));
        float high = Math.max(art, a.line(land ? 71 : 86));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, a.dp(high));
        sp.setMargins(a.dp(side), a.dp(12), a.dp(side + 41), 0); // clear of the X
        f.addView(song, sp);
        FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        xp.setMargins(0, a.dp(land ? -4 : 1), a.dp(side - 9), 0);
        f.addView(new IconButton(a, R.drawable.ic_close, "Stop the music", 19, Look.QUIET, m::stop), xp);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, a.dp(land ? 60 : 72));
        cp.topMargin = a.dp((land ? 98 : 125) - art + (land ? Math.max(art, high - 3) : high));
        f.addView(controls(a, m, land), cp);
        return f;
    }

    /** Spotify's mark and a word or two. */
    static LinearLayout source(KioskActivity a, String s, float icon, float sp) {
        LinearLayout v = a.row();
        ImageView mark = new ImageView(a);
        mark.setImageResource(R.drawable.ic_spotify); // has its own colors
        v.addView(mark, new LinearLayout.LayoutParams(a.dp(icon), a.dp(icon)));
        TextView t = Look.text(a, s, sp, Look.GRAY, Look.REGULAR);
        t.setPadding(a.dp(icon < 16 ? 6 : 8), 0, 0, 0);
        v.addView(t);
        return v;
    }

    /** Previous, play/pause, next. */
    static LinearLayout controls(KioskActivity a, Music m, boolean small) {
        LinearLayout v = a.row();
        v.setGravity(Gravity.CENTER);
        float skip = small ? 29 : 32;
        v.addView(new IconButton(a, R.drawable.ic_previous, "Previous song", skip, Look.WHITE, m::previous));
        IconButton play = new IconButton(a, m.playing() ? R.drawable.ic_pause : R.drawable.ic_play,
                m.playing() ? "Pause" : "Play", small ? 28 : 33, 0xff080808, m::toggle).circle(small ? 60 : 72, Look.WHITE);
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(-2, -2);
        mid.setMargins(a.dp(small ? 34 : 35), 0, a.dp(small ? 34 : 35), 0);
        v.addView(play, mid);
        v.addView(new IconButton(a, R.drawable.ic_next, "Next song", skip, Look.WHITE, m::next));
        return v;
    }

    /** Whole and unchanged, as Spotify asks. */
    static ImageView cover(KioskActivity a, Music m, float radius) {
        ImageView i = new ImageView(a);
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setBackgroundColor(Look.TILE);
        i.setImageBitmap(m.art());
        Look.round(i, radius);
        return i;
    }

    /** A playlist to start: its cover, a play mark and its name. size: the cover's, dp. */
    static View playlist(KioskActivity a, Music.Playlist p, float size, String state, Runnable tapped) {
        LinearLayout v = a.column();
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setContentDescription((state.isEmpty() ? "Play " : "Open the player for ") + p.name());
        FrameLayout f = new FrameLayout(a);
        ImageView art = new ImageView(a);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(Look.TILE);
        Look.round(art, 16);
        Covers.get(a).playlist(p.uri(), art);
        f.addView(art, new FrameLayout.LayoutParams(-1, -1));
        ImageView play = Look.icon(a, state.equals("Playing") ? R.drawable.ic_pause : R.drawable.ic_play, Look.WHITE);
        play.setBackground(Look.shape(a, 0xb8000000, 0, 17));
        play.setPadding(a.dp(9.5f), a.dp(9.5f), a.dp(9.5f), a.dp(9.5f));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(a.dp(34), a.dp(34), Gravity.BOTTOM | Gravity.START);
        pp.setMargins(a.dp(9), 0, 0, a.dp(9));
        f.addView(play, pp);
        v.addView(f, new LinearLayout.LayoutParams(a.dp(size), a.dp(size)));
        TextView name = Look.text(a, p.name(), 14.5f, state.isEmpty() ? Look.WHITE : Look.AMBER, 0.75f);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, a.dp(a.line(20)));
        np.topMargin = a.dp(size < 100 ? 4 : 12);
        v.addView(name, np);
        a.tap(v, tapped);
        return v;
    }

    static TextView line(KioskActivity a, String s, float sp, int color, int gravity) {
        TextView t = Look.text(a, s, sp, color, Look.REGULAR);
        t.setGravity(gravity);
        return t;
    }
}
