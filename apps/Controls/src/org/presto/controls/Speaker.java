package org.presto.controls;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The one house speaker: remembered, reconnected by itself, and
 * replaced when another is paired. If it drops out while music plays, the
 * music (which the player pauses itself) resumes if the speaker is back
 * within a minute. Everything runs on the main thread of the main process.
 */
final class Speaker {
    private static final String TAG = "Presto.Speaker";
    private static final long TICK_MS = 2_000;
    private static final long RECONNECT_EVERY_MS = 20_000;
    private static final long RESUME_WITHIN_MS = 60_000;

    interface Listener { void changed(); }

    private static Speaker instance;

    static synchronized Speaker get(Context c) {
        if (instance == null) instance = new Speaker(c.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private final BluetoothAdapter bt;
    private final AudioManager audio;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
    private BluetoothA2dp a2dp;
    private Listener listener;
    private BluetoothDevice pairing; // the one the user tapped
    private String message = "";
    private boolean held;            // the user disconnected it: leave it alone until asked or restarted
    private long lastTry, lastPlaying = -RESUME_WITHIN_MS, droppedAt;

    private Speaker(Context c) {
        prefs = c.getSharedPreferences("speaker", 0);
        audio = c.getSystemService(AudioManager.class);
        bt = c.getSystemService(BluetoothManager.class).getAdapter();
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1); // answer pairing before the system's dialog
        c.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        if (!bt.isEnabled()) bt.enable();
        bt.getProfileProxy(c, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int p, BluetoothProfile proxy) {
                a2dp = (BluetoothA2dp) proxy;
                changed();
            }

            @Override
            public void onServiceDisconnected(int p) {
                a2dp = null;
                changed();
            }
        }, BluetoothProfile.A2DP);
        h.post(this::tick);
    }

    void setListener(Listener l) { listener = l; }

    private void changed() { if (listener != null) listener.changed(); }

    String message() { return message; }

    private void say(String s) {
        message = s;
        changed();
    }

    // ---------------------------------------------------------------- the remembered speaker

    BluetoothDevice saved() {
        String a = prefs.getString("address", null);
        return a == null ? null : bt.getRemoteDevice(a);
    }

    String savedName() { return prefs.getString("name", "Speaker"); }

    boolean connected() {
        BluetoothDevice d = saved();
        return d != null && a2dp != null && a2dp.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED;
    }

    void connect() {
        held = false;
        lastTry = 0;
        say("Connecting…");
        reconnect();
    }

    void disconnect() {
        held = true;
        droppedAt = 0;
        BluetoothDevice d = saved();
        if (d != null) d.disconnect();
        say("");
    }

    void forget() {
        BluetoothDevice d = saved();
        prefs.edit().clear().apply();
        droppedAt = 0;
        if (d != null) {
            d.disconnect();
            d.removeBond();
        }
        say("");
    }

    private void reconnect() {
        BluetoothDevice d = saved();
        if (d == null || a2dp == null || held || pairing != null || !bt.isEnabled() || bt.isDiscovering()) return;
        if (a2dp.getConnectionState(d) != BluetoothProfile.STATE_DISCONNECTED) return;
        long now = SystemClock.elapsedRealtime();
        if (lastTry != 0 && now - lastTry < RECONNECT_EVERY_MS) return;
        lastTry = now;
        d.connect();
    }

    private void tick() {
        if (audio.isMusicActive() && connected()) lastPlaying = SystemClock.elapsedRealtime();
        reconnect();
        h.postDelayed(this::tick, TICK_MS);
    }

    // ---------------------------------------------------------------- finding and pairing

    Map<String, BluetoothDevice> found() { return found; }

    boolean scanning() { return bt.isDiscovering(); }

    boolean busy() { return pairing != null; }

    void scan() {
        found.clear();
        say(bt.startDiscovery() ? "" : "Bluetooth isn't ready. Try again.");
    }

    void stopScan() { bt.cancelDiscovery(); }

    void pair(BluetoothDevice d) {
        bt.cancelDiscovery();
        pairing = d;
        say("Pairing…");
        if (d.getBondState() == BluetoothDevice.BOND_BONDED) paired(d);
        else if (!d.createBond()) failed();
    }

    private void failed() {
        pairing = null;
        say("Couldn't pair. Put the speaker in pairing mode and try again.");
    }

    private void paired(BluetoothDevice d) {
        BluetoothDevice old = saved();
        pairing = null;
        String n = d.getName();
        prefs.edit().putString("address", d.getAddress()).putString("name", n == null ? "Speaker" : n).apply();
        if (old != null && !old.equals(d)) { // one house speaker
            old.disconnect();
            old.removeBond();
        }
        found.clear();
        connect();
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            switch (String.valueOf(i.getAction())) {
                case BluetoothDevice.ACTION_FOUND:
                case BluetoothDevice.ACTION_NAME_CHANGED: {
                    if (d == null || d.getName() == null || d.equals(saved())) return;
                    BluetoothClass k = d.getBluetoothClass();
                    if (k == null || k.getMajorDeviceClass() != BluetoothClass.Device.Major.AUDIO_VIDEO) return;
                    found.put(d.getAddress(), d);
                    break;
                }
                case BluetoothDevice.ACTION_PAIRING_REQUEST: {
                    if (d == null || !d.equals(pairing)) return; // only what the user asked for
                    int v = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
                    if (v == BluetoothDevice.PAIRING_VARIANT_PIN) d.setPin("0000".getBytes());
                    else d.setPairingConfirmation(true);
                    if (isOrderedBroadcast()) abortBroadcast(); // no system dialog
                    return;
                }
                case BluetoothDevice.ACTION_BOND_STATE_CHANGED: {
                    if (d == null || !d.equals(pairing)) return;
                    int s = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0);
                    if (s == BluetoothDevice.BOND_BONDED) paired(d);
                    else if (s == BluetoothDevice.BOND_NONE) failed();
                    break;
                }
                case BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED: {
                    if (d == null || !d.equals(saved())) return;
                    int s = i.getIntExtra(BluetoothProfile.EXTRA_STATE, 0);
                    long now = SystemClock.elapsedRealtime();
                    Log.i(TAG, "speaker state " + s);
                    if (s == BluetoothProfile.STATE_CONNECTED) {
                        message = "";
                        if (droppedAt != 0 && now - droppedAt < RESUME_WITHIN_MS) h.postDelayed(Speaker.this::resume, 1_500);
                        droppedAt = 0;
                    } else if (s == BluetoothProfile.STATE_DISCONNECTED) {
                        if (!held && now - lastPlaying < 3 * TICK_MS) droppedAt = now;
                        if (message.startsWith("Connecting")) message = "Can't reach the speaker. Is it on?";
                    }
                    break;
                }
                case BluetoothAdapter.ACTION_DISCOVERY_FINISHED:
                    if (found.isEmpty() && pairing == null && message.isEmpty() && listener != null) {
                        message = "No speakers found. Is yours in pairing mode?";
                    }
                    break;
                default:
            }
            changed();
        }
    };

    private void resume() {
        if (!connected() || audio.isMusicActive()) return;
        Log.i(TAG, "speaker is back: resuming the music");
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY));
    }
}
