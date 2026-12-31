package org.presto.controls.music;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The Spotify sign-in. An admin signs in on the
 * server's page; the phone gets the refresh token, good for 180 days, and
 * fetches an access token with it every hour. music.json is written by the
 * main process (a new sign-in, a sign-out) and by the player (a replaced
 * token), one at a time: see locked().
 */
public final class Account {
    private static final String TAG = "Presto.Music";
    private static final String FILE = "music.json", REPORT = "music-report.json";

    /** Spotify no longer accepts the sign-in: someone has to sign in again. */
    static final class SignedOut extends IOException {
        SignedOut(String m) { super(m); }
    }

    /** An answer from Spotify other than 2xx. */
    static final class Refused extends IOException {
        final int code;
        Refused(int code, String m) { super(code + " " + m); this.code = code; }
    }

    private final Context c;
    private String access, accessFrom;
    private long accessUntil;

    Account(Context c) { this.c = c; }

    static JSONObject read(Context c) { return read(c, FILE); }

    private static JSONObject read(Context c, String file) {
        try {
            return new JSONObject(new String(Files.readAllBytes(new File(c.getFilesDir(), file).toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static void write(Context c, JSONObject j) throws IOException { write(c, FILE, j); }

    private static void write(Context c, String file, JSONObject j) throws IOException {
        File tmp = new File(c.getFilesDir(), file + "." + android.os.Process.myPid() + ".tmp");
        Files.write(tmp.toPath(), j.toString().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(new File(c.getFilesDir(), file))) throw new IOException("rename " + file);
    }

    /** A new sign-in from the server: {client_id, refresh_token, signed_in_at}. */
    public static void signIn(Context c, JSONObject s) throws Exception {
        JSONObject j = new JSONObject();
        for (String k : new String[] {"client_id", "refresh_token", "signed_in_at"}) {
            String v = s.getString(k);
            if (v.isEmpty() || v.length() > 4096) throw new IllegalArgumentException("bad " + k);
            j.put(k, v);
        }
        locked(c, () -> write(c, j));
        Log.i(TAG, "new sign-in");
    }

    /** Forgets the sign-in, half-written copies too. The player is told by Music.signOut. */
    public static void signOut(Context c) throws Exception {
        locked(c, () -> {
            File[] all = c.getFilesDir().listFiles((d, name) -> name.equals(FILE) || name.startsWith(FILE + "."));
            if (all == null) throw new IOException("no list of files");
            for (File f : all) Files.deleteIfExists(f.toPath());
        });
        Log.i(TAG, "signed out");
    }

    private interface Change { void run() throws Exception; }

    /** Two processes change the sign-in: without this, a token replaced just now could undo a sign-out. */
    private static void locked(Context c, Change r) throws Exception {
        synchronized (Account.class) { // the file lock only keeps other processes out
            try (RandomAccessFile f = new RandomAccessFile(new File(c.getFilesDir(), "music-lock"), "rw");
                    FileLock l = f.getChannel().lock()) {
                r.run();
            }
        }
    }

    /** Changes the saved sign-in, unless it was replaced or removed meanwhile. */
    private static boolean update(Context c, String refresh, String key, Object value) throws Exception {
        boolean[] done = {false};
        locked(c, () -> {
            JSONObject now = read(c);
            if (now == null || !refresh.equals(now.optString("refresh_token"))) return;
            write(c, now.put(key, value));
            done[0] = true;
        });
        return done[0];
    }

    static boolean signedIn(Context c) {
        JSONObject j = read(c);
        return j != null && !j.optBoolean("expired");
    }

    /** For the server's page; never the token itself. */
    public static JSONObject status(Context c) throws org.json.JSONException {
        JSONObject j = read(c), st = new JSONObject();
        st.put("signed_in", signedIn(c));
        if (j != null) st.put("signed_in_at", j.optString("signed_in_at"));
        JSONObject r = read(c, REPORT);
        if (r != null) {
            st.put("last_start", r.opt("last_start"));
            st.put("last_failure", r.opt("last_failure"));
        }
        return st;
    }

    /** How the last start went, for the server's page: a production phone has no log to read. */
    static void report(Context c, JSONObject start, boolean failed) {
        try {
            JSONObject r = read(c, REPORT);
            if (r == null) r = new JSONObject();
            r.put("last_start", start);
            if (failed) r.put("last_failure", start);
            write(c, REPORT, r);
        } catch (Exception e) {
            Log.w(TAG, "report: " + e);
        }
    }

    /** A valid access token. Blocks. */
    synchronized String token() throws Exception {
        JSONObject j = read(c);
        if (j == null) throw new SignedOut("never signed in");
        String refresh = j.getString("refresh_token");
        if (access != null && refresh.equals(accessFrom) && SystemClock.elapsedRealtime() < accessUntil) return access;
        if (j.optBoolean("expired")) throw new SignedOut("sign-in expired");
        String form = "grant_type=refresh_token&client_id=" + URLEncoder.encode(j.getString("client_id"), "UTF-8")
                + "&refresh_token=" + URLEncoder.encode(refresh, "UTF-8");
        JSONObject r;
        try {
            r = new JSONObject(http("POST", "https://accounts.spotify.com/api/token", null,
                    "application/x-www-form-urlencoded", form));
        } catch (Refused e) {
            if (e.code == 400 && e.getMessage().contains("invalid_grant")) {
                update(c, refresh, "expired", true);
                throw new SignedOut("sign-in expired");
            }
            throw e;
        }
        access = r.getString("access_token");
        accessUntil = SystemClock.elapsedRealtime() + (r.optLong("expires_in", 3600) - 120) * 1000;
        String next = r.optString("refresh_token");
        accessFrom = refresh;
        if (!next.isEmpty() && !next.equals(refresh) && update(c, refresh, "refresh_token", next)) accessFrom = next;
        return access;
    }

    /** A Web API call; returns the body. */
    String api(String method, String path, JSONObject body) throws Exception {
        return http(method, "https://api.spotify.com/v1" + path, token(), "application/json",
                body == null ? "" : body.toString());
    }

    private static String http(String method, String url, String bearer, String type, String body) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(10_000);
            h.setReadTimeout(15_000);
            h.setRequestMethod(method);
            if (bearer != null) h.setRequestProperty("Authorization", "Bearer " + bearer);
            if (!method.equals("GET")) {
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                h.setRequestProperty("Content-Type", type);
                h.setDoOutput(true);
                h.setFixedLengthStreamingMode(b.length);
                h.getOutputStream().write(b);
            }
            int code = h.getResponseCode();
            InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
            String text = in == null ? "" : new String(all(in, 1 << 20), StandardCharsets.UTF_8);
            if (code < 200 || code > 299) throw new Refused(code, text.length() > 300 ? text.substring(0, 300) : text);
            return text;
        } finally {
            h.disconnect();
        }
    }

    static byte[] all(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            o.write(b, 0, n);
            if (o.size() > max) throw new IOException("answer too large");
        }
        return o.toByteArray();
    }
}
