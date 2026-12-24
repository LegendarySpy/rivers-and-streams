package dev.legendaryspy.riversandstreams.fabric;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.GenerationStep;

/** Wiring only: the restoring and decoration features in every overworld biome, the flow layer, plan prefetch. */
public final class RiversAndStreams implements ModInitializer {
    public static final String ID = "riversandstreams";

    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath(ID, path); }

    @Override
    public void onInitialize() {
        Flows.register();
        Freezing.register();
        RiverParticles.register();
        // Data packs lay ground over our water in the steps between; the last step before vegetation puts it back.
        Registry.register(BuiltInRegistries.FEATURE_TYPE, id("restore"), RestoreFeature.CODEC);
        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.FLUID_SPRINGS,
            ResourceKey.create(Registries.PLACED_FEATURE, id("restore")));
        // Riverside decoration after vanilla's own vegetation in each chunk, so it only fills what is still empty.
        Registry.register(BuiltInRegistries.FEATURE_TYPE, id("decor"), DecorFeature.CODEC);
        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.VEGETAL_DECORATION,
            ResourceKey.create(Registries.PLACED_FEATURE, id("decor")));
        ServerLevelEvents.LOAD.register((server, level) -> LevelWater.load(level));
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> { if (!generated) LevelWater.retrofit(level, chunk); });
        ServerTickEvents.END_LEVEL_TICK.register(LevelWater::prefetch);
        ServerTickEvents.END_LEVEL_TICK.register(LevelWater::attachFound);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> LevelWater.closeAll());
    }
}
