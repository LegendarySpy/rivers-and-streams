package dev.legendaryspy.riversandstreams.terrain;

import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import dev.legendaryspy.riversandstreams.core.concurrent.Parallel;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Exact terrain from a noise based dimension, read before any chunk exists.
 *
 * <p>Heights come from contiguous step-1 volumes of 64 x height x 64 columns on the 64-block grid. Each tile does
 * what {@code NoiseChunk} does for a chunk (create the aquifer for the volume, sample final density over it, ask
 * the aquifer for every non-positive sample), with a single pass per column that also extracts the cap summary.
 * A tile is always computed whole, so a column's result does not depend on the rectangle that was asked for, the
 * thread count or the call order.
 *
 * <p>"Solid" is what generation places, not raw density: a block is solid when {@code Aquifer.computeSubstance}
 * returns {@code NoiseColumn.SOLID}, which is density > 0 plus the barrier stone the aquifer adds between fluid
 * bodies where density <= 0. "Terrain water" is a block for which it returns a state whose fluid is water.
 * Structure terrain adaptation (the beardifier) and old-chunk blending are not part of this read.
 */
public final class McTerrainSource implements TerrainSource {
    /** Edge of a height tile in columns. Larger tiles gain nothing and 64 keeps the buffer near 6 MB. */
    public static final int TILE = 64;
    private static final int CAP_DEPTH = 16;
    /** Spacing of the coarse height lattice. Vanilla river channels are at least 8 blocks wide. */
    private static final int COARSE_STEP = 8;

    /**
     * Aquifer layout, from {@code Aquifer.NoiseBasedAquifer}: fluid cells are 16 blocks wide, a column at x draws
     * from the two cells starting at (x - 5) >> 4, and a cell's center sits 0..9 blocks into the cell.
     */
    private static final int AQUIFER_OFFSET = -5, AQUIFER_CENTER_SPREAD = 9;
    /** Barrier stone needs a pressure gradient above -2, which ends 4.5 blocks above the higher fluid level. */
    private static final int BARRIER_REACH = 5;

    private final RandomState randomState;
    private final NoiseGeneratorSettings settings;
    private final Aquifer.FluidPicker fluidPicker;
    private final ExecutorService executor;
    private final int minY, height;
    private final DensityFunction coarseSurface;
    private final boolean skipAboveFluids;

    /** {@code fluidPicker} must be the generator's own: it is assumed never to place fluid at or above sea level. */
    public McTerrainSource(RandomState randomState, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluidPicker,
                           ExecutorService executor) {
        this(randomState, settings, fluidPicker, executor, true);
    }

    /** With {@code skipAboveFluids} off every non-positive sample goes through the aquifer, as in NoiseChunk. */
    McTerrainSource(RandomState randomState, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluidPicker,
                    ExecutorService executor, boolean skipAboveFluids) {
        this.skipAboveFluids = skipAboveFluids;
        this.randomState = randomState;
        this.settings = settings;
        this.fluidPicker = fluidPicker;
        this.executor = executor;
        this.minY = settings.noiseSettings().minY();
        this.height = settings.noiseSettings().height();
        // The aquifer's surface estimate is unsmoothed; the router's chunk surface level is the same function
        // interpolated over 16-block cells, which flattens river channels.
        this.coarseSurface = settings.aquifers().map(Aquifer.Config::surfaceLevel)
            .orElse(settings.noiseRouter().chunkSurfaceLevel());
    }

    @Override public int minY() { return minY; }
    @Override public int maxY() { return minY + height; }
    @Override public int seaLevel() { return settings.seaLevel(); }

    @Override
    public TerrainTile sample(int x0, int z0, int width, int depth) {
        TerrainTile out = new TerrainTile(x0, z0, width, depth);
        int tx0 = Math.floorDiv(x0, TILE), tz0 = Math.floorDiv(z0, TILE);
        int nx = Math.floorDiv(x0 + width - 1, TILE) - tx0 + 1, nz = Math.floorDiv(z0 + depth - 1, TILE) - tz0 + 1;
        // Tiles write disjoint columns of the output, so they need no coordination.
        Parallel.forEach(executor, nx * nz, i -> readTile((tx0 + i % nx) * TILE, (tz0 + i / nx) * TILE, out));
        return out;
    }

