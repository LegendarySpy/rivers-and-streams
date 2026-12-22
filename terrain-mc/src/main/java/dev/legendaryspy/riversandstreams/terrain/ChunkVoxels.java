package dev.legendaryspy.riversandstreams.terrain;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.util.Util;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.ChunkTerrainBuilder;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.IntFunction;

/**
 * Real chunks for the lab: a window of {@code ProtoChunk}s taken through vanilla's own generation steps up to
 * and including the terrain step (noise biomes, biomes, then noise fill, aquifers, material rules and carvers),
 * with no level and no server. Structures are absent, so there is no structure terrain adaptation, and nothing
 * after the terrain step (features) runs.
 */
public final class ChunkVoxels {
    private ChunkVoxels() {}

    /** The window as core voxels. Reads outside the window return air. */
    public static VoxelVolume build(Headless world, int chunkX0, int chunkZ0, int chunksX, int chunksZ, boolean carvers) {
        return toVoxels(chunks(world, chunkX0, chunkZ0, chunksX, chunksZ, carvers), chunkX0, chunkZ0, chunksX, chunksZ);
    }

    /**
     * Generates the window, row-major. With {@code carvers} the terrain step is vanilla's public
     * {@code buildTerrain}. Without, it is the same sequence with no carving mask, which vanilla only offers
     * behind a debug flag.
     */
    public static ProtoChunk[] chunks(Headless world, int chunkX0, int chunkZ0, int chunksX, int chunksZ, boolean carvers) {
        var generator = world.generator();
        var randomState = world.randomState();
        ProtoChunk[] window = biomeChunks(world, chunkX0, chunkZ0, chunksX, chunksZ);
        StructureManager noStructures = carvers ? structureFreeManager(world) : null;
        Executor background = Util.backgroundExecutor().forName("buildTerrain");
        joinAll(window.length, i -> {
            ProtoChunk chunk = window[i];
            Set<Holder<Biome>> biomes = chunk.collectBiomesInPalette(new ObjectOpenHashSet<>());
            return carvers
                ? generator.buildTerrain(chunk, Blender.empty(), randomState, noStructures, null, biomes)
                : CompletableFuture.runAsync(() -> buildTerrain(world, chunk, biomes, null), background);
        });
        for (ProtoChunk chunk : window) chunk.setPersistedStatus(ChunkStatus.TERRAIN);
        return window;
    }

    /** The window taken through the two biome steps, with no blocks yet. Row-major. */
    static ProtoChunk[] biomeChunks(Headless world, int chunkX0, int chunkZ0, int chunksX, int chunksZ) {
        var generator = world.generator();
        var randomState = world.randomState();
        PalettedContainerFactory containers = PalettedContainerFactory.create(world.registries());

        // Biomes read noise biomes one quart past the chunk edge, so the window needs a one-chunk ring of them.
        int ringX = chunksX + 2, ringZ = chunksZ + 2;
        ProtoChunk[] ring = new ProtoChunk[ringX * ringZ];
        joinAll(ring.length, i -> {
            ChunkPos pos = new ChunkPos(chunkX0 - 1 + i % ringX, chunkZ0 - 1 + i / ringX);
            ring[i] = new ProtoChunk(pos, UpgradeData.EMPTY, world.heightAccessor(), containers, null);
            return generator.createNoiseBiomes(randomState, Blender.empty(), ring[i], containers);
        });
        NoiseBiomeResolver noiseBiomes = (qx, qy, qz) ->
            ring[(QuartPos.toSection(qz) - chunkZ0 + 1) * ringX + QuartPos.toSection(qx) - chunkX0 + 1]
                .getNoiseBiomeChunk().getNoiseBiome(qx, qy, qz);

        ProtoChunk[] window = new ProtoChunk[chunksX * chunksZ];
        for (int i = 0; i < window.length; i++) window[i] = ring[(i / chunksX + 1) * ringX + i % chunksX + 1];
        joinAll(window.length, i -> generator.createBiomes(noiseBiomes, randomState, window[i]));
        // The chunk scheduler normally advances the status; chunks refuse biome reads before BIOMES.
        for (ProtoChunk chunk : window) chunk.setPersistedStatus(ChunkStatus.BIOMES);
        return window;
    }

    /**
     * {@code NoiseBasedChunkGenerator.buildTerrain} without structures or blending, with the given carving mask
     * (null for none). Tests feed it vanilla's own mask to prove it matches the public method block for block.
     */
    static void buildTerrain(Headless world, ChunkAccess chunk, Set<Holder<Biome>> biomes, @Nullable CarvingMask mask) {
        NoiseGeneratorSettings settings = world.settings();
        ChunkPos pos = chunk.getPos();
        DensityVolume volume = new DensityVolume(16, settings.noiseSettings().height(), 16,
            pos.getMinBlockX(), settings.noiseSettings().minY(), pos.getMinBlockZ());
        ContextMap fields = ContextMap.builder().set(Beardifier.CONTEXT_KEY, Beardifier.EMPTY).build();
        try (NoiseChunk noiseChunk = new NoiseChunk(world.randomState(), volume, fields,
            settings.noiseRouter().finalDensity(), settings.aquifers().orElse(null), world.fluidPicker())) {
            new ChunkTerrainBuilder(world.randomState(), noiseChunk.cachingSamplers(), noiseChunk.volumeWithBlocks(),
                settings.materialRule().value(), chunk, biomes).fillChunk(chunk, noiseChunk, mask);
        }
    }

    /**
     * A structure manager over a level whose chunks hold no structure references. The terrain step only asks it
     * for the structure starts near a chunk, so a level that answers {@code getChunk} is enough.
     */
    private static StructureManager structureFreeManager(Headless world) {
        ProtoChunk empty = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, world.heightAccessor(),
            PalettedContainerFactory.create(world.registries()), null);
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("getChunk")) return empty;
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            throw new UnsupportedOperationException("headless level: " + method.getName());
        };
        LevelAccessor level = (LevelAccessor) Proxy.newProxyInstance(
            ChunkVoxels.class.getClassLoader(), new Class<?>[] {LevelAccessor.class}, handler);
        return new StructureManager(level, new WorldOptions(world.seed(), false, false), null);
    }

    private static void joinAll(int n, IntFunction<CompletableFuture<?>> start) {
        CompletableFuture<?>[] futures = new CompletableFuture<?>[n];
        for (int i = 0; i < n; i++) futures[i] = start.apply(i);
        CompletableFuture.allOf(futures).join();
    }

    public static VoxelVolume toVoxels(ChunkAccess[] chunks, int chunkX0, int chunkZ0, int chunksX, int chunksZ) {
        ChunkAccess first = chunks[0];
        int minY = first.getMinY(), sizeX = chunksX * 16, sizeZ = chunksZ * 16;
        VoxelVolume out = new VoxelVolume(chunkX0 * 16, chunkZ0 * 16, sizeX, sizeZ, minY, first.getHeight(), Block.AIR);
        byte[] blocks = out.raw();
        for (int c = 0; c < chunks.length; c++) {
            int ox = (c % chunksX) * 16, oz = (c / chunksX) * 16;
            LevelChunkSection[] sections = chunks[c].getSections();
            for (int s = 0; s < sections.length; s++) {
                LevelChunkSection section = sections[s];
                if (section.hasOnlyAir()) continue;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        int row = ((s * 16 + y) * sizeZ + oz + z) * sizeX + ox;
                        for (int x = 0; x < 16; x++) blocks[row + x] = BlockCodes.of(section.getBlockState(x, y, z));
                    }
                }
            }
        }
        return out;
    }
}
