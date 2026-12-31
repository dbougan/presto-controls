package org.presto.controls.music;

/** Uses elapsed realtime. A fixed deadline includes pauses, a song timer does not. */
final class SleepTimer {
    long deadline;
    boolean endOfSong;

    void set(int minutes, long now) {
        endOfSong = minutes == -1;
        deadline = minutes > 0 ? now + Math.min(120, minutes) * 60_000L : 0;
    }

    long delay(long now, boolean playing, int duration, int position, long measured) {
        if (deadline > 0) return Math.max(0, deadline - now);
        if (!endOfSong || !playing || duration <= 0) return -1;
        return Math.max(0, duration - (long) position - Math.max(0, now - measured));
    }

    boolean trackEnded(String track, String next) {
        return endOfSong && !track.isEmpty() && !track.equals(next);
    }
}