    @Override
    public TerrainTile sample(int x0, int z0, int width, int depth, AreaMask need) {
        TerrainTile out = new TerrainTile(x0, z0, width, depth);
        int tx0 = Math.floorDiv(x0, TILE), tz0 = Math.floorDiv(z0, TILE);
        int nx = Math.floorDiv(x0 + width - 1, TILE) - tx0 + 1, nz = Math.floorDiv(z0 + depth - 1, TILE) - tz0 + 1;
        int[] tiles = new int[nx * nz];
        int count = 0;
        for (int i = 0; i < nx * nz; i++) {
            int tx = (tx0 + i % nx) * TILE, tz = (tz0 + i / nx) * TILE;
            if (need.any(tx, tz, tx + TILE, tz + TILE)) tiles[count++] = i;
            else wall(out, tx, tz);
        }
        int[] chosen = tiles;
        Parallel.forEach(executor, count, k -> readTile((tx0 + chosen[k] % nx) * TILE, (tz0 + chosen[k] / nx) * TILE, out));
        return out;
    }

    /** Fills the part of a skipped tile inside {@code out} with dry walls at the top of the world. */
    private void wall(TerrainTile out, int tileX, int tileZ) {
        int xa = Math.max(tileX, out.x0), xb = Math.min(tileX + TILE, out.x0 + out.width);
        int za = Math.max(tileZ, out.z0), zb = Math.min(tileZ + TILE, out.z0 + out.depth);
        for (int z = za; z < zb; z++)
            for (int x = xa; x < xb; x++) {
                int i = out.index(x, z);
                out.top[i] = (short) (minY + height - 1);
                out.waterTop[i] = TerrainTile.NO_WATER;
                out.cap[i] = TerrainTile.CAP_THICKNESS_MASK;
            }
    }

    /** Computes the whole tile at (tileX, tileZ) and writes the columns that fall inside {@code out}. */
    private void readTile(int tileX, int tileZ, TerrainTile out) {
        DensityBufferPool pool = randomState.acquireDensityBufferPool();
        SamplerContext context = SamplerContext.builder().useBufferArena(pool).enableCaches().build();
        try {
            DensitySamplerSet samplers = randomState.samplersWithContext(context);
            DensityVolume volume = new DensityVolume(TILE, height, TILE, tileX, minY, tileZ);
            Aquifer.Config config = settings.aquifers().orElse(null);
            // Same order as NoiseChunk: aquifer first, then density.
            Aquifer aquifer = config == null ? Aquifer.createDisabled(fluidPicker) : config.create(samplers,
                randomState.getOrCreateRandomFactory(Identifier.withDefaultNamespace("aquifer")), volume, fluidPicker);
            int gridX0 = tileX + AQUIFER_OFFSET >> 4, gridZ0 = tileZ + AQUIFER_OFFSET >> 4;
            int[] range = {0, height};
            int[] ceilings = config == null || !skipAboveFluids ? null : airCeilings(samplers.get(config.surfaceLevel()), gridX0, gridZ0, range);
            {
                Band density = new Band(samplers.get(settings.noiseRouter().finalDensity()), volume, range[0], range[1]);
                int xa = Math.max(tileX, out.x0), xb = Math.min(tileX + TILE, out.x0 + out.width);
                int za = Math.max(tileZ, out.z0), zb = Math.min(tileZ + TILE, out.z0 + out.depth);
                for (int x = xa; x < xb; x++) {
                    for (int z = za; z < zb; z++) {
                        int ceiling = ceilings == null ? height
                            : ceilings[((z + AQUIFER_OFFSET >> 4) - gridZ0) * CEILING_CELLS + (x + AQUIFER_OFFSET >> 4) - gridX0] - minY;
                        readColumn(density, volume.indexUnchecked(x - tileX, 0, z - tileZ), aquifer, ceiling, x, z, out);
                    }
                }
            }
        } finally {
            context.clearCaches();
            randomState.releaseDensityBufferPool(pool);
        }
    }

    /** Aquifer cell pairs a tile's columns can fall in, per axis. */
    private static final int CEILING_CELLS = (TILE + 15 >> 4) + 1;

