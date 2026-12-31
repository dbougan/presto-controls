package org.presto.controls;

import static org.presto.controls.KioskActivity.GOLD;
import static org.presto.controls.KioskActivity.TEXT;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Shared by the compact room remote and the full Lights screen. Keep the
 * controls in place as external state arrives, especially during a drag. */
final class LightPanel extends LinearLayout implements Lights.Listener {
    private final KioskActivity a;
    private final Lights lights;
    private final boolean compact;
    private final TextView power, percent, retry;
    private final IconButton bulb;
    private final SeekBar level;
    private final LinearLayout body, presets;
    private final List<TextView> buttons = new ArrayList<>();
    private List<Lights.Preset> shown = List.of();
    private TextView restore;
    private boolean adaptive, dragging;

    LightPanel(KioskActivity a, Runnable open) {
        super(a);
        this.a = a;
        compact = open != null;
        lights = Lights.get(a);
        setOrientation(VERTICAL);
        LinearLayout header = a.row();
        bulb = compact ? new IconButton(a, IconButton.Icon.LIGHTS, "Open lights", a.dp(27), NowPlaying.FAINT, open) : null;
        if (bulb != null) header.addView(bulb);
        TextView heading = a.label(compact ? "Lights  ›" : "Brightness", compact ? 23 : 19, TEXT);
        heading.setMinHeight(a.dp(52));
        if (compact) a.tap(heading, open);
        header.addView(heading, a.share());
        power = a.action("", () -> lights.on(!lights.state.on));
        header.addView(power, new LayoutParams(a.dp(94), a.dp(50)));
        addView(header);
        retry = a.action("", lights::refresh);
        retry.setSingleLine(false);
        addView(retry);

        body = a.column();
        LinearLayout values = a.row();
        values.addView(a.label(compact ? "Brightness" : "Light level", 16, NowPlaying.FAINT), a.share());
        percent = a.label("", 16, TEXT);
        values.addView(percent);
        values.setPadding(0, a.dp(10), 0, 0);
        body.addView(values);
        level = new SeekBar(a);
        level.setMin(1);
        level.setMax(100);
        level.setContentDescription("Brightness");
        level.setPadding(a.dp(12), 0, a.dp(12), 0);
        level.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar b) { dragging = true; }
            public void onProgressChanged(SeekBar b, int value, boolean user) {
                if (user) lights.brightness(value);
            }
            public void onStopTrackingTouch(SeekBar b) { dragging = false; }
        });
        body.addView(level, new LayoutParams(-1, a.dp(54)));
        presets = a.column();
        body.addView(presets);
        addView(body);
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
        buttons.clear();
        presets.removeAllViews();
        int cols = compact || a.landscape() ? 3 : 2;
        int count = compact ? Math.min(3, shown.size()) : shown.size();
        for (int i = 0; i < count; i += cols) {
            LinearLayout row = a.row();
            presets.addView(row);
            for (int j = i; j < Math.min(count, i + cols); j++) {
                Lights.Preset p = shown.get(j);
                TextView t = a.action("", () -> lights.preset(p));
                t.setSingleLine(false);
                t.setMaxLines(3);
                t.setTextSize(compact ? 16 : 18);
                t.setPadding(a.dp(3), a.dp(6), a.dp(3), a.dp(6));
                t.setMinHeight(a.dp(compact ? 70 : 78));
                row.addView(t, cell());
                buttons.add(t);
            }
        }
        if (!compact) {
            LinearLayout row = a.row();
            if (adaptive) {
                TextView auto = a.action("Adaptive", lights::adaptive);
                auto.setBackground(a.tile(false));
                row.addView(auto, cell());
            }
            restore = a.action("Last used", lights::restore);
            restore.setBackground(a.tile(false));
            row.addView(restore, cell());
            presets.addView(row);
        }
        a.feedback(presets);
    }

    private LayoutParams cell() {
        LayoutParams lp = a.share();
        int m = a.dp(4);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    @Override public void changed() {
        Lights.State s = lights.state;
        body.setVisibility(s.available ? VISIBLE : GONE);
        power.setVisibility(s.available ? VISIBLE : GONE);
        retry.setVisibility(s.available ? GONE : VISIBLE);
        retry.setText(s.loaded ? s.error + "  ·  Retry" : "Connecting…");
        if (bulb != null) bulb.setColor(s.available && s.on ? GOLD : NowPlaying.FAINT, false);
        if (!s.available) return;
        if (!shown.equals(s.presets) || adaptive != s.adaptive || (!compact && restore == null)) build(s);
        power.setText(s.on ? "On" : "Off"); // Android's fonts have no power symbol
        power.setContentDescription(s.on ? "Switch lights off" : "Switch lights on");
        power.setBackground(a.tile(s.on));
        power.setTextColor(s.on ? GOLD : TEXT);
        percent.setText(s.on ? s.brightness + "%" : "Off");
        ColorStateList tint = ColorStateList.valueOf(s.on ? GOLD : NowPlaying.FAINT);
        level.setThumbTintList(tint);
        level.setProgressTintList(tint);
        if (!dragging) level.setProgress(s.on ? s.brightness : 1);
        if (restore != null) {
            restore.setEnabled(lights.canRestore());
            restore.setAlpha(restore.isEnabled() ? 1 : 0.5f);
        }
        for (int i = 0; i < buttons.size(); i++) {
            Lights.Preset p = shown.get(i);
            TextView t = buttons.get(i);
            boolean selected = s.matches(p);
            t.setSelected(selected);
            t.setTextColor(selected ? GOLD : TEXT);
            t.setBackground(a.tile(selected));
            t.setText(p.name + "\n" + (selected ? "✓ " : "") + p.brightness + "%");
            int[] colors = p.kelvin > 0 ? new int[]{Lights.kelvinColor(p.kelvin)} : p.colors;
            if (colors.length == 0) continue;
            GradientDrawable dot = new GradientDrawable();
            if (colors.length == 1) dot.setColor(Color.BLACK | colors[0]);
            else {
                int[] opaque = colors.clone();
                for (int k = 0; k < opaque.length; k++) opaque[k] |= Color.BLACK;
                dot.setColors(opaque);
                dot.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            }
            dot.setCornerRadius(a.dp(4));
            dot.setBounds(0, 0, a.dp(colors.length == 1 ? 9 : 50), a.dp(8));
            t.setCompoundDrawables(null, null, null, dot);
            t.setCompoundDrawablePadding(a.dp(4));
        }
    }
}
