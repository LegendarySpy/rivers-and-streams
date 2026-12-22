package dev.legendaryspy.riversandstreams.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WorldSettingsTest {
    @Test
    void defaultsKeepTheTunedLook() {
        assertEquals(Params.defaults(), Params.defaults().scaled(WorldSettings.defaults()));
    }

    @Test
    void handEditedValuesStayInRange() {
        assertEquals(new WorldSettings(2, 0.5, 6, 0, 2), new WorldSettings(99, -1, 0, -3, 50));
    }
}