    /**
     * For each 2 x 2 group of aquifer cells, the y from which a block with non-positive density is air without
     * asking the aquifer. Most of the air above the ground is above it, which roughly halves the cost of a tile.
     *
     * <p>Why it is exact: every fluid level the aquifer can assign to a cell is at most the sea level or the
     * surface level sampled at the cell's center, so above the highest of those over the four cells a column
     * draws from there is no fluid; and barrier stone needs a pressure gradient above -2, which stops 4.5 blocks
     * above the higher of two fluid levels. The surface levels are read with the volume the aquifer itself
     * samples and caches at construction, so they are the values it uses. V1 checks the result against vanilla.
     */
    private int[] airCeilings(DensitySampler.Bound surfaceLevel, int gridX0, int gridZ0, int[] range) {
        int quarts = (CEILING_CELLS << 4) + AQUIFER_CENTER_SPREAD + 4 >> 2, span = 16 + AQUIFER_CENTER_SPREAD + 4 >> 2;
        DensityVolume volume = new DensityVolume(quarts, 1, quarts, gridX0 << 4, 0, gridZ0 << 4, 4, 1, 4);
        int[] ceilings = new int[CEILING_CELLS * CEILING_CELLS];
        float lowest = Float.MAX_VALUE, highest = settings.seaLevel();
        try (ScopedDensityBuffer buffer = surfaceLevel.sampleVolume(volume)) {
            float[] surface = buffer.asArrayUnsafe();
            for (int k = 0; k < quarts * quarts; k++) { lowest = Math.min(lowest, surface[k]); highest = Math.max(highest, surface[k]); }
            for (int gz = 0; gz < CEILING_CELLS; gz++) {
                for (int gx = 0; gx < CEILING_CELLS; gx++) {
                    float max = settings.seaLevel();
                    for (int qx = gx * 4; qx < gx * 4 + span; qx++) {
                        for (int qz = gz * 4; qz < gz * 4 + span; qz++) max = Math.max(max, surface[qx * quarts + qz]);
                    }
                    ceilings[gz * CEILING_CELLS + gx] = (int) Math.floor(max) + BARRIER_REACH;
                }
            }
        }
        range[0] = (int) Math.floor(lowest) - minY - 2 * CAP_DEPTH;
        range[1] = (int) Math.ceil(highest) - minY + BARRIER_REACH + BAND_MARGIN;
        return ceilings;
    }

    /**
     * Air read above the estimated surface, the step heights are read in (a whole number of noise cells), and the open
     * air above the highest ground that ends the search for overhangs.
     */
    private static final int BAND_MARGIN = 16, BAND_STEP = 16, CLEAR = 48;
    private static final ThreadLocal<float[]> COLUMNS = new ThreadLocal<>();

    /**
     * The densities of a tile, read only around the surface: a full tile is 384 high and the ground needs a tenth of it.
     * Reaches further down when a column asks, and further up while the highest layers hold any ground.
     */
    private final class Band {
        private final DensitySampler.Bound sampler;
        private final DensityVolume tile;
        private final float[] value;
        private int lo, hi;

        Band(DensitySampler.Bound sampler, DensityVolume tile, int from, int to) {
            this.sampler = sampler;
            this.tile = tile;
            float[] v = COLUMNS.get();
            if (v == null || v.length < TILE * TILE * height) COLUMNS.set(v = new float[TILE * TILE * height]);
            value = v;
            lo = Math.clamp(Math.floorDiv(from, BAND_STEP) * BAND_STEP, 0, height - BAND_STEP);
            hi = Math.clamp(Math.ceilDiv(to, BAND_STEP) * BAND_STEP, lo + BAND_STEP, height);
            int top = read(lo, hi);
            while (hi < height && hi - top < CLEAR) {
                int next = Math.min(height, Math.ceilDiv(top + CLEAR, BAND_STEP) * BAND_STEP);
                top = Math.max(top, read(hi, next));
                hi = next;
            }
        }

        float at(int i) {
            int y = i % height;
            if (y < lo) { int next = Math.max(0, Math.min(y + 1, lo) - 4 * BAND_STEP); next -= next % BAND_STEP; read(next, lo); lo = next; }
            return value[i];
        }

        /** Reads the layers from {@code from} up to {@code to}. Returns the height above the highest ground in them. */
        private int read(int from, int to) {
            int rows = to - from, top = 0;
            DensityVolume part = new DensityVolume(TILE, rows, TILE, tile.minBlockX(), minY + from, tile.minBlockZ());
            try (ScopedDensityBuffer buffer = sampler.sampleVolume(part)) {
                float[] d = buffer.asArrayUnsafe();
                for (int x = 0; x < TILE; x++)
                    for (int z = 0; z < TILE; z++) {
                        int a = part.indexUnchecked(x, 0, z);
                        System.arraycopy(d, a, value, tile.indexUnchecked(x, 0, z) + from, rows);
                        for (int y = rows - 1; y >= top; y--) if (d[a + y] > 0) { top = y + 1; break; }
                    }
            }
            return top == 0 ? 0 : from + top;
        }
    }

