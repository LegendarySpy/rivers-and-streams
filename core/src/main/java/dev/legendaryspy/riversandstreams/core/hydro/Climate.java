package dev.legendaryspy.riversandstreams.core.hydro;

/**
 * Climate to water. Inputs are the noise router's temperature and vegetation
 * (humidity) values, roughly in [-1, 1]. The bands follow vanilla's biome table: temperature above 0.55 is the desert
 * and badlands band whatever the humidity; the warm band from 0.2 to 0.55 splits by humidity into savanna (vegetation
 * below about -0.1) and jungle (above about 0.1); cooler bands never evaporate a lake. Vegetation above about 0.3 is
 * fully humid, below about -0.35 arid.
 */
public final class Climate {
    private Climate() {}

    /** Wetness in [wDry, 1]: humid climates approach 1, the desert band and arid ones approach wDry. */
    public static float wetness(float temperature, float vegetation, double wDry) {
        double w = humid(vegetation) * (1 - desert(temperature));
        return (float) (wDry + (1 - wDry) * w);
    }

    /**
     * Evaporation factor in [0, 1] for closed-lake water balance: full in the desert band, high where warm and arid
     * (savanna), zero where humid (jungle, swamp) or cold.
     */
    public static float dryness(float temperature, float vegetation) {
        double warm = smooth(0.15, 0.3, temperature), savanna = 1 - smooth(-0.3, 0.1, vegetation);
        return (float) Math.max(desert(temperature), warm * savanna);
    }

    private static double humid(float vegetation) { return smooth(-0.35, 0.3, vegetation); }

    private static double desert(float temperature) { return smooth(0.5, 0.6, temperature); }

    private static double smooth(double a, double b, double x) {
        double t = Math.clamp((x - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
