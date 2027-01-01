package org.presto.controls;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioDeviceCallback;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The media route can change independently of the remembered Bluetooth device. */
final class VolumePanel extends LinearLayout {
    private final KioskActivity a;
    private final AudioManager audio;
    private final TextView output, percent;
    private final Slider volume;
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { update(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { update(); }
    };
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { update(); }
    };

    VolumePanel(KioskActivity a, float side) {
        super(a);
        this.a = a;
        audio = a.getSystemService(AudioManager.class);
        setOrientation(VERTICAL);
        LinearLayout row = a.row();
        LinearLayout where = a.row();
        a.tap(where, () -> a.startActivity(new Intent(a, SettingsActivity.class)));
        where.addView(Look.icon(a, R.drawable.ic_speaker, Look.GRAY), new LayoutParams(a.dp(19), a.dp(19)));
        output = Look.text(a, "", 15, 0xffb5b5ba, Look.REGULAR);
        output.setPadding(a.dp(8), 0, a.dp(8), 0);
        output.setMaxWidth(a.dp(240));
        where.addView(output);
        where.addView(Look.icon(a, R.drawable.ic_chevron, Look.QUIET), new LayoutParams(a.dp(13), a.dp(13)));
        row.addView(where, new LayoutParams(0, -1, 1));
        percent = Look.text(a, "", 17, Look.WHITE, 0.5f);
        row.addView(percent);
        row.setPadding(a.dp(side), 0, a.dp(side), 0);
        addView(row, new LayoutParams(-1, a.dp(48)));

        volume = new Slider(a, "Music volume", 7, 22, Look.WHITE).onMove(n -> {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, n, 0);
            update();
        }, false);
        LinearLayout rail = a.row();
        rail.setPadding(a.dp(side), 0, a.dp(side), 0);
        rail.addView(Look.icon(a, R.drawable.ic_quiet, Look.GRAY), new LayoutParams(a.dp(19), a.dp(19)));
        LayoutParams vp = new LayoutParams(0, -1, 1);
        vp.setMargins(a.dp(13), 0, a.dp(12), 0);
        rail.addView(volume, vp);
        rail.addView(Look.icon(a, R.drawable.ic_loud, Look.GRAY), new LayoutParams(a.dp(21), a.dp(21)));
        LayoutParams rp = new LayoutParams(-1, a.dp(48));
        rp.topMargin = a.dp(-5);
        addView(rail, rp);
        update();
    }

    private String route() {
        AudioAttributes media = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
        for (AudioDeviceInfo d : audio.getAudioDevicesForAttributes(media)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                return Speaker.get(a).saved() == null ? "This phone" : "This phone · Check speaker";
            }
            return d.getProductName().toString();
        }
        return "Audio output";
    }

    /** On the screen, and not scrolled away. */
    boolean inView() {
        android.graphics.Rect r = new android.graphics.Rect();
        return isShown() && getGlobalVisibleRect(r) && r.height() > getHeight() / 2;
    }

    void update() {
        output.setText(route());
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int n = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (!volume.held()) {
            volume.setMax(max);
            volume.setProgress(n);
        }
        percent.setText(Math.round(n * 100f / max) + "%");
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        audio.registerAudioDeviceCallback(devices, a.ui);
        a.registerReceiver(changes, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"), Context.RECEIVER_NOT_EXPORTED);
        update();
    }

    @Override protected void onDetachedFromWindow() {
        audio.unregisterAudioDeviceCallback(devices);
        a.unregisterReceiver(changes);
        super.onDetachedFromWindow();
    }
}
