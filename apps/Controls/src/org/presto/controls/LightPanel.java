package org.presto.controls;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Shared by Home (compact) and the Lights screen. The controls stay in
 * place as news about the room arrives, especially during a drag. */
final class LightPanel extends FrameLayout implements Lights.Listener {
    private static final int COLUMNS = 3;
    private final KioskActivity a;
    private final Lights lights;
    private final boolean compact;
    private final Pill power, retry;
    private final TextView percent;
    private final ImageView bulb;
    private final Slider level;
    private final LinearLayout presets;
    private final View[] needLights;
    private final List<Tile> tiles = new ArrayList<>();
    private List<Lights.Preset> shown = List.of();
    private Pill restore;
    private boolean adaptive;

    /** What Home's version takes besides its gaps, and the gaps, dp. */
    static final float CONTROLS = 48 + 24 + 48 + 100, GAPS = 29 + 6 + 20;

    /** open: what the heading leads to, on Home; null on the Lights screen. side: free at the edges, dp. */
    LightPanel(KioskActivity a, Runnable open, float squeeze, float side) {
        super(a);
        this.a = a;
        compact = open != null;
        lights = Lights.get(a);
        setClipChildren(false);
        Stack v = new Stack(a, squeeze, side);
        addView(v);

        LinearLayout head = a.row();
        LinearLayout title = a.row();
        bulb = Look.icon(a, R.drawable.ic_bulb, Look.GRAY);
        title.addView(bulb, new LinearLayout.LayoutParams(a.dp(30), a.dp(30)));
        title.addView(a.heading("Lights"));
        if (compact) {
            title.addView(a.chevron());
            title.setContentDescription("Open lights");
            a.tap(title, open);
        }
        head.addView(title, new LinearLayout.LayoutParams(-2, -1));
        head.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        power = new Pill(a, R.drawable.ic_power, 19, 10, "", 17, 0.8f, 23, 1, () -> lights.on(!lights.state.on)).lead(21);
        power.setMinimumWidth(a.dp(96));
        head.addView(power, new LinearLayout.LayoutParams(-2, -1));
        v.add(head, 48);

        LinearLayout values = a.row();
        values.addView(a.label("Brightness", compact ? 16 : 18, Look.GRAY), a.share());
        percent = Look.text(a, "", compact ? 19 : 30, Look.GRAY, 0.9f);
        values.addView(percent);
        v.gap(compact ? 29 : 33).add(values, a.line(compact ? 24 : 36));
        level = new Slider(a, "Brightness", compact ? 11 : 15, compact ? 27 : 33, Look.GRAY).onMove(lights::brightness, false);
        level.setMin(1);
        level.setMax(100);
        v.gap(compact ? 6 : 12).add(level, 48);
        TextView name = null;
        if (!compact) {
            name = Look.text(a, "Presets", 21, Look.WHITE, 0.8f);
            v.gap(37).add(name, a.line(28));
        }
        presets = a.column();
        v.gap(20).add(presets, compact ? 80 + a.line(20) : -2);
        needLights = name == null ? new View[] {power, values, level, presets} : new View[] {power, values, level, presets, name};

        // Over the place of the controls, so nothing below moves.
        retry = new Pill(a, 0, 0, 0, "", 15, Look.MEDIUM, 18, 0, lights::refresh)
                .paint(0, Look.AMBER, Look.TILE, Look.EDGE);
        LayoutParams rp = new LayoutParams(-1, a.dp(60), Gravity.TOP);
        rp.setMargins(a.dp(side), a.dp(80), a.dp(side), 0);
        addView(retry, rp);
        changed();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lights.listen(this);
    }

    @Override protected void onDetachedFromWindow() {
        lights.unlisten(this);
        super.onDetachedFromWindow();
    }

    private void build(Lights.State s) {
        shown = s.presets;
        adaptive = s.adaptive;
        tiles.clear();
        presets.removeAllViews();
        int count = compact ? Math.min(COLUMNS, shown.size()) : shown.size();
        // Four fit beside each other, instead of one alone on a second row, unless the text is larger.
        int columns = count == 4 && a.line(1) == 1 ? 4 : COLUMNS;
        for (int i = 0; i < count; i += columns) {
            LinearLayout row = line(compact ? 80 + a.line(20) : 80 + a.line(36));
            for (int j = i; j < i + columns; j++) {
                if (j >= count) {
                    cell(row, new View(a)); // as wide as the others
                    continue;
                }
                Lights.Preset p = shown.get(j);
                Tile t = new Tile(p);
                a.tap(t, () -> lights.preset(p));
                cell(row, t);
                tiles.add(t);
            }
        }
        if (!compact) {
            LinearLayout row = line(60);
            if (adaptive) cell(row, wide(R.drawable.ic_adaptive, "Adaptive", lights::adaptive));
            restore = wide(R.drawable.ic_history, "Last used", lights::restore);
            cell(row, restore);
        }
        a.feedback(presets);
    }

