package org.presto.controls;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** What Presto is, with a code to scan, over a screen that gets darker. A touch beside it closes it. */
final class AboutCard extends FrameLayout {
    private final KioskActivity a;

    AboutCard(KioskActivity a, Runnable close) {
        super(a);
        this.a = a;
        View shade = new View(a);
        shade.setBackgroundColor(0xb7000000);
        shade.setContentDescription("Close");
        a.tap(shade, close);
        addView(shade);
        // No wider than the card, so a touch beside it reaches the shade.
        LayoutParams p = new LayoutParams(a.dp(Math.min(a.landscape() ? 640 : 356, a.roomWidth() - 28)), -2, Gravity.CENTER);
        p.topMargin = p.bottomMargin = a.dp(8);
        ScrollView host = new ScrollView(a);
        host.setVerticalScrollBarEnabled(false);
        host.addView(card(close));
        addView(host, p);
    }

    private View card(Runnable close) {
        boolean wide = a.landscape();
        LinearLayout card = wide ? a.row() : a.column();
        card.setGravity(Gravity.CENTER);
        card.setClickable(true); // a touch on it doesn't close it
        card.setAccessibilityPaneTitle("About Presto");
        card.setBackground(Look.shape(a, 0xff171719, 0xff333336, 30));
        card.setPadding(a.dp(24), a.dp(24), a.dp(24), a.dp(25));
        ImageView qr = new ImageView(a);
        qr.setImageResource(R.drawable.presto_source);
        qr.setContentDescription("QR code for Presto on GitHub");
        qr.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8));
        qr.setBackground(Look.shape(a, 0xffffffff, 0, 17));
        LinearLayout.LayoutParams code = new LinearLayout.LayoutParams(a.dp(201), a.dp(201));
        Stack words = new Stack(a, 1, 0);
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        words.add(centred(Look.text(a, "Presto", 32, Look.WHITE, 1.1f)), a.line(wide ? 40 : 50));
        TextView what = centred(a.label("An open-source remote for this room. Control the lights with Home Assistant and play music with Spotify.",
                16, 0xffc3c3c8));
        what.setSingleLine(false);
        what.setEllipsize(null);
        what.setLineHeight(a.dp(25));
        what.setPadding(a.dp(8), 0, a.dp(8), 0);
        words.gap(wide ? 4 : 10).add(what, -2);
        if (wide) {
            card.addView(qr, code);
            LinearLayout.LayoutParams wp = a.share();
            wp.leftMargin = a.dp(24);
            card.addView(words, wp);
        } else {
            FrameLayout place = new FrameLayout(a);
            place.addView(qr, new FrameLayout.LayoutParams(a.dp(201), a.dp(201), Gravity.CENTER));
            words.gap(24).add(place, 201);
            card.addView(words, new LinearLayout.LayoutParams(-1, -2));
        }
        words.gap(wide ? 8 : 26).add(centred(Look.text(a, "Scan to view the code", 17, Look.WHITE, 0.75f)), a.line(22));
        words.gap(6).add(centred(a.label("github.com/dbougan/presto-os", 15, Look.GRAY)), a.line(20));
        words.gap(wide ? 12 : 26).add(new Pill(a, 0, 0, 0, "Done", 17, 0.9f, 17, 0, close)
                .paint(0, Look.AMBER, 0xff33261a, 0xff6e502f), 56);
        return card;
    }

    private static TextView centred(TextView t) {
        t.setGravity(Gravity.CENTER);
        return t;
    }
}
