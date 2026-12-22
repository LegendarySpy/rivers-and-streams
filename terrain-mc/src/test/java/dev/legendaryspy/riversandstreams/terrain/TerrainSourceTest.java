package dev.legendaryspy.riversandstreams.terrain;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.junit.jupiter.api.Test;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainSourceTest {
    private static final long SEED = 987654321L;

    @Test
    void v1ExactTerrainOnFixtureSeeds() {
        for (long seed : TerrainChecks.FIXTURE_SEEDS) {
            TerrainChecks.V1 result = TerrainChecks.v1(seed, 4);
            assertTrue(result.pass(), result.toString());
        }
    }

    @Test
    void v2ProbeRuns() {
        TerrainChecks.V2 result = TerrainChecks.v2(SEED, 1);
        assertEquals(64 * 64, result.columns());
    }

    @Test
    void sampleIsIndependentOfThreadsAndRectangle() {
        Headless world = Headless.overworld(SEED);
        ExecutorService one = Executors.newSingleThreadExecutor(), eight = Executors.newFixedThreadPool(8);
        try {
            TerrainTile whole = world.terrainSource(eight).sample(-37, 1001, 200, 150);
            TerrainTile serial = world.terrainSource(one).sample(-37, 1001, 200, 150);
            assertTilesEqual(whole, serial);

            TerrainTile pieces = new TerrainTile(-37, 1001, 200, 150);
            McTerrainSource source = world.terrainSource(eight);
            pieces.copyFrom(source.sample(63, 1001, 100, 150));
            pieces.copyFrom(source.sample(-37, 1090, 100, 61));
            pieces.copyFrom(source.sample(-37, 1001, 100, 89));
            assertTilesEqual(whole, pieces);
        } finally {
            one.shutdown();
            eight.shutdown();
        }
    }

    /** The air ceiling shortcut gives the same tiles as sending every non-positive sample through the aquifer. */
    @Test
    void skippingAboveFluidsChangesNothing() {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            java.util.Random random = new java.util.Random(7);
            for (long seed : TerrainChecks.FIXTURE_SEEDS) {
                Headless world = Headless.overworld(seed);
                McTerrainSource full = new McTerrainSource(world.randomState(), world.settings(), world.fluidPicker(), executor, false);
                for (int r = 0; r < 3; r++) {
                    int x0 = random.nextInt(-200_000, 200_000), z0 = random.nextInt(-200_000, 200_000);
                    assertTilesEqual(full.sample(x0, z0, 384, 384), world.terrainSource(executor).sample(x0, z0, 384, 384));
                }
            }
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void coarseHeightsAndClimateDependOnlyOnPosition() {
        Headless world = Headless.overworld(SEED);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            McTerrainSource source = world.terrainSource(executor);
            short[] all = source.coarseHeights(-8, -8, 16, 16, 32);
            short[] part = source.coarseHeights(-3, 2, 5, 4, 32);
            for (int j = 0; j < 4; j++) for (int i = 0; i < 5; i++) assertEquals(all[(j + 10) * 16 + i + 5], part[j * 5 + i]);

            ClimateGrid fine = source.climate(-64, 40, 64, 64, 1);
            ClimateGrid strided = source.climate(-64, 40, 8, 8, 8);
            for (int j = 0; j < 8; j++) {
                for (int i = 0; i < 8; i++) {
                    assertEquals(fine.temperature()[fine.index(i * 8, j * 8)], strided.temperature()[strided.index(i, j)]);
                    assertEquals(fine.vegetation()[fine.index(i * 8, j * 8)], strided.vegetation()[strided.index(i, j)]);
                }
            }
        } finally {
            executor.shutdown();
        }
    }

    /** The uncarved voxel window has the same top solid and water as the planner's tile. */
    @Test
    void voxelsAgreeWithPlannerHeights() {
        Headless world = Headless.overworld(SEED);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            VoxelVolume voxels = ChunkVoxels.build(world, 10, -20, 3, 3, false);
            TerrainTile tile = world.terrainSource(executor).sample(160, -320, 48, 48);
            for (int z = tile.z0; z < tile.z0 + 48; z++) {
                for (int x = tile.x0; x < tile.x0 + 48; x++) {
                    int i = tile.index(x, z);
                    assertEquals(tile.top[i], voxels.topSolid(x, z));
                    if (tile.waterTop[i] != TerrainTile.NO_WATER) {
                        assertEquals(Block.SOURCE, voxels.get(x, tile.waterTop[i], z));
                        assertEquals(Block.AIR, voxels.get(x, tile.waterTop[i] + 1, z));
                    }
                }
            }
        } finally {
            executor.shutdown();
        }
    }

    /**
     * ChunkVoxels' own terrain step, fed vanilla's carving mask, equals vanilla's public buildTerrain. This is
     * what makes the carver-free variant a valid ground truth.
     */
    @Test
    void ownTerrainStepMatchesVanilla() throws Exception {
        Headless world = Headless.overworld(SEED);
        ProtoChunk[] vanilla = ChunkVoxels.chunks(world, 4, 7, 2, 2, true);

        Method maskMethod = NoiseBasedChunkGenerator.class.getDeclaredMethod("generateCarvingMask", ChunkAccess.class,
            Blender.class, RandomState.class, net.minecraft.server.level.WorldGenRegion.class, NoiseBiomeResolver.class,
            LevelHeightAccessor.class, VerticalAnchor.Context.class);
        maskMethod.setAccessible(true);
        NoiseBiomeResolver biomes = world.generator().getBiomeSource()
            .createResolver(world.randomState().createClimateSampler(SamplerContext.EMPTY_UNCACHED));
        boolean anyCarved = false;
        for (int c = 0; c < vanilla.length; c++) {
            ProtoChunk target = ChunkVoxels.biomeChunks(world, vanilla[c].getPos().x(), vanilla[c].getPos().z(), 1, 1)[0];
            CarvingMask mask = (CarvingMask) maskMethod.invoke(world.generator(), target, Blender.empty(), world.randomState(),
                null, biomes, world.heightAccessor(), world.randomState().verticalAnchors());
            anyCarved |= mask != null;
            ChunkVoxels.buildTerrain(world, target, target.collectBiomesInPalette(new ObjectOpenHashSet<>()), mask);
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int y = target.getMinY(); y <= target.getMaxY(); y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        pos.set(target.getPos().getMinBlockX() + x, y, target.getPos().getMinBlockZ() + z);
                        assertEquals(vanilla[c].getBlockState(pos), target.getBlockState(pos), pos.toString());
                    }
                }
            }
        }
        assertTrue(anyCarved, "window has no carved chunk, pick another");
    }

    private static void assertTilesEqual(TerrainTile a, TerrainTile b) {
        assertArrayEquals(a.top, b.top);
        assertArrayEquals(a.waterTop, b.waterTop);
        assertArrayEquals(a.cap, b.cap);
    }
}