    private LinearLayout line(float height) {
        LinearLayout row = new LinearLayout(a);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, a.dp(height));
        if (presets.getChildCount() > 0) p.topMargin = a.dp(12);
        presets.addView(row, p);
        return row;
    }

    private void cell(LinearLayout row, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) p.leftMargin = a.dp(12);
        row.addView(v, p);
    }

    private Pill wide(int icon, String s, Runnable r) {
        return new Pill(a, icon, 22, 10, s, 16, 0.55f, 18, 0, r).lead(24).paint(Look.GRAY, Look.WHITE, Look.TILE, Look.EDGE);
    }

    @Override public void changed() {
        Lights.State s = lights.state;
        for (View v : needLights) v.setVisibility(s.available ? VISIBLE : INVISIBLE);
        retry.setVisibility(s.available ? GONE : VISIBLE);
        retry.text.setText(s.loaded ? s.error + "  ·  Retry" : "Connecting…");
        retry.setContentDescription(retry.text.getText());
        int color = s.available && s.on ? Look.AMBER : Look.GRAY;
        bulb.setColorFilter(color);
        if (!s.available) return;
        if (!shown.equals(s.presets) || adaptive != s.adaptive || (!compact && restore == null)) build(s);
        power.text.setText(s.on ? "On" : "Off");
        power.setContentDescription(s.on ? "Switch lights off" : "Switch lights on");
        power.paint(color, color, s.on ? 0xff2a1e11 : 0xff1b1b1d, s.on ? 0xff62421f : 0xff29292b);
        percent.setText(s.on ? s.brightness + "%" : "Off");
        percent.setTextColor(color);
        level.color(color);
        if (!level.held()) level.setProgress(s.on ? s.brightness : 1);
        if (restore != null) {
            restore.setEnabled(lights.canRestore());
            restore.setAlpha(restore.isEnabled() ? 1 : 0.5f);
        }
        for (Tile t : tiles) t.show(s.matches(t.preset));
    }

    /** A preset: a picture of its light, its name and, with room for it, its brightness. */
    private final class Tile extends LinearLayout {
        final Lights.Preset preset;
        private final ImageView icon;
        private final TextView name, percent;

        Tile(Lights.Preset p) {
            super(a);
            preset = p;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setPadding(a.dp(6), a.dp(18.5f), a.dp(6), 0);
            icon = Look.icon(a, p.kelvin == 0 ? R.drawable.ic_adaptive : p.brightness >= 75 ? R.drawable.ic_sun
                    : p.brightness > 15 ? R.drawable.ic_sunset : R.drawable.ic_moon, 0);
            addView(icon, new LayoutParams(a.dp(29), a.dp(29)));
            name = Look.text(a, p.name, 15.5f, 0, Look.MEDIUM);
            name.setGravity(Gravity.CENTER);
            LayoutParams np = new LayoutParams(-1, a.dp(a.line(20)));
            np.topMargin = a.dp(10);
            addView(name, np);
            percent = a.label(p.brightness + "%", 13, 0);
            LayoutParams pp = new LayoutParams(-2, a.dp(a.line(16)));
            pp.topMargin = a.dp(6);
            if (!compact) addView(percent, pp);
            setContentDescription(p.name + ", " + p.brightness + "%");
        }

        /** As soft as the colors on the Lights screen. */
        private int soft(int rgb) {
            int half = (rgb >> 1 & 0x7f7f7f) + 0x6c6c6c;
            return 0xff000000 | half;
        }

        void show(boolean chosen) {
            setSelected(chosen);
            int own = preset.colors.length > 0 ? soft(preset.colors[0]) : 0xffc5c5cb; // a color preset shows its first one
            icon.setColorFilter(chosen ? Look.AMBER : own);
            name.setTextColor(chosen ? Look.AMBER : 0xffe1e1e5);
            percent.setTextColor(chosen ? Look.AMBER : Look.GRAY);
            setBackground(Look.shape(a, chosen ? Look.LIT_TILE : Look.TILE, chosen ? Look.LIT_EDGE : Look.EDGE, 20));
        }
    }
}
