package org.presto.controls;

public class LightSettingTest {
    public static void main(String[] args) {
        LightSetting relax = new LightSetting(40, 2700, -1);
        assert relax.matches(40, 2700, new int[0]);
        assert relax.matches(42, 2600, new int[0]);
        assert !relax.matches(43, 2700, new int[0]);
        assert !relax.matches(40, 3000, new int[0]);
        assert !relax.matches(40, 0, new int[]{0xff2200});
        LightSetting red = new LightSetting(40, 0, 0xfd0100);
        assert red.matches(40, 0, new int[]{0xff0000});
        assert !red.matches(40, 0, new int[]{0xff0000, 0x00ff00});
        assert !red.matches(40, 0, new int[]{0x00ff00});
        assert !red.similar(relax);
        assert relax.similar(new LightSetting(41, 2680, -1));
        assert !relax.similar(new LightSetting(100, 4000, -1));
    }
}
