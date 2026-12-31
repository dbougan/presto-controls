package org.presto.controls;

import android.view.View;
import android.widget.LinearLayout;

/** Views below each other, at the design's distances. On a shorter screen the gaps shrink, not the controls. */
final class Stack extends LinearLayout {
    private final KioskActivity a;
    private final float squeeze;
    private final int side;
    private float gap;

    /** squeeze: 1 for the design's gaps, less for smaller ones; side: free at the left and right, dp. */
    Stack(KioskActivity a, float squeeze, float side) {
        super(a);
        this.a = a;
        this.squeeze = squeeze;
        this.side = a.dp(side);
        setOrientation(VERTICAL);
        setClipChildren(false);
    }

    /** Before the next view. Below zero they overlap: their touch areas may, what is seen doesn't. */
    Stack gap(float dp) {
        gap += dp > 0 ? dp * squeeze : dp;
        return this;
    }

    /** height in dp, or -2 for as high as it needs to be. */
    Stack add(View v, float height) { return add(v, height, side); }

    /** From edge to edge. */
    Stack wide(View v, float height) { return add(v, height, 0); }

    private Stack add(View v, float height, int side) {
        LayoutParams p = new LayoutParams(-1, height < 0 ? -2 : a.dp(height));
        p.setMargins(side, a.dp(gap), side, 0);
        gap = 0;
        addView(v, p);
        return this;
    }

    Stack line() {
        View v = new View(a);
        v.setBackgroundColor(Look.EDGE);
        return add(v, 1);
    }
}
