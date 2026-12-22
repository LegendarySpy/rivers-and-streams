package dev.legendaryspy.riversandstreams.core.terrain;

/**
 * Where the planner reads terrain. Implementations: exact vanilla or datapack terrain (terrain-mc), synthetic
 * heightfields (lab), recorded caches. Every method is a pure function of its arguments and the world seed, and
 * is safe to call from several threads.
 */
public interface TerrainSource {
    int minY();

    /** Exclusive upper bound of the build height. */
    int maxY();

    int seaLevel();

    /** Exact heights, terrain water and the cap summary for the rectangle. */
    TerrainTile sample(int x0, int z0, int width, int depth);

    /** Answers whether any column of a rectangle [x0, x1) x [z0, z1) is needed. */
    @FunctionalInterface
    interface AreaMask { boolean any(int x0, int z0, int x1, int z1); }

    /**
     * Like {@link #sample(int, int, int, int)}, but a source that works in tiles may skip tiles where {@code need}
     * says no column is needed. Skipped columns read as dry walls at the top of the world, which no planner step
     * looks at: it only reads columns its mask asked for. The default samples everything.
     */
    default TerrainTile sample(int x0, int z0, int width, int depth, AreaMask need) {
        return sample(x0, z0, width, depth);
    }

    /** Climate sampled every {@code strideQuarts} quarts from quart (qx0, qz0), width x depth samples. */
    ClimateGrid climate(int qx0, int qz0, int width, int depth, int strideQuarts);

    /**
     * Deterministic, cheap, low-biased ground height for coarse planning: one value per cell of size
     * {@code cell} blocks, cells starting at (cx0 * cell, cz0 * cell). Need not equal exact terrain, but must be a
     * pure function of (seed, cell) and should not sit above the real valley floors in the cell. Row-major.
     */
    short[] coarseHeights(int cx0, int cz0, int width, int depth, int cell);
}
