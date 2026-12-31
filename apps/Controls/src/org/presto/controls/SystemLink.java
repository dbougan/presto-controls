package org.presto.controls;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.DeadObjectException;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;
import org.presto.api.IControls;
import org.presto.api.ISystem;
import org.presto.controls.music.Account;
import org.presto.controls.music.Music;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The connection to the system app: settings, the banner, and messages from
 * the server. Used on the main thread; questions that wait for an answer go
 * out on another one, so a system app that hangs doesn't hang the screens.
 */
public final class SystemLink implements ServiceConnection {
    private static final String TAG = "Presto.Link";
    private static final long RESTART_MS = 5_000;
    private static SystemLink instance;

    private final Context c;
    private final SharedPreferences saved;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Runnable> listeners = new ArrayList<>();
    private volatile ISystem system; // null while it isn't there
    private JSONObject settings;
    private String banner;
    private long lastUse;

    public static SystemLink get(Context c) {
        if (instance == null) instance = new SystemLink(c.getApplicationContext());
        return instance;
    }

    private SystemLink(Context c) {
        this.c = c;
        // The last known state, so the banner is there from the first moment
        // and stays while the system app restarts.
        saved = c.getSharedPreferences("system", 0);
        banner = saved.getString("banner", "");
        settings = parse(saved.getString("settings", "{}"));
        bind();
    }

    private void bind() {
        Intent i = new Intent("org.presto.api.SYSTEM").setPackage("org.presto.system");
        boolean ok = false;
        try {
            ok = c.bindService(i, this, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            Log.w(TAG, "bind: " + e);
        }
        if (ok) return;
        c.unbindService(this);
        ui.postDelayed(this::bind, 5_000);
    }

    @Override
    public void onServiceConnected(ComponentName n, IBinder b) {
        ISystem s = ISystem.Stub.asInterface(b);
        system = s;
        io.execute(() -> {
            try {
                s.attach(controls);
            } catch (RemoteException | RuntimeException e) {
                Log.w(TAG, "attach: " + e);
            }
            read();
        });
    }

    /** It crashed; Android starts it again and connects us. */
    @Override
    public void onServiceDisconnected(ComponentName n) { system = null; }

    @Override
    public void onBindingDied(ComponentName n) {
        system = null;
        c.unbindService(this);
        bind();
    }

    /** Not on the main thread. */
    private void read() {
        ISystem s = system;
        if (s == null) return;
        try {
            String set = s.settings(), text = s.persistentBanner();
            saved.edit().putString("settings", set).putString("banner", text).apply();
            JSONObject j = parse(set);
            ui.post(() -> {
                settings = j;
                banner = text;
                for (Runnable r : new ArrayList<>(listeners)) r.run();
            });
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "read: " + e);
        }
    }

    private final IControls.Stub controls = new IControls.Stub() {
        @Override
        public int version() { return VERSION; }

        @Override
        public void changed() { io.execute(SystemLink.this::read); }

        @Override
        public String message(String type, String body) {
            if ("lights.state".equals(type)) {
                JSONObject snapshot = parse(body);
                ui.post(() -> Lights.get(c).pushed(snapshot));
                return null;
            }
            if ("music.signout".equals(type)) {
                try {
                    Account.signOut(c);
                } catch (Exception e) {
                    Log.w(TAG, "sign-out: " + e);
                    return "the sign-in wasn't removed";
                } finally {
                    ui.post(() -> Music.get(c).signOut()); // the music stops in any case
                }
                return null;
            }
            if (!"music.signin".equals(type)) return "unknown message " + type;
            try {
                Account.signIn(c, new JSONObject(body));
                return null;
            } catch (Exception e) {
                return "the sign-in wasn't saved"; // e could hold parts of it
            }
        }

        @Override
        public String status() {
            try {
                return new JSONObject().put("music", Account.status(c)).toString();
            } catch (org.json.JSONException e) {
                return null;
            }
        }
    };

    // ---------------------------------------------------------------- for the screens

    void listen(Runnable r) { listeners.add(r); }

    void unlisten(Runnable r) { listeners.remove(r); }

    /** A part of the server's settings for this phone; null if there is none. */
    public JSONObject settings(String part) { return settings.optJSONObject(part); }

    /** The text that must stay on every screen; "" for none. */
    String banner() { return banner; }

    void bannerShown(String text) {
        ISystem s = system;
        if (s == null) return;
        try {
            s.bannerShown(text);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "bannerShown: " + e);
        }
    }

    private interface Question { String ask(ISystem s) throws RemoteException; }

    /**
     * Not on the main thread. If the system app is just restarting, this waits
     * for it instead of giving up. Retry a lost reply only for idempotent
     * calls. An Adaptive script can have side effects.
     */
    private String ask(String what, boolean retry, Question q) {
        long giveUp = SystemClock.elapsedRealtime() + RESTART_MS;
        while (true) {
            ISystem s = system;
            if (s != null) {
                try {
                    return q.ask(s);
                } catch (DeadObjectException e) {
                    if (!retry) return null;
                } catch (Exception e) {
                    Log.w(TAG, what + ": " + e);
                    return null;
                }
            }
            if (SystemClock.elapsedRealtime() > giveUp) return null;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return null; // the screen was closed
            }
        }
    }

    /** See ISystem.lights. Not on the main thread. */
    JSONObject lights(JSONObject command) {
        String cmd = command == null ? null : command.toString();
        boolean retry = command == null || !"adaptive".equals(command.optString("action"));
        String a = ask("lights", retry, s -> s.lights(cmd));
        try {
            return a == null ? null : new JSONObject(a);
        } catch (org.json.JSONException e) {
            Log.w(TAG, "lights: " + e);
            return null;
        }
    }

    /**
     * See ISystem.favorites. Not on the main thread. Once this returns "", what
     * is posted to the main thread finds the new list in settings().
     */
    String favorites(JSONObject command) {
        String a = ask("favorites", true, s -> s.favorites(command.toString()));
        if ("".equals(a)) read();
        return a == null ? "failed" : a;
    }

    void inUse() {
        ISystem s = system;
        long now = SystemClock.elapsedRealtime();
        if (s == null || now - lastUse < 5_000 && lastUse != 0) return;
        lastUse = now;
        try {
            s.inUse();
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "inUse: " + e);
        }
    }

    private static JSONObject parse(String s) {
        try {
            return new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
