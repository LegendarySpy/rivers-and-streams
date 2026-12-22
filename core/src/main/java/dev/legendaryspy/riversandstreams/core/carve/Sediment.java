package dev.legendaryspy.riversandstreams.core.carve;

import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;
import dev.legendaryspy.riversandstreams.core.world.Material;

/**
 * What the water has laid down: bed and shore materials from local current speed, depth and the surrounding ground.
 *
 * <p>Fast water keeps only coarse sediment (gravel, cobbles, bare rock in mountains); moderate water mixes gravel and
 * sand; slow and still water drops sand, then clay and mud in its deepest, calmest parts. Shallow shelves and point
 * bars are sand. Choices come from smooth value noise a few blocks across, so materials form patches and bands
 * rather than per-block speckle. Pure in its arguments.
 */
final class Sediment {
    /** Lakes and ponds move no faster than this: little is washed up there, so their shores stay mostly grown over. */
    private static final int STILL = 40;

    private Sediment() {}

    /** Ground families, from the column's surface material. */
    private enum Ground { TEMPERATE, SANDY, RED_SANDY, COLD, ROCKY, SWAMP }

    private static Ground ground(int surface) {
        if (surface == Material.SAND || surface == Material.SANDSTONE) return Ground.SANDY;
        if (surface == Material.RED_SAND || surface == Material.RED_SANDSTONE || surface == Material.TERRACOTTA)
            return Ground.RED_SANDY;
        if (Material.isSnowy(surface)) return Ground.COLD;
        if (surface == Material.MUD || surface == Material.CLAY) return Ground.SWAMP;
        if (Material.isSoil(surface) || surface == Material.GRAVEL) return Ground.TEMPERATE;
        return Ground.ROCKY;
    }

    /**
     * Bed material under water.
     *
     * @param speed  local current, 0..255 (0 is still water)
     * @param depth  water depth above this block
     */
    static int bed(int surface, int speed, int depth, int x, int z) {
        Ground g = ground(surface);
        double s = speed / 255.0, n = noise(x, z, 4.0, 0x51ED), m = noise(x, z, 9.0, 0x7A3C);
        if (g == Ground.SANDY) return s > 0.55 && n > 0.7 ? Material.GRAVEL : Material.SAND;
        if (g == Ground.RED_SANDY) return s > 0.55 && n > 0.7 ? Material.GRAVEL : Material.RED_SAND;
        if (s >= 0.6) {                                                   // riffles, rapids, mountain torrents
            if (g == Ground.ROCKY || g == Ground.COLD) return n < 0.45 ? Material.STONE : n < 0.7 ? Material.COBBLESTONE : Material.GRAVEL;
            return n < 0.6 ? Material.GRAVEL : n < 0.8 ? Material.COBBLESTONE : Material.MOSSY_COBBLESTONE;
        }
        if (g == Ground.SWAMP) return n < 0.55 ? Material.MUD : n < 0.8 ? Material.CLAY : Material.DIRT;
        if (s >= 0.3) {                                                   // running water
            if (depth <= 1 && m > 0.5) return Material.SAND;
            return n < 0.55 ? Material.GRAVEL : n < 0.9 ? Material.SAND : Material.CLAY;
        }
        // Slow or still: sand on shelves and bars, fine sediment in deep calm water.
        if (depth <= 1) return g == Ground.COLD || g == Ground.ROCKY ? (n < 0.6 ? Material.GRAVEL : Material.SAND) : Material.SAND;
        if (depth >= 4) return n < 0.4 ? Material.CLAY : n < 0.75 ? Material.SAND : Material.GRAVEL;
        return n < 0.6 ? Material.SAND : n < 0.8 ? Material.GRAVEL : Material.CLAY;
    }

    /**
     * Shore material for a dry top block beside water, or 0 to keep the ground. {@code ring} is the distance to the
     * water, 1 to 3 blocks. Bars are long patches that taper off, with plain bank in between.
     */
    static int shore(int surface, int speed, int ring, int x, int z) {
        Ground g = ground(surface);
        if (g == Ground.SANDY || g == Ground.RED_SANDY || g == Ground.SWAMP) return 0;
        if (speed <= STILL) {
            if (ring > 2 || noise(x, z, 6, 0x2B9F) < 0.45 + 0.1 * ring) return 0;
        } else if (0.85 * noise(x, z, 13, 0x2B9F) + 0.15 * noise(x, z, 3, 0x61C7) < 0.36 + 0.06 * ring) return 0;
        boolean coarse = speed >= 150 || g == Ground.COLD;
        return noise(x, z, 8, 0x4D03) < (coarse ? 0.75 : 0.4) ? Material.GRAVEL : Material.SAND;
    }

    private static double noise(int x, int z, double scale, int salt) { return ValueNoise.at(x, z, scale, salt); }
}
