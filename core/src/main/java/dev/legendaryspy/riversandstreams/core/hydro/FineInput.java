package dev.legendaryspy.riversandstreams.core.hydro;

import java.util.List;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * Everything the fine level of one region needs, with no Minecraft types.
 *
 * @param terrain   exact terrain over the window (region bounding box plus halo)
 * @param wetness   wetness per window cell, in [wDry, 1]
 * @param dryness   evaporation factor per window cell, in [0, 1]
 * @param owned     cells that belong to this region; only these emit water and contribute discharge
 * @param edgeFloor flood seed level for window-edge cells (coarse filled height), or {@link Flood#NOT_SEED}
 * @param pins      pins on this region's border, in both directions
 * @param regionId  this region's id (to tell outlet pins from inflow pins)
 */
public record FineInput(Window window, TerrainTile terrain, float[] wetness, float[] dryness, boolean[] owned,
                        int[] edgeFloor, List<Pin> pins, long regionId, int seaLevel, int minY, int maxY, ToSea toSea) {
    /** Rough distance in blocks to the open sea, 0 in it and infinite when there is none near. The same for every region. */
    @FunctionalInterface
    public interface ToSea {
        ToSea NONE = (x, z) -> Float.POSITIVE_INFINITY;

        float at(int x, int z);
    }
}
