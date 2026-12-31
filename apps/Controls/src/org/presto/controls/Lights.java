package org.presto.controls;

import android.content.Context;
import android.content.SharedPreferences;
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

/**
 * The room's lights, through the system app and the server. The
 * server knows the room and holds the Home Assistant token; this only asks.
 * All network calls on one background thread.
 */
final class Lights {
    static final int MIN_KELVIN = 2000, MAX_KELVIN = 6500;
    /** After a change, what was asked for is shown for this long: the bulbs report back with a delay. */
    private static final long HOLD_MS = 900;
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

        @Override public boolean equals(Object o) {
            return o instanceof Preset p && brightness == p.brightness && kelvin == p.kelvin
                    && name.equals(p.name) && java.util.Arrays.equals(colors, p.colors);
        }

        @Override public int hashCode() { return name.hashCode(); }
    }

    /** What the screen shows. color is -1 for white light. */
    static final class State {
        boolean loaded, available, on, adaptive, live, pending;
        String id = "";
        String error = "";

        boolean matches(Preset p) {
            return on && !pending && new LightSetting(brightness, kelvin, color).matches(p.brightness, p.kelvin, p.colors);
        }
        String room = "";
        int brightness = 100, kelvin, color = -1;
        List<Preset> presets = Collections.emptyList();
    }

    interface Listener { void changed(); }

    private final SystemLink system;
    private static Lights instance;
    private final List<Listener> listeners = new ArrayList<>();
    private final SharedPreferences saved;
    private int revision;
    private int idle; // questions in a row without lights
    private boolean asking, again;
    private final Runnable settle = this::refresh;
    private final Runnable remember = this::remember;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (listeners.isEmpty()) return;
            refresh();
            // No lights, or none set up: ask less and less often, this runs day and night.
            idle = state.available ? 0 : Math.min(idle + 1, 10);
            ui.postDelayed(this, state.available && state.live ? 20_000 : 2_000 * Math.max(1, idle));
        }
    };
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private long holdUntil; // ui thread
    final State state = new State(); // ui thread only

    // Slider values waiting to be sent (ui thread).
    private int pendingBrightness, pendingKelvin, pendingColor = -1;
    private boolean sendScheduled;
    private long lastSend;
    private final Runnable flush = this::flush;

    static Lights get(Context c) {
        if (instance == null) instance = new Lights(c.getApplicationContext());
        return instance;
    }

    private Lights(Context c) {
        system = SystemLink.get(c);
        saved = c.getSharedPreferences("light-history", 0);
    }

    void listen(Listener l) {
        listeners.add(l);
        l.changed();
        if (listeners.size() == 1) poll.run();
    }

    void unlisten(Listener l) {
        listeners.remove(l);
        if (listeners.isEmpty()) ui.removeCallbacks(poll);
    }

    private void changed() {
        for (Listener l : new ArrayList<>(listeners)) l.changed();
    }

    // Only remember settled, observed values. Intermediate slider positions
    // and optimistic commands should never become "Last used".
    private LightSetting read(String slot) {
        String key = state.id + "/" + slot;
        int level = saved.getInt(key, 0);
        return level == 0 ? null : new LightSetting(level, saved.getInt(key + "k", 0), saved.getInt(key + "c", -1));
    }

    private void save(SharedPreferences.Editor e, String slot, LightSetting value) {
        String key = state.id + "/" + slot;
        e.putInt(key, value.level()).putInt(key + "k", value.kelvin()).putInt(key + "c", value.rgb());
    }

    private void remember() {
        if (!state.available || !state.on || state.id.isEmpty()) return;
        LightSetting now = new LightSetting(state.brightness, state.kelvin, state.color);
        LightSetting old = read("current");
        if (now.similar(old)) return;
        SharedPreferences.Editor e = saved.edit();
        if (old != null) save(e, "previous", old);
        save(e, "current", now);
        e.apply();
        changed();
    }

    boolean canRestore() { return read(state.on ? "previous" : "current") != null; }

    void restore() {
        LightSetting value = read(state.on ? "previous" : "current");
        if (value == null) return;
        brightness(value.level());
        if (value.rgb() >= 0) color(value.rgb());
        else if (value.kelvin() > 0) kelvin(Math.max(MIN_KELVIN, Math.min(MAX_KELVIN, value.kelvin())));
    }

    void adaptive() {
        command(new JSONObjectBuilder().put("action", "adaptive").o);
    }

    void refresh() {
        if (asking) {
            again = true;
            return;
        }
        asking = true;
        int before = revision;
        net.execute(() -> {
            JSONObject j = system.lights(null);
            ui.post(() -> {
                asking = false;
                if (before == revision) deliver(j);
                if (again) {
                    again = false;
                    refresh();
                }
            });
        });
    }

    void pushed(JSONObject j) {
        if (j == null) return;
        revision++;
        deliver(j);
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
        changed();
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
        // A pending slider update is older than this power/preset command.
        ui.removeCallbacks(flush);
        sendScheduled = false;
        pendingBrightness = pendingKelvin = 0;
        pendingColor = -1;
        hold();
        changed();
        send(cmd);
    }

    private void hold() {
        state.pending = true;
        revision++;
        ui.removeCallbacks(remember);
        holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
        ui.removeCallbacks(settle);
        ui.postDelayed(settle, HOLD_MS + 100);
    }

    private void send(JSONObject cmd) {
        int before = revision;
        net.execute(() -> {
            JSONObject result = system.lights(cmd);
            ui.post(() -> {
                if (before == revision) deliver(result);
            });
        });
    }

    private void deliver(JSONObject j) {
        boolean wasLive = state.live;
        state.loaded = true;
        state.available = j != null && j.optBoolean("available");
        state.live = j != null && j.optBoolean("live");
        if (wasLive && !state.live && !listeners.isEmpty()) { // the next question was planned for much later
            ui.removeCallbacks(poll);
            ui.postDelayed(poll, 2_000);
        }
        state.error = j == null ? "Server unreachable" : j.optString("problem", "Lights unavailable");
        if (j != null && state.available && SystemClock.uptimeMillis() >= holdUntil && !sendScheduled) {
            state.pending = false;
            state.room = j.optString("room");
            state.id = j.optString("room_id", state.room);
            state.adaptive = j.optBoolean("adaptive");
            state.presets = presets(j.optJSONArray("presets"));
            state.on = j.optBoolean("on");
            if (state.on) state.brightness = Math.max(1, Math.min(100, j.optInt("brightness_pct", state.brightness)));
            state.kelvin = j.optInt("kelvin");
            state.color = parseColor(j.optString("color"));
            ui.removeCallbacks(remember);
            if (state.on) ui.postDelayed(remember, 600);
        }
        changed();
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
