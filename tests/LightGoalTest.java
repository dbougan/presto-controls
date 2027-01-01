package org.presto.controls;

public class LightGoalTest {
    public static void main(String[] args) {
        LightSetting bright = new LightSetting(100, 4000, -1), half = new LightSetting(50, 4000, -1);
        // Switched off: late news that it is on, or fading, doesn't count.
        assert !LightGoal.OFF.fits(true, bright);
        assert !LightGoal.OFF.fits(true, half);
        assert LightGoal.OFF.fits(false, half);
        // Switched on: how bright is for the room to say.
        assert LightGoal.ON.fits(true, half);
        assert !LightGoal.ON.fits(false, half);

        LightGoal relax = new LightGoal(true, 40, 2700, -1);
        assert relax.fits(true, new LightSetting(41, 2680, -1));
        assert !relax.fits(true, new LightSetting(70, 3300, -1));
        assert !relax.fits(true, new LightSetting(40, 0, 0xff0000));
        // A change right after keeps the rest of what was asked for.
        assert relax.withLevel(60).fits(true, new LightSetting(60, 2700, -1));
        assert !relax.withLevel(60).fits(true, new LightSetting(60, 4000, -1));
        assert relax.withColor(0xff0000).fits(true, new LightSetting(40, 0, 0xfd0100));
        assert !relax.withColor(0xff0000).fits(true, new LightSetting(40, 2700, -1));
        assert LightGoal.OFF.withLevel(30).fits(true, new LightSetting(30, 4000, -1));
        // Several colors: the room's one color can't tell.
        LightGoal party = new LightGoal(true, 70, 0, -1);
        assert party.fits(true, new LightSetting(70, 0, 0x9a6a80));
        assert !party.fits(true, half);
    }
}
