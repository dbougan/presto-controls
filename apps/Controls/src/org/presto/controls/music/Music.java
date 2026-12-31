package org.presto.controls.music;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.presto.controls.SystemLink;

import java.util.ArrayList;
import java.util.List;

/** The screens' side of the music: what plays, and the buttons. Main thread. */
public final class Music implements ServiceConnection {
    public record Playlist(String name, String uri) {}
    /** A song or playlist Spotify found; owner is a song's artists; cover is an image address or "". */
    public record Found(String name, String owner, String uri, String cover) {
        public boolean song() { return uri.startsWith("spotify:track:"); }
    }
    /** What a search came back with: null on trouble. */
    public interface Results { void found(List<Found> l); }

    private static Music instance;
    private final Context c;
    private final Messenger in = new Messenger(new Handler(Looper.getMainLooper(), this::message));
    private final List<Runnable> listeners = new ArrayList<>();
    private Messenger out;
    private Bundle state = new Bundle();
    private boolean keepFailed;
    private String asked, askedName; // a playlist the service hasn't taken on yet
    private boolean signingOut; // the service hasn't confirmed it yet
    private int searchId;
    private final java.util.Map<String, java.util.function.Consumer<String>> covers = new java.util.HashMap<>();

    public void cover(String uri, java.util.function.Consumer<String> result) {
        boolean pending = covers.put(uri, result) != null;
        if (!pending && out != null) requestCover(uri);
    }

    private void requestCover(String uri) {
        Bundle b = new Bundle();
        b.putString("uri", uri);
        send(MusicService.COVER, b);
    }

    public void stopCovers() { covers.clear(); }

    private Results results; // for the last search only

    public static Music get(Context c) {
        if (instance == null) instance = new Music(c.getApplicationContext());
        return instance;
    }

    private Music(Context c) {
        this.c = c;
        bind();
    }

    private void bind() { c.bindService(new Intent(c, MusicService.class), this, Context.BIND_AUTO_CREATE); }

    @Override
    public void onServiceConnected(ComponentName n, IBinder b) {
        out = new Messenger(b);
        if (failed()) keepFailed = true;
        send(MusicService.WATCH, null);
        for (String uri : covers.keySet()) requestCover(uri);
        if (signingOut) send(MusicService.SIGN_OUT, null);
        if (asked != null) play(asked, askedName);
    }

    /**
     * It ended its process on purpose after a start that didn't work: bind
     * again for a new one at once. Or it crashed: Android starts it again,
     * because we stay bound, and waits longer each time.
     */
    @Override
    public void onServiceDisconnected(ComponentName n) {
        out = null;
        stopCovers();
        if (state.getBoolean("restarting")) {
            c.unbindService(this);
            bind();
            return; // still shows how it ended
        }
        state = new Bundle();
        changed();
    }

    private boolean message(Message m) {
        if (m.what == MusicService.COVER) {
            Bundle b = m.getData();
            var receive = covers.remove(b.getString("uri"));
            if (receive != null) receive.accept(b.getString("url", ""));
            return true;
        }
        if (m.what == MusicService.FOUND) {
            found(m.getData());
            return true;
        }
        if (m.what != MusicService.STATE) return false;
        Bundle s = m.getData();
        s.setClassLoader(Bitmap.class.getClassLoader());
        boolean fresh = MusicService.OFF.equals(s.getString("phase"));
        if (keepFailed && fresh) { // the new process knows nothing of the failure
            keepFailed = false;
            return true;
        }
        keepFailed = false;
        state = s;
        if (s.getBoolean("restarting")) signingOut = false;
        if (asked != null && !s.getBoolean("restarting") && !fresh) asked = null;
        changed();
        return true;
    }

