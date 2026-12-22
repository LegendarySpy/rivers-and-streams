package dev.legendaryspy.riversandstreams.lab.world;

import java.util.Set;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.decor.Decor;
import dev.legendaryspy.riversandstreams.core.decor.Decorator;
import dev.legendaryspy.riversandstreams.core.decor.Habitat;
import dev.legendaryspy.riversandstreams.core.decor.HabitatLookup;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Riverside decoration in the lab, run right after each chunk is carved, as the game's feature steps do. The lab has
 * no biomes, so habitats come as a patchwork of presets in 48-block cells, which puts every kind of decoration in
 * front of the checks. Decorations are written as what they are to water (see {@link Decor#block}).
 */
public final class LabDecor {
    private LabDecor() {}

    private static final Habitat[] PRESETS = {
        new Habitat(Habitat.WET, Habitat.Wood.OAK, 1f),                                     // forest
        new Habitat(Habitat.WET | Habitat.FERNY, Habitat.Wood.SPRUCE, 1f),                  // taiga
        new Habitat(Habitat.WARM | Habitat.WET | Habitat.SWAMP, Habitat.Wood.OAK, 0.6f),    // swamp
        new Habitat(Habitat.WARM, Habitat.Wood.OAK, 0.3f),                                  // plains
        new Habitat(Habitat.WARM | Habitat.WET | Habitat.FERNY, Habitat.Wood.JUNGLE, 1f),   // jungle
        new Habitat(Habitat.WARM | Habitat.ARID, Habitat.Wood.OAK, 0f),                     // desert
        new Habitat(Habitat.ROCKY, Habitat.Wood.SPRUCE, 0.3f),                              // mountains
        new Habitat(Habitat.COLD | Habitat.ROCKY, Habitat.Wood.SPRUCE, 0.2f),               // snowy slopes
    };

    public static HabitatLookup patchwork(long seed) {
        return (x, y, z) -> {
            long h = (Math.floorDiv(x, 48) * 0x9E3779B97F4A7C15L) ^ (Math.floorDiv(z, 48) * 0xC2B2AE3D27D4EB4FL) ^ seed;
            h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
            return PRESETS[(int) Math.floorMod(h, (long) PRESETS.length)];
        };
    }

    public static Decorator decorator(VoxelVolume v, PlanLookup plans, long seed) {
        return new Decorator(v, plans, patchwork(seed), seed);
    }

    /** Decorates one chunk of {@code v}; every block placed is added to {@code placed} (V8 does not count them). */
    public static Decorator.Stats chunk(Decorator d, VoxelVolume v, int cx, int cz, Set<Long> placed) {
        return d.decorateChunk(cx, cz, (x, y, z, code) -> {
            byte b = Decor.block(code);
            v.set(x, y, z, b);
            if (Block.isSolid(b)) placed.add(Invariants.key(x, y, z));
        });
    }
}
