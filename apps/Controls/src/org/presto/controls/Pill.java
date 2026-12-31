package org.presto.controls;

import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A button: an icon (or none) and a word on a rounded tile. */
final class Pill extends LinearLayout {
    private final KioskActivity a;
    private final ImageView icon;
    private final float radius, inset;
    private int lead;
    final TextView text;

    /** inset: how much less high the tile is than the touch area, above and below. */
    Pill(KioskActivity a, int icon, float iconSize, float gap, String s, float sp, float weight, float radius,
            float inset, Runnable action) {
        super(a);
        this.a = a;
        this.radius = radius;
        this.inset = inset;
        setGravity(Gravity.CENTER);
        this.icon = icon == 0 ? null : Look.icon(a, icon, Look.WHITE);
        if (icon != 0) addView(this.icon, new LayoutParams(a.dp(iconSize), a.dp(iconSize)));
        text = Look.text(a, s, sp, Look.WHITE, weight);
        LayoutParams p = new LayoutParams(-2, -2);
        p.leftMargin = icon == 0 ? 0 : a.dp(gap);
        addView(text, p);
        setContentDescription(s);
        paint(Look.WHITE, Look.WHITE, Look.TILE, Look.EDGE);
        a.tap(this, action);
    }

    /** The icon starts this far in, instead of everything in the middle. */
    Pill lead(float dp) {
        setGravity(Gravity.CENTER_VERTICAL);
        lead = a.dp(dp);
        setPadding(lead, 0, a.dp(12), 0);
        return this;
    }

    Pill paint(int iconColor, int textColor, int fill, int edge) {
        if (icon != null) icon.setColorFilter(iconColor);
        text.setTextColor(textColor);
        setBackground(Look.inset(a, Look.shape(a, fill, edge, radius), inset)); // sets the padding too
        setPadding(lead, 0, lead == 0 ? 0 : a.dp(12), 0);
        return this;
    }
}
