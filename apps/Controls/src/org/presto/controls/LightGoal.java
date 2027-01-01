package org.presto.controls;

/**
 * What this phone last asked the room for. Level 0, kelvin 0 and rgb -1 weren't asked for.
 * The bulbs report late and one by one, so for a while only a reading that fits this counts.
 */
record LightGoal(boolean on, int level, int kelvin, int rgb) {
    static final LightGoal OFF = new LightGoal(false, 0, 0, -1), ON = new LightGoal(true, 0, 0, -1);

    LightGoal withLevel(int n) { return new LightGoal(true, n, kelvin, rgb); }
    LightGoal withWhite(int k) { return new LightGoal(true, level, k, -1); }
    LightGoal withColor(int c) { return new LightGoal(true, level, 0, c); }

    boolean fits(boolean isOn, LightSetting now) {
        if (isOn != on) return false;
        if (!on) return true;
        if (level > 0 && Math.abs(now.level() - level) > 2) return false;
        if (kelvin > 0) return now.rgb() < 0 && Math.abs(now.kelvin() - kelvin) <= 100;
        return rgb < 0 || now.rgb() >= 0 && LightSetting.close(now.rgb(), rgb);
    }
}