    private void changed() {
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    private void send(int what, Bundle data) {
        if (out == null) return;
        Message m = Message.obtain(null, what);
        m.replyTo = in;
        if (data != null) m.setData(data);
        try {
            out.send(m);
        } catch (RemoteException e) {
            Log.w("Presto.Music", "player gone: " + e);
        }
    }

    /** Spotify's playlists for these words; only the last search answers. False: no player to ask. */
    public boolean search(String q, Results r) {
        if (out == null) return false;
        results = r;
        Bundle b = new Bundle();
        b.putString("q", q);
        b.putInt("id", ++searchId);
        send(MusicService.SEARCH, b);
        return true;
    }

    /** Answers to searches still out are dropped. */
    public void stopSearching() { results = null; }

    private void found(Bundle b) {
        if (b.getInt("id") != searchId || results == null) return; // an older search
        Results r = results;
        if (b.getBoolean("error")) {
            r.found(null);
            return;
        }
        List<String> names = b.getStringArrayList("names"), owners = b.getStringArrayList("owners"),
                uris = b.getStringArrayList("uris"), covers = b.getStringArrayList("covers");
        List<Found> l = new ArrayList<>();
        for (int i = 0; names != null && i < names.size(); i++) {
            l.add(new Found(names.get(i), owners.get(i), uris.get(i), covers.get(i)));
        }
        r.found(l);
    }

    public void listen(Runnable r) { listeners.add(r); }
    public void unlisten(Runnable r) { listeners.remove(r); }

    private String phase() { return state.getString("phase", MusicService.OFF); }
    public boolean starting() { return phase().equals(MusicService.STARTING); }
    public boolean playing() { return phase().equals(MusicService.PLAYING); }
    public String problem() { return state.getString("problem", "Couldn’t play. Try another selection."); }
    public boolean failed() { return phase().equals(MusicService.FAILED); }
    /** There is a song to show: playing or paused. */
    public boolean on() { return playing() || phase().equals(MusicService.PAUSED); }
    public String playlist() { return state.getString("playlist", ""); }
    /** What playlist() was called when it was started. */
    public String name() { return state.getString("name", ""); }
    public String title() { return state.getString("title", ""); }
    public String artist() { return state.getString("artist", ""); }
    public Bitmap art() { return state.getParcelable("art", Bitmap.class); }

    public void play(String uri, String name) {
        asked = uri;
        askedName = name;
        Bundle b = new Bundle();
        b.putString("uri", uri);
        b.putString("name", name);
        send(MusicService.PLAY, b);
    }
    public void setTimer(int minutes) {
        Bundle b = new Bundle();
        b.putInt("minutes", minutes);
        send(MusicService.TIMER, b);
    }
    public long deadline() { return state.getLong("deadline"); }
    public boolean endOfSong() { return state.getBoolean("endOfSong"); }
    public void changeShuffle() { send(MusicService.SHUFFLE, null); }
    public void changeRepeat() { send(MusicService.REPEAT, null); }
    public boolean changingMode() { return state.getBoolean("changingMode"); }
    public String modeError() { return state.getString("modeError", ""); }
    public boolean shuffle() { return state.getBoolean("shuffle"); }
    public int repeat() { return state.getInt("repeat"); }
    public int duration() { return state.getInt("duration"); }
    public int position() {
        long elapsed = playing() ? android.os.SystemClock.elapsedRealtime() - state.getLong("measured") : 0;
        return (int) Math.min(duration(), state.getInt("position") + Math.max(0, elapsed));
    }

    public void toggle() { send(MusicService.TOGGLE, null); }
    public void next() { send(MusicService.NEXT, null); }
    public void previous() { send(MusicService.PREVIOUS, null); }
    public void stop() {
        asked = null;
        send(MusicService.STOP, null);
    }

    /** After Account.signOut: ends the music and clears the player. */
    public void signOut() {
        asked = null;
        signingOut = true;
        send(MusicService.SIGN_OUT, null);
    }

    /** The favorites, from this phone's settings on the server. */
    public List<Playlist> playlists() {
        List<Playlist> l = new ArrayList<>();
        try {
            JSONObject s = SystemLink.get(c).settings("music");
            JSONArray a = s == null ? null : s.optJSONArray("playlists");
            for (int i = 0; a != null && i < a.length(); i++) {
                l.add(new Playlist(a.getJSONObject(i).getString("name"), a.getJSONObject(i).getString("uri")));
            }
        } catch (Exception e) {
            // No settings yet.
        }
        return l;
    }
}
