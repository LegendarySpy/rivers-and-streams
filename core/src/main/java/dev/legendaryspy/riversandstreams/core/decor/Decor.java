package dev.legendaryspy.riversandstreams.core.decor;

import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;

/**
 * The blocks decoration places, as small int codes the mod maps to block states. {@link #block} gives each one's
 * meaning for water in the core vocabulary, which is how the lab sees them: plants that water washes away are
 * {@link Block#PLANT}, sugar cane, lily pads and logs keep water out like {@link Block#WOODY}, seagrass is the source
 * water it is waterlogged with.
 */
public final class Decor {
    private Decor() {}

    /** Air, only ever written over a plant left without support (a tall plant's upper half). */
    public static final int CLEAR = 0;
    public static final int STONE = 1, ANDESITE = 2, COBBLESTONE = 3, MOSSY_COBBLESTONE = 4;
    public static final int SHORT_GRASS = 5, FERN = 6, TALL_GRASS = 7, TALL_GRASS_TOP = 8, LARGE_FERN = 9,
        LARGE_FERN_TOP = 10, SUGAR_CANE = 11, LILY_PAD = 12, SEAGRASS = 13, TALL_SEAGRASS = 14, TALL_SEAGRASS_TOP = 15;
    /** Logs: {@code LOG + 2 * wood.ordinal() + axis}, axis 0 along x, 1 along z. */
    public static final int LOG = 17;
    public static final int MOSS = 16;
    public static final int COUNT = LOG + 2 * Habitat.Wood.values().length;

    public static int log(Habitat.Wood wood, boolean alongZ) { return LOG + 2 * wood.ordinal() + (alongZ ? 1 : 0); }
    public static Habitat.Wood wood(int code) { return Habitat.Wood.values()[(code - LOG) >> 1]; }
    public static boolean alongZ(int code) { return ((code - LOG) & 1) == 1; }

    public static boolean isStone(int code) { return code >= STONE && code <= MOSSY_COBBLESTONE; }

    /** The block in the core vocabulary: what the lab writes and what the fluid checks see. */
    public static byte block(int code) {
        return switch (code) {
            case CLEAR -> Block.AIR;
            case STONE, ANDESITE -> Block.solid(Material.STONE);
            case COBBLESTONE -> Block.solid(Material.COBBLESTONE);
            case MOSS -> Block.solid(Material.MOSS);
            case MOSSY_COBBLESTONE -> Block.solid(Material.MOSSY_COBBLESTONE);
            case SHORT_GRASS, FERN, TALL_GRASS, TALL_GRASS_TOP, LARGE_FERN, LARGE_FERN_TOP -> Block.PLANT;
            case SEAGRASS, TALL_SEAGRASS, TALL_SEAGRASS_TOP -> Block.SOURCE;
            default -> Block.WOODY; // sugar cane, lily pad, logs
        };
    }
}
