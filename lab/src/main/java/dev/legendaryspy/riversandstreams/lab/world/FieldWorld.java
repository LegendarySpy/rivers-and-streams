package dev.legendaryspy.riversandstreams.lab.world;

import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;
import dev.legendaryspy.riversandstreams.lab.source.FieldSource;

/** The synthetic infinite world. */
public record FieldWorld(FieldSource source) implements World {
    public FieldWorld(long seed) { this(new FieldSource(seed)); }

    @Override public TerrainSource terrain() { return source; }

    @Override
    public VoxelVolume voxels(int chunkX0, int chunkZ0, int chunksX, int chunksZ) {
        return source.voxels(chunkX0 * 16, chunkZ0 * 16, chunksX * 16, chunksZ * 16, FieldSource.MIN_Y, FieldSource.MAX_Y);
    }
}
