package dev.legendaryspy.riversandstreams.core.world;

/**
 * Read and write access to blocks in world coordinates. The mod implements it over the world generation region,
 * the lab over an in-memory {@link VoxelVolume}.
 */
public interface BlockView {
    int minY();

    /** Exclusive upper bound. */
    int maxY();

    byte get(int x, int y, int z);

    void set(int x, int y, int z, byte block);
}
