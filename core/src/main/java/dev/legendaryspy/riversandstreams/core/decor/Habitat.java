package dev.legendaryspy.riversandstreams.core.decor;

/**
 * What the riverside looks like where a decoration goes: a few traits read from the biome plus the wood its trees
 * are made of. The mod builds it from the real biome; the lab uses a patchwork of presets.
 *
 * @param trees how wooded the biome is, 0 (no trees, so no fallen logs) to 1 (forest)
 */
public record Habitat(int traits, Wood wood, float trees) {
    /** Sugar cane at the waterline. */
    public static final int WARM = 1;
    /** Frozen water: no seagrass, no lily pads, sparse plants. */
    public static final int COLD = 2;
    /** Desert and badlands: no grass or ferns, no moss. */
    public static final int ARID = 4;
    /** Forests, jungles, taigas, swamps: mossy boulders, a few lily pads. */
    public static final int WET = 8;
    /** Swamps: many lily pads. */
    public static final int SWAMP = 16;
    /** Taigas and jungles: ferns instead of grass. */
    public static final int FERNY = 32;
    /** Mountains and windswept hills: more boulders. */
    public static final int ROCKY = 64;

    public enum Wood { OAK, SPRUCE, BIRCH, JUNGLE, ACACIA, DARK_OAK, MANGROVE, CHERRY, PALE_OAK }

    public static final Habitat TEMPERATE = new Habitat(0, Wood.OAK, 0.3f);

    public boolean is(int trait) { return (traits & trait) != 0; }
}
