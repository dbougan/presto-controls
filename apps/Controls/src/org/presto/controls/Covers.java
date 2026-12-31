package org.presto.controls;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.widget.ImageView;

import org.presto.controls.music.Music;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Artwork of playlists and search results, for as long as the app runs. Main thread. */
final class Covers {
    /** Spotify's addresses for playlist covers stop working within a day. */
    private static final long KEEP_MS = 12 * 3600_000L;
    private static final int BYTES = 24 << 20;
    private static Covers instance;

    private record Address(String url, long since) {}

    private final Music music;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> images = new LruCache<>(BYTES) {
        @Override protected int sizeOf(String url, Bitmap b) { return b.getAllocationByteCount(); }
    };
    private final Map<String, Address> addresses = new HashMap<>();

    static Covers get(KioskActivity a) {
        if (instance == null) instance = new Covers(Music.get(a));
        return instance;
    }

    private Covers(Music music) { this.music = music; }

    void playlist(String uri, ImageView into) {
        into.setTag(uri);
        Address known = addresses.get(uri);
        if (known != null) {
            Bitmap b = images.get(known.url);
            if (b != null) into.setImageBitmap(b); // an old one until there is a new one
            if (b != null && SystemClock.elapsedRealtime() - known.since < KEEP_MS) return;
        }
        music.cover(uri, url -> {
            if (!url.isEmpty()) addresses.put(uri, new Address(url, SystemClock.elapsedRealtime()));
            load(url, uri, into);
        });
    }

    void image(String url, ImageView into) {
        into.setTag(url);
        load(url, url, into);
    }

    private void load(String url, Object tag, ImageView into) {
        if (!url.startsWith("https://") || !tag.equals(into.getTag())) return;
        Bitmap have = images.get(url);
        if (have != null) {
            into.setImageBitmap(have);
            return;
        }
        net.execute(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(10_000);
                h.setReadTimeout(10_000);
                Bitmap b;
                try (InputStream in = h.getInputStream()) {
                    b = BitmapFactory.decodeStream(new BufferedInputStream(in, 1 << 16));
                } finally {
                    h.disconnect();
                }
                if (b == null) return;
                ui.post(() -> {
                    images.put(url, b);
                    if (tag.equals(into.getTag())) into.setImageBitmap(b);
                });
            } catch (Exception e) {
                // No cover: the plain tile stays.
            }
        });
    }
}
