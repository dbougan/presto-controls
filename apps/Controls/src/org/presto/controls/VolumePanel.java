package org.presto.controls;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioDeviceCallback;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** The media route can change independently of the remembered Bluetooth device. */
final class VolumePanel extends LinearLayout {
    private final KioskActivity a;
    private final AudioManager audio;
    private final TextView output, percent;
    private final SeekBar volume;
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { update(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { update(); }
    };
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { update(); }
    };

    VolumePanel(KioskActivity a) {
        super(a);
        this.a = a;
        audio = a.getSystemService(AudioManager.class);
        setOrientation(VERTICAL);
        LinearLayout row = a.row();
        output = a.label("", 15, NowPlaying.FAINT);
        output.setMinHeight(a.dp(48));
        a.tap(output, () -> a.startActivity(new Intent(a, SettingsActivity.class)));
        row.addView(output, a.share());
        percent = a.label("", 15, KioskActivity.TEXT);
        row.addView(percent);
        addView(row);
        volume = new SeekBar(a);
        volume.setContentDescription("Music volume");
        volume.setProgressTintList(ColorStateList.valueOf(KioskActivity.TEXT));
        volume.setThumbTintList(ColorStateList.valueOf(KioskActivity.TEXT));
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int n, boolean user) {
                if (user) audio.setStreamVolume(AudioManager.STREAM_MUSIC, n, 0);
                percent.setText(Math.round(n * 100f / Math.max(1, b.getMax())) + "%");
            }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) { b.post(VolumePanel.this::update); }
        });
        addView(volume, new LayoutParams(-1, a.dp(48)));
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

    void update() {
        output.setText(route() + "  ›");
        if (volume.isPressed()) return;
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int n = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        volume.setMax(max);
        volume.setProgress(n);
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
