package dev.legendaryspy.riversandstreams.lab.world;

import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * What the lab needs from a world: the planner's terrain source and the real blocks of a chunk-aligned box. Closing
 * releases its worker threads, if any.
 */
public interface World extends AutoCloseable {
    TerrainSource terrain();

    /** Blocks of chunks [chunkX0, chunkX0 + chunksX) x [chunkZ0, chunkZ0 + chunksZ), full build height. */
    VoxelVolume voxels(int chunkX0, int chunkZ0, int chunksX, int chunksZ);

    @Override default void close() {}
}
