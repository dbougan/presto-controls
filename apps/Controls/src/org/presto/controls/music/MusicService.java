package org.presto.controls.music;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Plays Spotify playlists through its Web Playback SDK in a web view nobody
 * sees. In its own process: a crash here costs the music, nothing else. The
 * web view exists only while music is wanted.
 */
public final class MusicService extends Service {
    private static final String TAG = "Presto.Music";
    private static final String PAGE = "https://player.presto.invalid/";
    // Messages from the screens.
    static final int WATCH = 1, PLAY = 2, TOGGLE = 3, NEXT = 4, PREVIOUS = 5, STOP = 6, SEARCH = 7, SIGN_OUT = 8;
    static final int TIMER = 9, SHUFFLE = 12, REPEAT = 13;
    static final int COVER = 14;
    private final ExecutorService covers = Executors.newSingleThreadExecutor();
    private final Runnable timerExpired = this::stopMusic;
    private final SleepTimer sleep = new SleepTimer();
    private long measured;
    private boolean shuffle, changingMode;
    private int duration, position, repeat;
    private String problem = "", modeError = "";

    /** To the screens: the state, as a Bundle. */
    static final int STATE = 10;
    /** To the screen that searched: playlists found (see search()). */
    static final int FOUND = 11;
    static final String OFF = "off", STARTING = "starting", PLAYING = "playing", PAUSED = "paused", FAILED = "failed";

    private static final String[] REPEATS = {"off", "context", "track"};
    private static final long START_TIMEOUT_MS = 30_000;
    private static final long DROPOUT_MS = 60_000; // the speaker may be gone this long
    private static final long PAUSED_MAX_MS = 60 * 60_000; // then the web view goes

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final ExecutorService find = Executors.newSingleThreadExecutor(); // searches never wait for a start
    private final Messenger in = new Messenger(new Handler(Looper.getMainLooper(), this::message));
    private Messenger screens;
    private Account account;
    private WebView web;
    private String device; // our player's ID at Spotify, once ready
    private String phase = OFF, wanted = "", name = "", title = "", artist = "", cover = "", track = "";
    private String source = "";      // the track as the playlist has it; Spotify may play another copy
    private Bitmap art;
    private boolean songSeen;        // a song was asked for and has come; what follows it counts too
    private static final String PLAYLIST = "spotify:playlist:[A-Za-z0-9]{10,40}", SONG = "spotify:track:[A-Za-z0-9]{10,40}";
    private boolean asked;           // Spotify took this start's play request: its states count from now
    private volatile int generation; // a newer start makes answers to an older one void
    private boolean restarting;      // this process is about to end, on purpose
    private String step = "";        // how far the start got, for the report
    private String trouble = "";     // the last thing that went wrong on the way
    private long startedAt;
    private long droppedAt;          // when the speaker went while music played; 0 = it didn't

    private final Silence silence = new Silence();
    private JSONArray mix;           // the songs that follow a wanted song; a new player gets the same
    private Resume resume;           // where a new player goes on; null: at the start

    private record Resume(String uri, int position, boolean shuffle, int repeat) {}

