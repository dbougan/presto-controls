package org.presto.controls.music;

/**
 * Notices a song that "plays" without a sound. If a download hangs, Spotify's player says it
 * plays, counts on, and may never ask for the song again, also after skipping (2027-01-01).
 */
final class Silence {
    static final long MAX_MS = 8_000;
    private static final int RESCUES = 2; // new players in a row without a sound
    private long since;
    private int rescues, heardAt;
    private String heard = "";

    void reset() {
        pause();
        rescues = heardAt = 0;
        heard = "";
    }

    /** Nothing should be heard now. */
    void pause() { since = 0; }

    /** While the player isn't paused. True: it is stuck. */
    boolean stuck(boolean quiet, String track, int position, long now) {
        if (!quiet) {
            since = rescues = 0;
            heard = track;
            heardAt = position;
            return false;
        }
        if (since == 0) since = now;
        return now - since >= MAX_MS;
    }

    /** May another player try? */
    boolean rescue() {
        since = 0;
        return ++rescues <= RESCUES;
    }

    /** Where the song was last heard; 0 if it never was. */
    int position(String track) { return track.equals(heard) ? heardAt : 0; }
}
