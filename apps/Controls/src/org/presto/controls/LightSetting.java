package org.presto.controls;

/** Room-wide values. A group reading cannot prove a multi-bulb pattern. */
record LightSetting(int level, int kelvin, int rgb) {
    boolean matches(int brightness, int white, int[] colors) {
        if (Math.abs(level - brightness) > 2) return false;
        if (white > 0) return kelvin > 0 && rgb < 0 && Math.abs(kelvin - white) <= 100;
        return colors.length == 1 && rgb >= 0 && close(rgb, colors[0]);
    }

    static boolean close(int a, int b) {
        int d = 0;
        for (int sh = 0; sh <= 16; sh += 8) d += Math.abs(((a >> sh) & 255) - ((b >> sh) & 255));
        return d < 60;
    }

    boolean similar(LightSetting other) {
        return other != null && Math.abs(level - other.level) <= 1
                && Math.abs(kelvin - other.kelvin) <= 50
                && (rgb == other.rgb || rgb >= 0 && other.rgb >= 0 && close(rgb, other.rgb));
    }
}