    private final Runnable listenForSound = new Runnable() {
        @Override
        public void run() {
            if (phase.equals(PLAYING) || phase.equals(STARTING) && asked) js("check()");
            ui.postDelayed(this, phase.equals(STARTING) ? 500 : 2_000);
        }
    };
    private final Runnable startTimeout = () -> fail("no music after " + START_TIMEOUT_MS / 1000 + " s");
    private final Runnable pausedTooLong = this::stopMusic;
    private final Runnable resumeAfterDrop = () -> {
        if (phase.equals(PAUSED)) js("player.resume()");
    };
    private final Runnable quit = () -> System.exit(0);

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!phase.equals(PLAYING)) return;
            Log.i(TAG, "speaker gone, pausing");
            ui.removeCallbacks(resumeAfterDrop);
            droppedAt = SystemClock.elapsedRealtime();
            js("player.pause()"); // never over the phone's own speaker mid-song
        }
    };
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            boolean speaker = false;
            for (AudioDeviceInfo d : added) {
                speaker |= d.isSink() && (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || d.getType() == AudioDeviceInfo.TYPE_BLE_SPEAKER);
            }
            if (!speaker || droppedAt == 0) return;
            boolean soon = SystemClock.elapsedRealtime() - droppedAt < DROPOUT_MS;
            droppedAt = 0;
            if (!soon) return;
            Log.i(TAG, "speaker back, going on");
            ui.postDelayed(resumeAfterDrop, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        account = new Account(this);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED);
        getSystemService(AudioManager.class).registerAudioDeviceCallback(devices, ui);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) { return START_NOT_STICKY; }

    @Override
    public IBinder onBind(Intent i) { return in.getBinder(); }

    @Override
    public void onDestroy() {
        unregisterReceiver(noisy);
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(devices);
        ui.removeCallbacksAndMessages(null);
        closePlayer();
        net.shutdownNow();
        find.shutdownNow();
        covers.shutdownNow();
        super.onDestroy();
    }

    private boolean message(Message m) {
        switch (m.what) {
            case WATCH: screens = m.replyTo; tell(); break;
            case PLAY:
                if (!restarting) play(m.getData().getString("uri"), m.getData().getString("name", "")); // else Music asks the next process
                break;
            case TOGGLE:
                ui.removeCallbacks(resumeAfterDrop);
                droppedAt = 0; // someone decided; the speaker coming back changes nothing
                js(phase.equals(PLAYING) ? "player.pause()" : "player.resume()");
                break;
            case TIMER:
                if (phase.equals(PLAYING) || phase.equals(PAUSED)) timer(m.getData().getInt("minutes"));
                break;
            case SHUFFLE: changeMode(true); break;
            case REPEAT: changeMode(false); break;
            case NEXT: js("player.nextTrack()"); break;
            case PREVIOUS: js("player.previousTrack()"); break;
            case STOP: stopMusic(); break;
            case SIGN_OUT: signOut(); break;
            case COVER: playlistCover(m.getData().getString("uri", ""), m.replyTo); break;
            case SEARCH: search(m.getData().getString("q", ""), m.getData().getInt("id"), m.replyTo); break;
            default: return false;
        }
        return true;
    }

    // The timer belongs to the player process, so leaving Music never cancels it.
    private void timer(int minutes) {
        sleep.set(minutes, SystemClock.elapsedRealtime());
        scheduleTimer();
        tell();
    }

    private void scheduleTimer() {
        ui.removeCallbacks(timerExpired);
        long delay = sleep.delay(SystemClock.elapsedRealtime(), phase.equals(PLAYING), duration, position, measured);
        if (delay >= 0) ui.postDelayed(timerExpired, delay);
    }

    private void changeMode(boolean changeShuffle) {
        if (device == null || changingMode || !(phase.equals(PLAYING) || phase.equals(PAUSED))) return;
        String path = changeShuffle ? "shuffle?state=" + !shuffle : "repeat?state=" + REPEATS[(repeat + 1) % 3];
        String dev = device;
        int gen = generation;
        changingMode = true;
        modeError = "";
        tell();
        net.execute(() -> {
            try {
                account.api("PUT", "/me/player/" + path + "&device_id=" + dev, null);
                ui.post(() -> {
                    if (gen != generation) return;
                    changingMode = false;
                    js("send()");
                    tell();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (gen != generation) return;
                    changingMode = false;
                    modeError = "Spotify couldn’t change that setting. Try again.";
                    tell();
                });
            }
        });
    }

    // ---------------------------------------------------------------- searching

    /**
     * Spotify's songs and playlists for words typed on the phone: up to 10
     * of each (Spotify refused 20, 2026-12-22), songs first. The
     * answer goes to who asked: id, and
     * either "error" or the lists names, owners (a song's artists), uris and
     * covers (an image address or "").
     */
    private void search(String q, int id, Messenger to) {
        if (to == null) return;
        find.execute(() -> {
            Bundle b = new Bundle();
            b.putInt("id", id);
            ArrayList<String> names = new ArrayList<>(), owners = new ArrayList<>(), uris = new ArrayList<>(),
                    covers = new ArrayList<>();
            try {
                JSONObject r = new JSONObject(account.api("GET", "/search?type=track,playlist&limit=10&q="
                        + java.net.URLEncoder.encode(q, "UTF-8"), null));
                JSONObject tr = r.optJSONObject("tracks");
                JSONArray songs = tr == null ? null : tr.optJSONArray("items");
                for (int i = 0; songs != null && i < songs.length(); i++) {
                    JSONObject t = songs.optJSONObject(i);
                    if (t == null) continue;
                    String uri = t.optString("uri");
                    if (!uri.matches(SONG)) continue;
                    names.add(t.optString("name"));
                    owners.add(artists(t.optJSONArray("artists")));
                    uris.add(uri);
                    JSONObject al = t.optJSONObject("album");
                    covers.add(smallCover(56, al == null ? null : al.optJSONArray("images")));
                }
                JSONObject pl = r.optJSONObject("playlists");
                JSONArray items = pl == null ? null : pl.optJSONArray("items");
                for (int i = 0; items != null && i < items.length(); i++) {
                    JSONObject p = items.optJSONObject(i); // Spotify sends some as null
                    if (p == null) continue;
                    String uri = p.optString("uri");
                    if (!uri.matches(PLAYLIST)) continue;
                    names.add(p.optString("name"));
                    JSONObject o = p.optJSONObject("owner");
                    owners.add(o == null ? "" : o.optString("display_name"));
                    uris.add(uri);
                    covers.add(smallCover(56, p.optJSONArray("images")));
                }
                b.putStringArrayList("names", names);
                b.putStringArrayList("owners", owners);
                b.putStringArrayList("uris", uris);
                b.putStringArrayList("covers", covers);
            } catch (Exception e) {
                Log.w(TAG, "search: " + clean(e.toString()));
                b.putBoolean("error", true);
            }
            Message m = Message.obtain(null, FOUND);
            m.setData(b);
            try {
                to.send(m);
            } catch (RemoteException e) {
                // That screen is gone.
            }
        });
    }

    private static String artists(JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (b.length() > 0) b.append(", ");
            b.append(o.optString("name"));
        }
        return b.toString();
    }

    // Do not block playback or searches on playlist thumbnails.
    private void playlistCover(String uri, Messenger reply) {
        if (!uri.matches(PLAYLIST) || reply == null) return;
        covers.execute(() -> {
            String url = "";
            try {
                String id = uri.substring("spotify:playlist:".length());
                url = smallCover(120, new JSONArray(account.api("GET", "/playlists/" + id + "/images", null)));
            } catch (Exception ignored) {
                // An unavailable cover must never prevent playback.
            }
            Bundle b = new Bundle();
            b.putString("uri", uri);
            b.putString("url", url);
            Message m = Message.obtain(null, COVER);
            m.setData(b);
            try {
                reply.send(m);
            } catch (RemoteException ignored) {}
        });
    }

    /** The smallest cover still sharp at this size, else the first. */
    private String smallCover(int dp, JSONArray images) {
        String best = "";
        int bestW = Integer.MAX_VALUE, need = (int) (dp * getResources().getDisplayMetrics().density);
        for (int i = 0; images != null && i < images.length(); i++) {
            JSONObject im = images.optJSONObject(i);
            if (im == null || !im.optString("url").startsWith("https://")) continue;
            int w = im.optInt("width", 0);
            if (best.isEmpty()) best = im.optString("url");
            if (w >= need && w < bestW) {
                bestW = w;
                best = im.optString("url");
            }
        }
        return best;
    }

    private void tell() {
        if (screens == null) return;
        Bundle b = new Bundle();
        b.putString("phase", phase);
        b.putString("problem", problem);
        b.putString("modeError", modeError);
        b.putBoolean("changingMode", changingMode);
        b.putBoolean("shuffle", shuffle);
        b.putInt("repeat", repeat);
        b.putLong("deadline", sleep.deadline);
        b.putBoolean("endOfSong", sleep.endOfSong);
        b.putInt("position", position);
        b.putLong("measured", measured);
        b.putInt("duration", duration);
        b.putString("playlist", wanted);
        b.putString("name", name);
        b.putString("title", title);
        b.putString("artist", artist);
        b.putParcelable("art", art);
        b.putBoolean("restarting", restarting);
        Message m = Message.obtain(null, STATE);
        m.setData(b);
        try {
            screens.send(m);
        } catch (RemoteException e) {
            screens = null; // the screens crashed; they bind again
        }
    }

    private void phase(String p) {
        boolean changed = !p.equals(phase);
        if (changed) Log.i(TAG, phase + " -> " + p);
        phase = p;
        if (changed) {
            ui.removeCallbacks(listenForSound);
            silence.pause();
            if (p.equals(STARTING) || p.equals(PLAYING)) ui.post(listenForSound);
        }
        scheduleTimer();
        ui.removeCallbacks(pausedTooLong);
        if (p.equals(PAUSED)) ui.postDelayed(pausedTooLong, PAUSED_MAX_MS);
        tell();
    }

    // ---------------------------------------------------------------- playing

    private void play(String uri, String called) {
        if (uri == null || !uri.matches(PLAYLIST) && !uri.matches(SONG)) return;
        foreground();
        if (sleep.endOfSong) clearTimer();
        problem = modeError = "";
        changingMode = false;
        wanted = uri;
        name = called;
        ui.removeCallbacks(resumeAfterDrop);
        generation++;
        clearSong();
        silence.reset();
        resume = null;
        mix = null;
        asked = false;
        droppedAt = 0;
        step = web == null ? "loading the player" : device == null ? "connecting to Spotify" : "asking for the playlist";
        trouble = "";
        startedAt = SystemClock.elapsedRealtime();
        phase(STARTING);
        ui.removeCallbacks(startTimeout);
        ui.postDelayed(startTimeout, START_TIMEOUT_MS);
        if (!Account.signedIn(this)) fail("not signed in to Spotify");
        else if (web == null) openPlayer(); // goes on in ready()
        else if (device != null) start();
    }

    /**
     * Playlists start in order with repeat off. A song starts with that song,
     * then its artist's most played songs, repeating (decided 2026-12-22:
     * Spotify's own Autoplay doesn't follow in this player, and new apps get
     * no recommendations). If those can't be had, the song alone.
     */
    private void start() {
        final String dev = device, uri = wanted;
        final int gen = generation;
        final boolean song = uri.matches(SONG);
        final Resume at = resume;
        final JSONArray known = mix;
        songSeen = false;
        asked = false;
        step = song ? "asking for the song" : "asking for the playlist";
        net.execute(() -> {
            try {
                if (song) {
                    JSONArray list = known != null ? known : artistMix(uri);
                    if (gen != generation) return;
                    playFrom(new JSONObject().put("uris", list), at, dev);
                    if (gen != generation) return;
                    modes(at, list.length() > 1 ? 1 : 0, dev);
                    ui.post(() -> {
                        if (gen != generation || !phase.equals(STARTING)) return;
                        mix = list;
                        asked = true;
                        step = "loading the song";
                        js("send()");
                    });
                    return;
                }
                // Straight to our player, from the playlist's first song. No
                // transfer first: that brought along what this account last
                // played elsewhere, and asking then for that same playlist
                // only went on with the other device's song (2026-12-18).
                playFrom(new JSONObject().put("context_uri", uri), at, dev);
                if (gen != generation) return;
                modes(at, 0, dev);
                ui.post(() -> {
                    if (gen != generation || !phase.equals(STARTING)) return;
                    asked = true;
                    step = "loading the first song";
                    js("send()"); // its state may have come already, and been ignored
                });
            } catch (Exception e) {
                ui.post(() -> { if (gen == generation) fail("start: " + e); });
            }
        });
    }

    /** Does any music leave the phone? */
    private boolean audible() {
        for (AudioPlaybackConfiguration c : getSystemService(AudioManager.class).getActivePlaybackConfigurations()) {
            if (c.getAudioAttributes().getUsage() == AudioAttributes.USAGE_MEDIA) return true;
        }
        return false;
    }

    /** From the first song, or where the player before got stuck. */
    private void playFrom(JSONObject what, Resume at, String dev) throws Exception {
        if (at != null) {
            what.put("offset", new JSONObject().put("uri", at.uri)).put("position_ms", at.position);
            try {
                retry(() -> account.api("PUT", "/me/player/play?device_id=" + dev, what));
                return;
            } catch (Account.Refused e) {
                Log.w(TAG, "not from the same song: " + e.code);
                what.remove("position_ms");
            }
        }
        what.put("offset", new JSONObject().put("position", 0));
        retry(() -> account.api("PUT", "/me/player/play?device_id=" + dev, what));
    }

    private void modes(Resume at, int repeat, String dev) throws Exception {
        retry(() -> account.api("PUT", "/me/player/shuffle?state=" + (at != null && at.shuffle) + "&device_id=" + dev, null));
        retry(() -> account.api("PUT", "/me/player/repeat?state=" + REPEATS[at != null ? at.repeat : repeat]
                + "&device_id=" + dev, null));
    }

    /** The player is stuck, and only a new one asks for the song again. The sleep timer goes on. */
    private void rescue() {
        trouble = "silent for " + Silence.MAX_MS / 1000 + " s";
        Log.w(TAG, trouble + ", trying a new player");
        if (!silence.rescue()) {
            fail("no music, " + trouble);
            return;
        }
        if (phase.equals(PLAYING)) resume = new Resume(source, silence.position(track), shuffle, repeat);
        generation++;
        asked = changingMode = false;
        step = "loading the player again";
        closePlayer();
        phase(STARTING);
        ui.removeCallbacks(startTimeout);
        ui.postDelayed(startTimeout, START_TIMEOUT_MS);
        openPlayer(); // goes on in ready()
    }

    /**
     * The song, then up to 10 more songs of its first artist, most popular
     * first (not the same one again). Spotify's "artist's top tracks" is gone
     * for apps like ours (February 2026, 403), so a search by artist stands in.
     */
    private JSONArray artistMix(String uri) {
        JSONArray list = new JSONArray().put(uri);
        try {
            JSONObject t = new JSONObject(account.api("GET", "/tracks/" + uri.substring("spotify:track:".length()), null));
            JSONArray ar = t.optJSONArray("artists");
            JSONObject a = ar == null ? null : ar.optJSONObject(0);
            String artist = a == null ? "" : a.optString("name").replace("\"", "");
            if (artist.isEmpty()) return list;
            String name = t.optString("name");
            JSONObject tr = new JSONObject(account.api("GET", "/search?type=track&limit=10&q="
                    + java.net.URLEncoder.encode("artist:\"" + artist + "\"", "UTF-8"), null)).optJSONObject("tracks");
            JSONArray items = tr == null ? null : tr.optJSONArray("items");
            for (int i = 0; items != null && i < items.length() && list.length() <= 10; i++) {
                JSONObject x = items.optJSONObject(i);
                if (x == null) continue;
                String u = x.optString("uri");
                if (!u.matches(SONG) || u.equals(uri) || x.optString("name").equalsIgnoreCase(name)) continue;
                list.put(u);
            }
        } catch (Exception e) {
            Log.w(TAG, "artist's songs: " + clean(e.toString())); // the song alone, then
        }
        Log.i(TAG, "song and " + (list.length() - 1) + " more by its artist");
        return list;
    }

    private interface Call { void run() throws Exception; }

    /** Spotify needs a moment to know a new player: 404 at first. */
    private static void retry(Call c) throws Exception {
        for (int i = 0; ; i++) {
            try {
                c.run();
                return;
            } catch (Account.Refused e) {
                if (i == 4 || e.code != 404 && e.code < 500) throw e;
                Thread.sleep(700);
            }
        }
    }

    private void clearTimer() {
        sleep.set(0, 0);
        ui.removeCallbacks(timerExpired);
    }

    private void clearSong() {
        position = duration = repeat = 0;
        shuffle = false;
        title = artist = cover = track = source = "";
        art = null;
    }

    private void stopMusic() {
        if (phase.equals(STARTING)) report("cancelled", "", true);
        end(OFF);
    }

    /**
     * The sign-in is gone already (Account.signOut). Stops the music, clears
     * what Spotify's player stored, and ends the process: its memory still
     * holds an access token. Music binds to a new one.
     */
    private void signOut() {
        stopMusic();
        restarting = true;
        tell();
        ui.removeCallbacks(quit);
        ui.postDelayed(quit, 2000); // the clearing goes on in the background
        new WebView(this).clearCache(true);
        WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
    }

    private void fail(String why) {
        Log.w(TAG, "failed: " + why);
        report("failed", why, true);
        problem = !Account.signedIn(this) || why.contains("authentication_error")
                ? "Ask the admin to sign in to Spotify."
                : why.startsWith("no music") ? "Spotify timed out. Check Wi-Fi and retry."
                : "Couldn’t start Spotify. Try another selection.";
        end(FAILED);
    }

    /** Shown on the server's page: how the last start went, and the last one that didn't work. */
    private void report(String result, String why, boolean failed) {
        try {
            Account.report(this, new JSONObject().put("at", java.time.Instant.now().toString())
                    .put("result", result).put("step", phase.equals(STARTING) ? step : "already playing")
                    .put("after_ms", SystemClock.elapsedRealtime() - startedAt)
                    .put("why", clean(why)).put("trouble", clean(trouble)), failed);
        } catch (JSONException e) {
            Log.w(TAG, "report: " + e);
        }
    }

    /** Short, and without what follows a "?" in addresses: Spotify puts the access token there. */
    private static String clean(String s) {
        s = s.replaceAll("\\?[^\\s'\")]*", "?…");
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    private void end(String p) {
        // A web view closed while it sets up DRM for the first time blocks DRM
        // for every later one in this process (Chromium 159, MediaDrmBridge:
        // sMediaCryptoDeferrer; seen 2026-12-16). So a start that didn't get
        // to playing ends the process; Music binds to a new one.
        restarting = web != null && phase.equals(STARTING);
        ui.removeCallbacks(resumeAfterDrop);
        generation++;
        clearTimer();
        droppedAt = 0;
        ui.removeCallbacks(startTimeout);
        closePlayer();
        wanted = "";
        clearSong();
        phase(p);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (restarting) ui.postDelayed(quit, 200); // after the screens got the state
    }

    private void foreground() {
        startForegroundService(new Intent(this, MusicService.class)); // stays when the screens unbind
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("music", "Music", NotificationManager.IMPORTANCE_LOW));
        startForeground(2, new Notification.Builder(this, "music").setContentTitle("Music")
                .setSmallIcon(android.R.drawable.ic_media_play).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    }

    // ---------------------------------------------------------------- the web view

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    private void openPlayer() {
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setAllowFileAccess(false);
        web.addJavascriptInterface(new Page(), "app");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                for (String s : r.getResources()) {
                    if (s.equals(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) { // DRM
                        r.grant(new String[] {s});
                        return;
                    }
                }
                r.deny();
            }

            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                Log.i(TAG, "page: " + clean(m.message()) + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) trouble = m.message();
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!PAGE.equals(r.getUrl().toString())) return null;
                try {
                    return new WebResourceResponse("text/html", "utf-8", getAssets().open("music/player.html"));
                } catch (java.io.IOException e) {
                    return null;
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return r.isForMainFrame(); }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                fail("the web view " + (d.didCrash() ? "crashed" : "was killed"));
                return true;
            }
        });
        web.layout(0, 0, 320, 240);
        web.onResume();
        web.loadUrl(PAGE);
    }

    private void closePlayer() {
        device = null;
        if (web == null) return;
        web.destroy();
        web = null;
    }

    private void js(String s) {
        if (web != null) web.evaluateJavascript("if (player) { " + s + "; } 0", null);
    }

    /** Called by the page, on a web view thread. */
    private final class Page {
        @JavascriptInterface
        public void needToken() {
            ui.post(() -> { if (device == null) step = "signing in"; });
            net.execute(() -> {
                try {
                    String t = account.token();
                    ui.post(() -> {
                        if (web != null) web.evaluateJavascript("token(" + JSONObject.quote(t) + ")", null);
                        if (device == null) step = "connecting to Spotify";
                    });
                } catch (Exception e) {
                    ui.post(() -> fail("token: " + e));
                }
            });
        }

        @JavascriptInterface
        public void ready(String id) {
            ui.post(() -> {
                if (web == null || id == null || !id.matches("[A-Za-z0-9]+")) return;
                Log.i(TAG, "player ready");
                device = id;
                if (phase.equals(STARTING)) start();
            });
        }

        @JavascriptInterface
        public void notReady() {
            Log.w(TAG, "player offline");
            ui.post(() -> trouble = "player offline");
        }

        @JavascriptInterface
        public void error(String kind, String message) {
            ui.post(() -> {
                Log.w(TAG, kind + ": " + message);
                trouble = kind + ": " + message;
                // One song that won't play isn't the end.
                if (web != null && !"playback_error".equals(kind)) fail(kind);
            });
        }

        /** The answer to check(). */
        @JavascriptInterface
        public void sound(boolean wanted, boolean loading, String uri, int position) {
            ui.post(() -> {
                if (web == null || !phase.equals(STARTING) && !phase.equals(PLAYING)) return;
                if (!wanted) {
                    silence.pause();
                    return;
                }
                // "Loaded" isn't enough: with the rest of a song missing, the player says so too.
                if (silence.stuck(loading || !audible(), uri, position, SystemClock.elapsedRealtime())) rescue();
                else if (!loading && phase.equals(STARTING)) js("send()");
            });
        }

        @JavascriptInterface
        public void state(String json) {
            ui.post(() -> {
                try {
                    playerState(json);
                } catch (JSONException e) {
                    Log.w(TAG, "state: " + e);
                }
            });
        }
    }

    private void playerState(String json) throws JSONException {
        if (web == null) return;
        if (json.isEmpty()) { // another device of this account took over
            if (!phase.equals(STARTING)) stopMusic();
            return;
        }
        JSONObject s = new JSONObject(json);
        boolean paused = s.getBoolean("paused");
        String uri = s.optString("uri");
        if (uri.isEmpty()) return;
        if (wanted.matches(SONG)) {
            // Its own song first; after that whatever Spotify plays next, in any context.
            // (linked_from: Spotify may play another market's copy of it, with its own uri)
            String first = resume == null ? wanted : resume.uri;
            if (!songSeen && !uri.equals(first) && !first.equals(s.optString("asked"))) return;
            songSeen = true;
        } else if (!wanted.equals(s.optString("context"))) return; // still the playlist before
        if (phase.equals(STARTING) && !asked) return; // from before our request, maybe another device's
        if (phase.equals(STARTING) && (paused || s.optBoolean("loading"))) return; // not heard yet
        ui.removeCallbacks(startTimeout);
        if (phase.equals(STARTING)) report("playing", "", false);
        if (sleep.trackEnded(track, uri)) {
            stopMusic();
            return;
        }
        measured = SystemClock.elapsedRealtime();
        position = Math.max(0, s.optInt("position"));
        duration = Math.max(0, s.optInt("duration"));
        shuffle = s.optBoolean("shuffle");
        repeat = Math.max(0, Math.min(2, s.optInt("repeat")));
        title = s.optString("title");
        artist = s.optString("artist");
        if (!uri.equals(track)) {
            track = uri;
            source = s.isNull("asked") ? uri : s.optString("asked");
            art = null;
            loadArt(s.optJSONArray("covers"));
        }
        phase(paused ? PAUSED : PLAYING);
    }

    private void loadArt(JSONArray covers) throws JSONException {
        String best = "";
        int w = -1;
        for (int i = 0; covers != null && i < covers.length(); i++) {
            JSONArray c = covers.getJSONArray(i);
            if (c.getInt(1) > w) {
                w = c.getInt(1);
                best = c.getString(0);
            }
        }
        final String url = cover = best;
        if (!url.startsWith("https://")) return;
        net.execute(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(10_000);
                h.setReadTimeout(10_000);
                byte[] d;
                try (InputStream i = h.getInputStream()) {
                    d = Account.all(i, 4 << 20);
                }
                Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length);
                ui.post(() -> {
                    if (!url.equals(cover)) return; // already the next song
                    art = b;
                    tell();
                });
            } catch (Exception e) {
                Log.w(TAG, "cover: " + e);
            }
        });
    }
}
