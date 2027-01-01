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

        // A bulb that can't go below 2200 K: Nightlight stays lit until the room changes.
        LightSetting night = new LightSetting(5, 2202, -1);
        assert !night.matches(5, 2000, new int[0]);
        assert new LightSetting(5, 2202, -1).still(night, false);
        assert !new LightSetting(60, 2202, -1).still(night, false);
        assert !new LightSetting(5, 4000, -1).still(night, false);
        // Several colors: the room's average color may move, the level may not.
        LightSetting party = new LightSetting(70, 0, 0x9a6a80);
        assert new LightSetting(70, 0, 0x4010ff).still(party, true);
        assert !new LightSetting(70, 0, 0x4010ff).still(party, false);
        assert !new LightSetting(70, 2700, -1).still(party, true);
        assert !new LightSetting(30, 0, 0x9a6a80).still(party, true);
    }
}
