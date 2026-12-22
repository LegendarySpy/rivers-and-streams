package dev.legendaryspy.riversandstreams.terrain;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Vanilla overworld world generation for one seed with no world and no server. The registries, tags and the
 * generator are loaded once per process from the vanilla data pack, the same way the game loads them; only the
 * {@link RandomState} is per seed.
 */
public final class Headless {
    /** Seed-independent state: registries with tags bound, and the overworld generator of the default preset. */
    private static final class Vanilla {
        static final double BOOT_MILLIS;
        static final RegistryAccess.Frozen REGISTRIES;
        static final NoiseBasedChunkGenerator GENERATOR;
        static final Aquifer.FluidPicker FLUID_PICKER;

        static {
            long t0 = System.nanoTime();
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            // The first half of WorldLoader.load: tags and worldgen registries, without recipes, loot or commands.
            var packs = new WorldLoader.PackConfig(
                ServerPacksSource.createVanillaTrustedRepository(), WorldDataConfiguration.DEFAULT, false, true);
            try (CloseableResourceManager resources = packs.createResourceManager().getSecond()) {
                LayeredRegistryAccess<RegistryLayer> layers = RegistryLayer.createRegistryAccess();
                List<Registry.PendingTags<?>> tags =
                    TagLoader.loadTagsForExistingRegistries(resources, layers.getLayer(RegistryLayer.STATIC));
                List<HolderLookup.RegistryLookup<?>> context =
                    TagLoader.buildUpdatedLookups(layers.getAccessForLoading(RegistryLayer.WORLD), tags);
                RegistryAccess.Frozen world =
                    RegistryDataLoader.load(resources, context, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run).join();
                tags.forEach(Registry.PendingTags::apply);
                REGISTRIES = layers.replaceFrom(RegistryLayer.WORLD, world).compositeAccess();
                HolderLookup.Provider lookup =
                    HolderLookup.Provider.create(Stream.concat(context.stream(), world.listRegistries()));
                GENERATOR = (NoiseBasedChunkGenerator) lookup.lookupOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().overworld();
            }
            FLUID_PICKER = fluidPicker(GENERATOR);
            BOOT_MILLIS = (System.nanoTime() - t0) / 1e6;
        }
    }

    private final long seed;
    private final RandomState randomState;
    private final LevelHeightAccessor heightAccessor;

    private Headless(long seed) {
        this.seed = seed;
        var noise = settings().noiseSettings();
        this.heightAccessor = LevelHeightAccessor.create(noise.minY(), noise.height());
        this.randomState = RandomState.createForGenerator(
            Vanilla.REGISTRIES.lookupOrThrow(Registries.NOISE), seed, Vanilla.GENERATOR, heightAccessor);
    }

    public static Headless overworld(long seed) { return new Headless(seed); }

    /** Time the one-time boot took, booting now if it has not happened yet. */
    public static double bootMillis() { return Vanilla.BOOT_MILLIS; }

    /**
     * The generator's global fluid picker (sea below sea level, lava near the bottom). The field is private:
     * reflection here, an access widener in the mod.
     */
    public static Aquifer.FluidPicker fluidPicker(NoiseBasedChunkGenerator generator) {
        try {
            Field f = NoiseBasedChunkGenerator.class.getDeclaredField("globalFluidPicker");
            f.setAccessible(true);
            return (Aquifer.FluidPicker) ((Supplier<?>) f.get(generator)).get();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("NoiseBasedChunkGenerator.globalFluidPicker not readable", e);
        }
    }

    public long seed() { return seed; }
    public RandomState randomState() { return randomState; }
    public NoiseBasedChunkGenerator generator() { return Vanilla.GENERATOR; }
    public NoiseGeneratorSettings settings() { return Vanilla.GENERATOR.generatorSettings().value(); }
    public Aquifer.FluidPicker fluidPicker() { return Vanilla.FLUID_PICKER; }
    public RegistryAccess.Frozen registries() { return Vanilla.REGISTRIES; }
    public LevelHeightAccessor heightAccessor() { return heightAccessor; }

    public McTerrainSource terrainSource(ExecutorService executor) {
        return new McTerrainSource(randomState, settings(), fluidPicker(), executor);
    }
}
