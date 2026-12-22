package dev.legendaryspy.riversandstreams.lab.world;

import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;
import dev.legendaryspy.riversandstreams.terrain.McWorld;

/** Exact vanilla terrain and real chunk blocks through terrain-mc. */
public record MinecraftWorld(McWorld world) implements World {
    public MinecraftWorld(long seed) { this(McWorld.overworld(seed, Math.max(1, Runtime.getRuntime().availableProcessors() - 2))); }

    @Override public TerrainSource terrain() { return world.terrain(); }

    @Override
    public VoxelVolume voxels(int chunkX0, int chunkZ0, int chunksX, int chunksZ) {
        return world.voxels(chunkX0, chunkZ0, chunksX, chunksZ);
    }

    @Override public void close() { world.close(); }
}
