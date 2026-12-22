package dev.legendaryspy.riversandstreams.terrain;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * One seed's overworld for tools that should not see Minecraft types: the planner's terrain source and real chunk
 * blocks (vanilla terrain step with carvers, no structures or features).
 */
public final class McWorld implements AutoCloseable {
    private final Headless world;
    private final ExecutorService executor;
    private final McTerrainSource terrain;

    private McWorld(long seed, int threads) {
        this.world = Headless.overworld(seed);
        this.executor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "terrain");
            t.setDaemon(true);
            return t;
        });
        this.terrain = world.terrainSource(executor);
    }

    public static McWorld overworld(long seed, int threads) { return new McWorld(seed, threads); }

    public TerrainSource terrain() { return terrain; }

    public VoxelVolume voxels(int chunkX0, int chunkZ0, int chunksX, int chunksZ) {
        return ChunkVoxels.build(world, chunkX0, chunkZ0, chunksX, chunksZ, true);
    }

    @Override public void close() { executor.shutdownNow(); }
}
