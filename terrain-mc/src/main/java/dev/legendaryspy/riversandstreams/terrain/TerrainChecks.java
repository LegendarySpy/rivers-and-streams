package dev.legendaryspy.riversandstreams.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Planner heights against what generation produces, on random 64 x 64 tiles. Tile origins
 * are chunk aligned but not tile aligned, so every read is stitched from up to four height tiles.
 */
public final class TerrainChecks {
    private TerrainChecks() {}

    public static final long[] FIXTURE_SEEDS = {42L, 12345L, 987654321L};
    private static final int TILE = 64, CHUNKS = TILE / 16;

    /**
     * V1. The gate has two levels of ground truth.
     * <ul>
     * <li>Noise level: vanilla's own {@code NoiseChunk} over each 16 x H x 16 chunk volume, the object the
     *     terrain step fills chunks from. Height, terrain water and cap summary must all match.</li>
     * <li>Block level: real {@code ProtoChunk}s after the terrain step with carvers off. A column may differ
     *     only where vanilla changes the column after the noise: surface extensions (eroded badlands pillars,
     *     frozen ocean icebergs) and material rules that turn the top solid block into water (swamps). Those
     *     are counted; anything else is a mismatch.</li>
     * </ul>
     */
    public record V1(long seed, int columns, int heightMismatches, int waterMismatches, int capMismatches,
                     int blockMismatches, int surfaceExtensionColumns, int ruleWaterColumns) {
        public boolean pass() {
            return heightMismatches == 0 && waterMismatches == 0 && capMismatches == 0 && blockMismatches == 0;
        }
    }

    /**
     * V2, informational, against the noise level ground truth: the per-column probe ({@code getBaseColumn}), and
     * the highest y with final density > 0, which ignores the barrier stone the aquifer adds.
     */
    public record V2(long seed, int columns, int probeWrong, int probeMaxError, int rawDensityWrong, int rawDensityMaxError) {}

