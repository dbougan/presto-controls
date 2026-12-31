package org.presto.controls;

import android.graphics.drawable.GradientDrawable;
import android.widget.ImageView;

/** An icon to tap. What is touched is at least 48 dp, whatever the icon's size. */
final class IconButton extends ImageView {
    static final int TOUCH = 48;
    private final KioskActivity a;
    private final float size;
    private int side;

    IconButton(KioskActivity a, int icon, String label, float size, int color, Runnable action) {
        super(a);
        this.a = a;
        this.size = size;
        setScaleType(ScaleType.FIT_CENTER);
        setImageResource(icon);
        setColorFilter(color);
        setContentDescription(label);
        side(Math.max(TOUCH, size));
        a.tap(this, action);
    }

    private void side(float dp) {
        side = a.dp(dp);
        int p = (side - a.dp(size)) / 2;
        setPadding(p, p, p, p);
    }

    /** On a filled circle. */
    IconButton circle(float diameter, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        setBackground(g);
        side(diameter);
        return this;
    }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(side, side); }
}
