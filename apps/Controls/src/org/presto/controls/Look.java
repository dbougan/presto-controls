package org.presto.controls;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

/** Colors, type and shapes, the same on every screen. Sizes in dp, text in sp. */
final class Look {
    static final int WHITE = 0xfff6f6f6, GRAY = 0xffa5a5ac, QUIET = 0xff89898f, AMBER = 0xffffc17a;
    static final int TILE = 0xff141416, EDGE = 0xff262628, RAIL = 0xff29292d;
    static final int LIT_TILE = 0xff251a10, LIT_EDGE = 0xff97632e;
    /** How bold: Inter comes in one weight, a thin outline makes up the others. */
    static final float REGULAR = 0, MEDIUM = 0.65f, STRONG = 0.85f, BOLD = 1.1f;

    private Look() {}

    static float px(Context c, float dp) { return dp * c.getResources().getDisplayMetrics().density; }

    /** One line, cut off with dots. */
    static TextView text(Context c, String s, float sp, int color, float weight) {
        TextView t = new TextView(c);
        t.setTypeface(c.getResources().getFont(R.font.inter));
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setLetterSpacing(sp >= 19 ? -0.033f : -0.022f);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (weight > 0) {
            t.getPaint().setStyle(Paint.Style.FILL_AND_STROKE);
            t.getPaint().setStrokeJoin(Paint.Join.ROUND);
            t.getPaint().setStrokeWidth(t.getTextSize() / 33 * weight);
        }
        return t;
    }

    static ImageView icon(Context c, int icon, int color) {
        ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setImageResource(icon);
        v.setColorFilter(color);
        return v;
    }

    static GradientDrawable shape(Context c, int fill, int edge, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        if (edge != 0) g.setStroke(Math.round(px(c, 1)), edge);
        g.setCornerRadius(px(c, radius));
        return g;
    }

    /** Smaller than the view: what is touched reaches further than what is seen. */
    static Drawable inset(Context c, Drawable d, float by) {
        return by == 0 ? d : new InsetDrawable(d, 0, Math.round(px(c, by)), 0, Math.round(px(c, by)));
    }

    static void round(View v, float radius) {
        float r = px(v.getContext(), radius);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View x, Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), r); }
        });
        v.setClipToOutline(true);
    }
}
