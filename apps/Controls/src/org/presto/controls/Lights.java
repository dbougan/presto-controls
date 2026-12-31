package org.presto.controls;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The room's lights, through the system app and the server. The
 * server knows the room and holds the Home Assistant token; this only asks.
 * All network calls on one background thread.
 */
final class Lights {
    static final int MIN_KELVIN = 2000, MAX_KELVIN = 6500;
    /** After a change, what was asked for is shown for this long: the bulbs report back with a delay. */
    private static final long HOLD_MS = 3_000;
    /** Sliders send at most this often. */
    private static final long SEND_EVERY_MS = 300;

    static final class Preset {
        final String name;
        final int brightness, kelvin; // kelvin 0: colors
        final int[] colors;           // 0xrrggbb

        Preset(String name, int brightness, int kelvin, int[] colors) {
            this.name = name;
            this.brightness = brightness;
            this.kelvin = kelvin;
            this.colors = colors;
        }
    }

    /** What the screen shows. color is -1 for white light. */
    static final class State {
        boolean loaded, available, on;
        String room = "";
        int brightness = 100, kelvin, color = -1;
        List<Preset> presets = Collections.emptyList();
    }

    interface Listener { void changed(); }

    private final SystemLink system;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final AtomicBoolean asking = new AtomicBoolean();
    private long holdUntil; // ui thread
    final State state = new State(); // ui thread only

    // Slider values waiting to be sent (ui thread).
    private int pendingBrightness, pendingKelvin, pendingColor = -1;
    private boolean sendScheduled;
    private long lastSend;
    private final Runnable flush = this::flush;

    Lights(SystemLink system, Listener listener) {
        this.system = system;
        this.listener = listener;
    }

    void close() {
        ui.removeCallbacksAndMessages(null);
        net.shutdownNow();
    }

    // ---------------------------------------------------------------- asking

    /** Reads the state again; skipped if the last question is still out. */
    void refresh() {
        if (!asking.compareAndSet(false, true)) return;
        net.execute(() -> {
            try {
                deliver(system.lights(null));
            } finally {
                asking.set(false);
            }
        });
    }

    void on(boolean on) {
        state.on = on;
        command(new JSONObjectBuilder().put("action", on ? "on" : "off").o);
    }

    void preset(Preset p) {
        state.on = true;
        state.brightness = p.brightness;
        state.kelvin = p.kelvin;
        state.color = p.kelvin != 0 || p.colors.length == 0 ? -1 : p.colors[0];
        command(new JSONObjectBuilder().put("action", "preset").put("preset", p.name).o);
    }

    void brightness(int pct) {
        state.on = true;
        state.brightness = pct;
        pendingBrightness = pct;
        schedule();
    }

    void kelvin(int k) {
        state.on = true;
        state.kelvin = k;
        state.color = -1;
        pendingKelvin = k;
        pendingColor = -1;
        schedule();
    }

    void color(int rgb) {
        state.on = true;
        state.kelvin = 0;
        state.color = rgb;
        pendingColor = rgb;
        pendingKelvin = 0;
        schedule();
    }

    private void schedule() {
        hold();
        listener.changed();
        if (sendScheduled) return;
        sendScheduled = true;
        ui.postDelayed(flush, Math.max(0, lastSend + SEND_EVERY_MS - SystemClock.uptimeMillis()));
    }

    private void flush() {
        sendScheduled = false;
        lastSend = SystemClock.uptimeMillis();
        JSONObjectBuilder b = new JSONObjectBuilder().put("action", "set");
        if (pendingBrightness > 0) b.put("brightness_pct", pendingBrightness);
        if (pendingKelvin > 0) b.put("kelvin", pendingKelvin);
        if (pendingColor >= 0) b.put("color", String.format("#%06x", pendingColor));
        pendingBrightness = pendingKelvin = 0;
        pendingColor = -1;
        send(b.o);
    }

    private void command(JSONObject cmd) {
        hold();
        listener.changed();
        send(cmd);
    }

    private void hold() { holdUntil = SystemClock.uptimeMillis() + HOLD_MS; }

    private void send(JSONObject cmd) {
        net.execute(() -> deliver(system.lights(cmd)));
    }

    private void deliver(JSONObject j) {
        ui.post(() -> {
            state.loaded = true;
            state.available = j != null && j.optBoolean("available");
            if (j != null) {
                state.room = j.optString("room");
                state.presets = presets(j.optJSONArray("presets"));
                // Right after a change the lights may not have caught up: keep what was asked for.
                if (state.available && SystemClock.uptimeMillis() >= holdUntil && !sendScheduled) {
                    state.on = j.optBoolean("on");
                    if (state.on) state.brightness = Math.max(1, j.optInt("brightness_pct", state.brightness));
                    state.kelvin = j.optInt("kelvin");
                    state.color = parseColor(j.optString("color"));
                }
            }
            listener.changed();
        });
    }

    private static List<Preset> presets(JSONArray a) {
        List<Preset> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p == null) continue;
            JSONArray cs = p.optJSONArray("colors");
            int n = cs == null ? 0 : cs.length();
            int[] colors = new int[n];
            for (int k = 0; k < n; k++) colors[k] = Math.max(0, parseColor(cs.optString(k)));
            out.add(new Preset(p.optString("name"), p.optInt("brightness_pct", 100), p.optInt("kelvin"), colors));
        }
        return out;
    }

    static int parseColor(String s) {
        if (s == null || s.length() != 7 || s.charAt(0) != '#') return -1;
        try {
            return Integer.parseInt(s.substring(1), 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** About what white light of this warmth looks like, for the screen only. */
    static int kelvinColor(int k) {
        double t = k / 100.0, r, g, b;
        r = t <= 66 ? 255 : 329.698727446 * Math.pow(t - 60, -0.1332047592);
        g = t <= 66 ? 99.4708025861 * Math.log(t) - 161.1195681661 : 288.1221695283 * Math.pow(t - 60, -0.0755148492);
        b = t >= 66 ? 255 : t <= 19 ? 0 : 138.5177312231 * Math.log(t - 10) - 305.0447927307;
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(double v) { return (int) Math.max(0, Math.min(255, v)); }

    /** JSONObject.put throws a checked exception for nothing. */
    private static final class JSONObjectBuilder {
        final JSONObject o = new JSONObject();

        JSONObjectBuilder put(String k, Object v) {
            try {
                o.put(k, v);
            } catch (org.json.JSONException e) {
                throw new IllegalArgumentException(e);
            }
            return this;
        }
    }
}
