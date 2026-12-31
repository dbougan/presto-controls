package org.presto.controls;

import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.widget.SeekBar;

/** A flat rail with a round thumb that stays within the rail's ends. */
final class Slider extends SeekBar {
    interface Moved { void to(int value); }

    private final KioskActivity a;
    private final GradientDrawable fill, dot = new GradientDrawable();
    private final int thumb;
    private boolean held;
    private int floor;

    Slider(KioskActivity a, String label, float rail, float thumb, int color) {
        super(a);
        this.a = a;
        this.thumb = a.dp(thumb);
        setContentDescription(label);
        setBackground(null);
        setSplitTrack(false);
        fill = Look.shape(a, color, 0, rail / 2);
        rail(new LayerDrawable(new Drawable[] {Look.shape(a, Look.RAIL, 0, rail / 2),
                new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)}), rail);
        dot.setShape(GradientDrawable.OVAL);
        dot.setSize(this.thumb, this.thumb);
        dot.setColor(color);
        thumb(dot);
    }

    private void rail(LayerDrawable d, float height) {
        d.setId(0, android.R.id.background);
        if (d.getNumberOfLayers() > 1) d.setId(1, android.R.id.progress);
        setMinHeight(a.dp(height));
        setMaxHeight(a.dp(height));
        setProgressDrawable(d);
    }

    private void thumb(Drawable d) {
        setThumb(d);
        setThumbOffset(0);
        setPadding(0, 0, 0, 0);
    }

    /** The rail shows a range of colors, the thumb the chosen one within a white ring. */
    Slider spectrum(float height, float ring, int... colors) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        g.setCornerRadius(Look.px(a, height / 2));
        rail(new LayerDrawable(new Drawable[] {g}), height);
        dot.setStroke(a.dp(ring), Look.WHITE);
        return this;
    }

    void color(int color) {
        fill.setColor(color);
        dot.setColor(color);
    }

    /** While a finger is on it, news from elsewhere must not move it. */
    boolean held() { return held; }

    /** The rail starts at 0, but the thumb can't go below this. */
    Slider floor(int n) {
        floor = n;
        return this;
    }

    /** last: also when the finger lets go. */
    Slider onMove(Moved moved, boolean last) {
        setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int n, boolean user) {
                if (!user) return;
                if (n < floor) setProgress(floor);
                moved.to(Math.max(n, floor));
            }
            @Override public void onStartTrackingTouch(SeekBar b) { held = true; }
            @Override public void onStopTrackingTouch(SeekBar b) {
                held = false;
                if (last) moved.to(b.getProgress());
            }
        });
        return this;
    }
}
