package org.presto.controls;

import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.presto.controls.music.Music;

/** What the home and the music screen show of a song. */
final class NowPlaying {
    static final int FAINT = 0xffb4b4ba;

    private NowPlaying() {}

    /** Song details and transport on Home. */
    static View bar(KioskActivity a, Music m, Runnable open) {
        LinearLayout song = new LinearLayout(a);
        song.setGravity(Gravity.CENTER_VERTICAL);
        a.tap(song, open);
        song.setContentDescription("Open the player");
        song.addView(cover(a, m), new LinearLayout.LayoutParams(a.dp(64), a.dp(64)));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(a.dp(14), 0, 0, 0);
        words.addView(line(a, m.title(), 18, KioskActivity.TEXT, Gravity.START));
        words.addView(line(a, m.artist(), 15, FAINT, Gravity.START));
        words.addView(line(a, "Spotify", 12, FAINT, Gravity.START));
        song.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout v = a.column();
        song.setPadding(0, 0, a.dp(36), 0); // clear of the X
        v.addView(song);
        v.addView(controls(a, m, 34), new LinearLayout.LayoutParams(-1, -2));
        // The X is a small mark in a larger touch area, so that area reaches past the corner.
        FrameLayout f = new FrameLayout(a);
        FrameLayout.LayoutParams in = new FrameLayout.LayoutParams(-1, -2);
        in.setMargins(a.dp(15), a.dp(12), a.dp(15), 0);
        f.addView(v, in);
        f.addView(new IconButton(a, IconButton.Icon.CLOSE, "Stop the music", a.dp(26), FAINT, m::stop),
                new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        return f;
    }

    /** Previous, play/pause, next. */
    static LinearLayout controls(KioskActivity a, Music m, int sizeDp) {
        LinearLayout v = new LinearLayout(a);
        v.setGravity(Gravity.CENTER);
        v.addView(new IconButton(a, IconButton.Icon.PREVIOUS, "Previous song", a.dp(sizeDp), KioskActivity.TEXT, m::previous));
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(-2, -2);
        mid.setMargins(a.dp(18), 0, a.dp(18), 0);
        IconButton play = new IconButton(a, m.playing() ? IconButton.Icon.PAUSE : IconButton.Icon.PLAY,
                m.playing() ? "Pause" : "Play", a.dp(sizeDp), 0xff090909, m::toggle);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(KioskActivity.TEXT);
        play.setBackground(circle);
        v.addView(play, mid);
        v.addView(new IconButton(a, IconButton.Icon.NEXT, "Next song", a.dp(sizeDp), KioskActivity.TEXT, m::next));
        return v;
    }

    /** Whole and unchanged, as Spotify asks; only as dim as the rest of the screen. */
    static ImageView cover(KioskActivity a, Music m) {
        ImageView i = new ImageView(a);
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setAlpha(0.75f);
        i.setImageBitmap(m.art());
        return i;
    }

    static TextView line(KioskActivity a, String s, int sp, int color, int gravity) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(gravity);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
