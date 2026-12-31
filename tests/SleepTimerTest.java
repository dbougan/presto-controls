package org.presto.controls.music;

public class SleepTimerTest {
    public static void main(String[] args) {
        SleepTimer t = new SleepTimer();
        assert t.delay(500, true, 4000, 0, 500) == -1;
        t.set(15, 500);
        assert t.delay(1500, false, 4000, 0, 500) == 899000;
        assert !t.trackEnded("a", "b");
        assert t.delay(910000, true, 4000, 0, 500) == 0;
        t.set(-1, 500);
        assert t.delay(1500, true, 4000, 2000, 500) == 1000;
        assert t.delay(1500, false, 4000, 2000, 500) == -1;
        assert t.delay(2200, true, 0, 0, 500) == -1;
        assert t.trackEnded("a", "b");
        assert !t.trackEnded("a", "a");
        t.set(0, 0);
        assert !t.trackEnded("a", "b");
        assert t.delay(0, true, 4000, 0, 500) == -1;
    }
}