    public static V1 v1(long seed, int tiles) {
        Headless world = Headless.overworld(seed);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            McTerrainSource source = world.terrainSource(executor);
            int height = 0, water = 0, cap = 0, block = 0, extension = 0, ruleWater = 0;
            Random random = new Random(seed ^ 0x5EEDL);
            for (int t = 0; t < tiles; t++) {
                int cx0 = random.nextInt(-6000, 6000), cz0 = random.nextInt(-6000, 6000);
                TerrainTile planned = source.sample(cx0 * 16, cz0 * 16, TILE, TILE);

                TerrainTile noise = noiseTruth(world, cx0, cz0);
                for (int i = 0; i < TILE * TILE; i++) {
                    if (planned.top[i] != noise.top[i]) height++;
                    if (planned.waterTop[i] != noise.waterTop[i]) water++;
                    if (planned.cap[i] != noise.cap[i]) cap++;
                }

                ProtoChunk[] chunks = ChunkVoxels.chunks(world, cx0, cz0, CHUNKS, CHUNKS, false);
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int i = 0; i < TILE * TILE; i++) {
                    int lx = i % TILE, lz = i / TILE;
                    ProtoChunk chunk = chunks[(lz >> 4) * CHUNKS + (lx >> 4)];
                    int x = planned.x0 + lx, z = planned.z0 + lz, topSolid = chunk.getMinY() - 1, topBlock = topSolid;
                    boolean waterOnTop = false;
                    for (int y = chunk.getMaxY(); y >= chunk.getMinY(); y--) {
                        BlockState state = chunk.getBlockState(pos.set(x, y, z));
                        if (state.isAir()) continue;
                        if (topBlock < chunk.getMinY()) { topBlock = y; waterOnTop = McTerrainSource.isWater(state); }
                        if (state.getFluidState().isEmpty()) { topSolid = y; break; }
                    }
                    int realWater = waterOnTop ? topBlock : TerrainTile.NO_WATER;
                    if (topSolid == planned.top[i] && realWater == planned.waterTop[i]) continue;
                    Holder<Biome> biome = chunk.getBiome(x, Math.max(planned.top[i], planned.waterTop[i]) + 1, z);
                    if (biome.is(Biomes.ERODED_BADLANDS) || biome.is(Biomes.FROZEN_OCEAN) || biome.is(Biomes.DEEP_FROZEN_OCEAN)) {
                        extension++;
                    } else if (topSolid == planned.top[i] - 1 && McTerrainSource.isWater(chunk.getBlockState(pos.set(x, planned.top[i], z)))) {
                        ruleWater++;
                    } else {
                        block++;
                    }
                }
            }
            return new V1(seed, tiles * TILE * TILE, height, water, cap, block, extension, ruleWater);
        } finally {
            executor.shutdown();
        }
    }

    public static V2 v2(long seed, int tiles) {
        Headless world = Headless.overworld(seed);
        Random random = new Random(seed ^ 0x5EEDL);
        AtomicInteger wrong = new AtomicInteger(), maxError = new AtomicInteger();
        int rawWrong = 0, rawMaxError = 0;
        for (int t = 0; t < tiles; t++) {
            int cx0 = random.nextInt(-6000, 6000), cz0 = random.nextInt(-6000, 6000);
            TerrainTile noise = noiseTruth(world, cx0, cz0);
            IntStream.range(0, TILE * TILE).parallel().forEach(i -> {
                int probe = world.generator()
                    .getBaseColumn(noise.x0 + i % TILE, noise.z0 + i / TILE, world.heightAccessor(), world.randomState())
                    .findTopSolidBlockY();
                if (probe != noise.top[i]) {
                    wrong.incrementAndGet();
                    maxError.accumulateAndGet(Math.abs(probe - noise.top[i]), Math::max);
                }
            });
            short[] raw = rawDensityTops(world, cx0, cz0);
            for (int i = 0; i < TILE * TILE; i++) {
                if (raw[i] != noise.top[i]) { rawWrong++; rawMaxError = Math.max(rawMaxError, Math.abs(raw[i] - noise.top[i])); }
            }
        }
        return new V2(seed, tiles * TILE * TILE, wrong.get(), maxError.get(), rawWrong, rawMaxError);
    }

    private static short[] rawDensityTops(Headless world, int chunkX0, int chunkZ0) {
        NoiseGeneratorSettings settings = world.settings();
        int minY = settings.noiseSettings().minY(), height = settings.noiseSettings().height();
        short[] tops = new short[TILE * TILE];
        var randomState = world.randomState();
        DensityBufferPool pool = randomState.acquireDensityBufferPool();
        SamplerContext context = SamplerContext.builder().useBufferArena(pool).enableCaches().build();
        try {
            for (int c = 0; c < CHUNKS * CHUNKS; c++) {
                int ox = (c % CHUNKS) * 16, oz = (c / CHUNKS) * 16;
                DensityVolume volume = new DensityVolume(16, height, 16, chunkX0 * 16 + ox, minY, chunkZ0 * 16 + oz);
                try (ScopedDensityBuffer buffer = randomState.samplersWithContext(context)
                    .get(settings.noiseRouter().finalDensity()).sampleVolume(volume)) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int base = volume.indexUnchecked(x, 0, z), y = height - 1;
                            while (y >= 0 && !(buffer.get(base + y) > 0f)) y--;
                            tops[(oz + z) * TILE + ox + x] = (short) (minY + y);
                        }
                    }
                }
            }
        } finally {
            context.clearCaches();
            randomState.releaseDensityBufferPool(pool);
        }
        return tops;
    }

    /** The tile as vanilla's NoiseChunk sees it, one 16 x H x 16 chunk volume at a time. */
    static TerrainTile noiseTruth(Headless world, int chunkX0, int chunkZ0) {
        NoiseGeneratorSettings settings = world.settings();
        int minY = settings.noiseSettings().minY(), height = settings.noiseSettings().height();
        TerrainTile truth = new TerrainTile(chunkX0 * 16, chunkZ0 * 16, TILE, TILE);
        for (int c = 0; c < CHUNKS * CHUNKS; c++) {
            int bx = truth.x0 + (c % CHUNKS) * 16, bz = truth.z0 + (c / CHUNKS) * 16;
            try (NoiseChunk chunk = new NoiseChunk(world.randomState(), new DensityVolume(16, height, 16, bx, minY, bz),
                ContextMap.EMPTY, settings.noiseRouter().finalDensity(), settings.aquifers().orElse(null), world.fluidPicker())) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        NoiseColumn column = chunk.prepareColumn(x, z);
                        int i = truth.index(bx + x, bz + z), top = column.findTopSolidBlockY(), flags = 0;
                        truth.top[i] = (short) top;
                        if (column.topBlockY() > top) {
                            if (McTerrainSource.isWater(column.getBlock(column.topBlockY()))) truth.waterTop[i] = (short) column.topBlockY();
                            else flags |= TerrainTile.CAP_LAVA;
                        }
                        int y = top, thickness = 0;
                        while (y >= minY && thickness < 16 && column.isSolid(y)) { thickness++; y--; }
                        for (int k = 0; k < 16 && y >= minY; k++, y--) {
                            if (!column.isSolid(y)) { flags |= TerrainTile.CAP_GAP_BELOW; break; }
                        }
                        truth.cap[i] = (byte) (thickness | flags);
                    }
                }
            }
        }
        return truth;
    }

    /** Runs V1 and V2 on the fixture seeds. Usage: TerrainChecks [tilesPerSeed]. Exits 1 when V1 fails. */
    public static void main(String[] args) {
        int tiles = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        boolean pass = true;
        for (long seed : FIXTURE_SEEDS) {
            V1 v1 = v1(seed, tiles);
            V2 v2 = v2(seed, tiles);
            pass &= v1.pass();
            System.out.println(v1);
            System.out.println(v2);
        }
        System.out.println(pass ? "V1 PASS" : "V1 FAIL");
        System.exit(pass ? 0 : 1);
    }
}
