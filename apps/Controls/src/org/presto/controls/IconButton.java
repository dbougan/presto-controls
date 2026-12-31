package org.presto.controls;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** A line icon above a word, gray on black. The music controls and the gear are icons only. */
final class IconButton extends View {
    enum Icon {
        MUSIC, LIGHTS, SETTINGS, PREVIOUS, PLAY, PAUSE, NEXT, POWER, CLOSE, HEART;

        boolean word() { return compareTo(LIGHTS) <= 0; }
    }

    private final Icon icon;
    private final String label;
    private final float size;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean lit;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);

    IconButton(Context c, Icon icon, String label, float sizePx, int color, Runnable action) {
        super(c);
        this.icon = icon;
        this.label = label;
        this.size = sizePx;
        line.setColor(color);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(sizePx / 18);
        text.setColor(color);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(sizePx * 0.3f);
        setContentDescription(label);
        setOnClickListener(v -> { KioskActivity.tick(v); action.run(); });
    }

    /** Another color, e.g. the power button: gray when off, lit when on. */
    void setColor(int color, boolean lit) {
        if (line.getColor() == color && this.lit == lit) return;
        line.setColor(color);
        text.setColor(color);
        glow.setColor(color & 0x00ffffff | 0x2e000000); // a faint disc of the same color
        this.lit = lit;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int side = (int) (size * (icon.word() ? 2.2f : 1.8f));
        side = Math.max(side, Math.round(48 * getResources().getDisplayMetrics().density));
        setMeasuredDimension(resolveSize(side, w), resolveSize(side, h));
    }

    /** A triangle pointing right (1) or left (-1), with a bar at its tip. */
    private void skip(Canvas g, float dir) {
        triangle(g, dir, 0.26f);
        g.drawLine(dir * size * 0.34f, -size * 0.26f, dir * size * 0.34f, size * 0.26f, line);
    }

    private void triangle(Canvas g, float dir, float r) {
        Path p = new Path();
        p.moveTo(-dir * size * r * 0.8f, -size * r);
        p.lineTo(dir * size * r, 0);
        p.lineTo(-dir * size * r * 0.8f, size * r);
        p.close();
        g.drawPath(p, line);
    }

    private void gear(Path p, double angle, float r, boolean first) {
        float x = (float) Math.cos(angle) * size * r, y = (float) Math.sin(angle) * size * r;
        if (first) p.moveTo(x, y);
        else p.lineTo(x, y);
    }

    @Override
    protected void onDraw(Canvas g) {
        float s = size;
        g.translate(getWidth() / 2f, getHeight() / 2f - (icon.word() ? s * 0.25f : 0)); // icon centre
        switch (icon) {
            case MUSIC: {
                g.drawCircle(-s * 0.27f, s * 0.32f, s * 0.14f, line);
                g.drawCircle(s * 0.27f, s * 0.22f, s * 0.14f, line);
                Path p = new Path();
                p.moveTo(-s * 0.13f, s * 0.32f);
                p.lineTo(-s * 0.13f, -s * 0.34f);
                p.lineTo(s * 0.41f, -s * 0.44f);
                p.lineTo(s * 0.41f, s * 0.22f);
                g.drawPath(p, line);
                break;
            }
            case LIGHTS: {
                g.drawArc(-s * 0.3f, -s * 0.48f, s * 0.3f, s * 0.12f, 130, 280, false, line);
                g.drawLine(-s * 0.19f, s * 0.05f, -s * 0.12f, s * 0.22f, line);
                g.drawLine(s * 0.19f, s * 0.05f, s * 0.12f, s * 0.22f, line);
                g.drawLine(-s * 0.12f, s * 0.22f, s * 0.12f, s * 0.22f, line);
                g.drawLine(-s * 0.08f, s * 0.36f, s * 0.08f, s * 0.36f, line);
                break;
            }
            case SETTINGS: { // a gear
                Path p = new Path();
                int teeth = 8;
                for (int i = 0; i < teeth; i++) {
                    double mid = 2 * Math.PI * i / teeth - Math.PI / 2;
                    // valley, up the tooth, across its top, down again
                    gear(p, mid - 0.24, 0.33f, i == 0);
                    gear(p, mid - 0.15, 0.45f, false);
                    gear(p, mid + 0.15, 0.45f, false);
                    gear(p, mid + 0.24, 0.33f, false);
                }
                p.close();
                g.drawPath(p, line);
                g.drawCircle(0, 0, s * 0.15f, line);
                break;
            }
            case PREVIOUS: skip(g, -1); break;
            case NEXT: skip(g, 1); break;
            case PLAY: triangle(g, 1, 0.36f); break;
            case POWER: { // a ring open at the top, a bar through the gap
                if (lit) g.drawCircle(0, 0, s * 0.62f, glow);
                g.drawArc(-s * 0.32f, -s * 0.32f, s * 0.32f, s * 0.32f, 300, 300, false, line);
                g.drawLine(0, -s * 0.44f, 0, -s * 0.04f, line);
                break;
            }
            case HEART: { // filled when lit
                Path p = new Path();
                p.moveTo(0, s * 0.38f);
                p.cubicTo(-s * 0.6f, 0, -s * 0.48f, -s * 0.36f, -s * 0.24f, -s * 0.36f);
                p.cubicTo(-s * 0.1f, -s * 0.36f, 0, -s * 0.27f, 0, -s * 0.16f);
                p.cubicTo(0, -s * 0.27f, s * 0.1f, -s * 0.36f, s * 0.24f, -s * 0.36f);
                p.cubicTo(s * 0.48f, -s * 0.36f, s * 0.6f, 0, 0, s * 0.38f);
                p.close();
                line.setStyle(lit ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                g.drawPath(p, line);
                break;
            }
            case CLOSE: { // an X
                g.drawLine(-s * 0.26f, -s * 0.26f, s * 0.26f, s * 0.26f, line);
                g.drawLine(-s * 0.26f, s * 0.26f, s * 0.26f, -s * 0.26f, line);
                break;
            }
            case PAUSE: {
                g.drawLine(-s * 0.16f, -s * 0.32f, -s * 0.16f, s * 0.32f, line);
                g.drawLine(s * 0.16f, -s * 0.32f, s * 0.16f, s * 0.32f, line);
                break;
            }
        }
        if (icon.word()) g.drawText(label, 0, s * 0.88f, text);
    }
}