    /** {@code ceiling} is an index into the column: at or above it, non-positive density is air. */
    private void readColumn(Band density, int base, Aquifer aquifer, int ceiling, int x, int z, TerrainTile out) {
        int i = out.index(x, z), flags = 0, y = density.hi - 1;
        boolean fluidSeen = false;
        for (; y >= 0; y--) {
            float d = density.at(base + y);
            if (d > 0f) break;
            if (y >= ceiling) continue;
            BlockState block = aquifer.computeSubstance(x, minY + y, z, d);
            if (block == NoiseColumn.SOLID) break;
            if (block != NoiseColumn.AIR && !fluidSeen) {
                fluidSeen = true;
                if (isWater(block)) out.waterTop[i] = (short) (minY + y);
                else flags |= TerrainTile.CAP_LAVA;
            }
        }
        out.top[i] = (short) (minY + y);

        int thickness = 0;
        while (y >= 0 && thickness < CAP_DEPTH && isSolid(density, base, aquifer, ceiling, x, y, z)) { thickness++; y--; }
        for (int k = 0; k < CAP_DEPTH && y >= 0; k++, y--) {
            if (!isSolid(density, base, aquifer, ceiling, x, y, z)) { flags |= TerrainTile.CAP_GAP_BELOW; break; }
        }
        out.cap[i] = (byte) (thickness | flags);
    }

    @SuppressWarnings("deprecation") // the tag is how vanilla itself still classifies fluids
    static boolean isWater(BlockState block) { return block.getFluidState().is(FluidTags.WATER); }

    private boolean isSolid(Band density, int base, Aquifer aquifer, int ceiling, int x, int y, int z) {
        float d = density.at(base + y);
        return d > 0f || y < ceiling && aquifer.computeSubstance(x, minY + y, z, d) == NoiseColumn.SOLID;
    }

    @Override
    public ClimateGrid climate(int qx0, int qz0, int width, int depth, int strideQuarts) {
        float[] temperature = new float[width * depth], vegetation = new float[width * depth], continents = new float[width * depth];
        int step = strideQuarts << 2;
        DensityVolume volume = new DensityVolume(width, 1, depth, qx0 << 2, 0, qz0 << 2, step, 1, step);
        withSamplers(samplers -> {
            sampleFlat(samplers.get(settings.noiseRouter().temperature()), volume, temperature);
            sampleFlat(samplers.get(settings.noiseRouter().vegetation()), volume, vegetation);
            sampleFlat(samplers.get(settings.noiseRouter().continents()), volume, continents);
        });
        return new ClimateGrid(qx0, qz0, width, depth, strideQuarts, temperature, vegetation, continents);
    }

    /** Samples a sizeY = 1 volume into a row-major array (volume buffers are x-major). */
    private static void sampleFlat(DensitySampler.Bound sampler, DensityVolume volume, float[] rowMajor) {
        try (ScopedDensityBuffer buffer = sampler.sampleVolume(volume)) {
            float[] v = buffer.asArrayUnsafe();
            int w = volume.sizeX(), d = volume.sizeZ();
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) rowMajor[z * w + x] = v[x * d + z];
        }
    }

    /**
     * Minimum, over a lattice inside each cell, of the dimension's own surface estimate: the aquifer's surface
     * level function, which is the terrain shape without 3D noise, caves or jaggedness, cut at a threshold that
     * keeps it below the real surface. Each cell is sampled as its own volume, so its value depends on the cell
     * alone and not on the rectangle asked for.
     */
    @Override
    public short[] coarseHeights(int cx0, int cz0, int width, int depth, int cell) {
        short[] out = new short[width * depth];
        int step = cell % COARSE_STEP == 0 ? COARSE_STEP : 1, n = cell / step;
        withSamplers(samplers -> {
            DensitySampler.Bound surface = samplers.get(coarseSurface);
            for (int j = 0; j < depth; j++) {
                for (int i = 0; i < width; i++) {
                    DensityVolume volume = new DensityVolume(n, 1, n, (cx0 + i) * cell, 0, (cz0 + j) * cell, step, 1, step);
                    try (ScopedDensityBuffer buffer = surface.sampleVolume(volume)) {
                        float[] v = buffer.asArrayUnsafe();
                        float min = v[0];
                        for (int k = 1; k < n * n; k++) min = Math.min(min, v[k]);
                        out[j * width + i] = (short) Math.floor(min);
                    }
                }
            }
        });
        return out;
    }

    /** Runs the body with a cached sampler set backed by its own buffer pool. */
    private void withSamplers(Consumer<DensitySamplerSet> body) {
        DensityBufferPool pool = randomState.acquireDensityBufferPool();
        SamplerContext context = SamplerContext.builder().useBufferArena(pool).enableCaches().build();
        try {
            body.accept(randomState.samplersWithContext(context));
        } finally {
            context.clearCaches();
            randomState.releaseDensityBufferPool(pool);
        }
    }
}
