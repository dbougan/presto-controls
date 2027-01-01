package org.presto.controls.music;

public class SilenceTest {
    public static void main(String[] args) {
        Silence s = new Silence();
        assert !s.stuck(true, "a", 0, 1000);
        assert !s.stuck(true, "a", 6000, 7000);
        assert !s.stuck(false, "a", 7000, 8000); // slow, but it came
        assert !s.stuck(false, "a", 60000, 61000);
        assert !s.stuck(true, "a", 62000, 63000);
        assert s.stuck(true, "a", 70000, 71000);
        // The player counted on in silence: back to what was heard.
        assert s.position("a") == 60000;
        assert s.position("b") == 0;
        assert s.rescue();
        assert !s.stuck(true, "a", 0, 72000); // a new player gets its own time
        assert s.stuck(true, "a", 0, 80000);
        assert s.rescue();
        assert !s.rescue(); // enough: say that it doesn't work
        assert s.position("a") == 60000;
        s.stuck(false, "a", 61000, 90000);
        assert s.rescue(); // heard again, so the count starts over
        // A pause isn't silence.
        assert !s.stuck(true, "b", 0, 100000);
        s.pause();
        assert !s.stuck(true, "b", 0, 200000);
        s.reset();
        assert s.position("a") == 0;
    }
}
