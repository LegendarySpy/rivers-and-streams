package dev.legendaryspy.riversandstreams.fabric;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import dev.legendaryspy.riversandstreams.core.decor.Habitat;
import dev.legendaryspy.riversandstreams.core.decor.Habitat.Wood;

/** Biome to riverside habitat, from vanilla's biome tags, keys and base temperature. Cached per biome. */
final class Habitats {
    private Habitats() {}

    private static final Map<Holder<Biome>, Habitat> CACHE = new ConcurrentHashMap<>();

    static Habitat of(Holder<Biome> biome) { return CACHE.computeIfAbsent(biome, Habitats::classify); }

    private static Habitat classify(Holder<Biome> b) {
        float t = b.value().getBaseTemperature();
        boolean swamp = b.is(Biomes.SWAMP) || b.is(Biomes.MANGROVE_SWAMP);
        boolean arid = b.is(Biomes.DESERT) || b.is(BiomeTags.IS_BADLANDS);
        boolean taiga = b.is(BiomeTags.IS_TAIGA), jungle = b.is(BiomeTags.IS_JUNGLE), forest = b.is(BiomeTags.IS_FOREST);
        boolean cold = t < 0.15f;
        boolean rocky = b.is(BiomeTags.IS_HILL) || b.is(Biomes.STONY_SHORE)
            || b.is(BiomeTags.IS_MOUNTAIN) && !b.is(Biomes.MEADOW) && !b.is(Biomes.CHERRY_GROVE);
        boolean bare = b.is(Biomes.STONY_PEAKS) || b.is(Biomes.JAGGED_PEAKS) || b.is(Biomes.FROZEN_PEAKS)
            || b.is(Biomes.ICE_SPIKES) || b.is(Biomes.STONY_SHORE);
        int traits = (t >= 0.8f ? Habitat.WARM : 0) | (cold ? Habitat.COLD : 0) | (arid ? Habitat.ARID : 0)
            | (forest || taiga || jungle || swamp ? Habitat.WET : 0) | (swamp ? Habitat.SWAMP : 0)
            | (taiga || jungle ? Habitat.FERNY : 0) | (rocky ? Habitat.ROCKY : 0);
        Wood wood;
        float trees;
        if (b.is(Biomes.MANGROVE_SWAMP)) { wood = Wood.MANGROVE; trees = 1; }
        else if (jungle) { wood = Wood.JUNGLE; trees = 1; }
        else if (taiga || b.is(Biomes.GROVE) || b.is(Biomes.WINDSWEPT_FOREST)) { wood = Wood.SPRUCE; trees = 1; }
        else if (b.is(Biomes.BIRCH_FOREST) || b.is(Biomes.OLD_GROWTH_BIRCH_FOREST)) { wood = Wood.BIRCH; trees = 1; }
        else if (b.is(Biomes.DARK_FOREST)) { wood = Wood.DARK_OAK; trees = 1; }
        else if (b.is(Biomes.PALE_GARDEN)) { wood = Wood.PALE_OAK; trees = 1; }
        else if (b.is(Biomes.CHERRY_GROVE)) { wood = Wood.CHERRY; trees = 0.8f; }
        else if (b.is(BiomeTags.IS_SAVANNA)) { wood = Wood.ACACIA; trees = 0.3f; }
        else if (forest || swamp) { wood = Wood.OAK; trees = 1; }
        else if (b.is(Biomes.WOODED_BADLANDS)) { wood = Wood.OAK; trees = 0.3f; }
        else if (arid || bare) { wood = Wood.OAK; trees = 0; }
        else if (cold || rocky) { wood = Wood.SPRUCE; trees = 0.2f; }
        else { wood = Wood.OAK; trees = 0.3f; }
        return new Habitat(traits, wood, trees);
    }
}
