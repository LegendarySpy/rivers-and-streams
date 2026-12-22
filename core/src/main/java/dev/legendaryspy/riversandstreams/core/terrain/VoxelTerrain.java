package dev.legendaryspy.riversandstreams.core.terrain;

import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Derives the planner's terrain summary from a voxel volume (synthetic cases, recorded windows). */
public final class VoxelTerrain {
    private VoxelTerrain() {}

    public static TerrainTile tile(VoxelVolume v) {
        TerrainTile t = new TerrainTile(v.x0, v.z0, v.sizeX, v.sizeZ);
        for (int z = v.z0; z < v.z0 + v.sizeZ; z++)
            for (int x = v.x0; x < v.x0 + v.sizeX; x++) {
                int i = t.index(x, z);
                int top = v.minY - 1, water = TerrainTile.NO_WATER;
                for (int y = v.maxY() - 1; y >= v.minY; y--) {
                    byte b = v.get(x, y, z);
                    if (Block.isWater(b) && water == TerrainTile.NO_WATER) water = y;
                    if (Block.isSolid(b)) { top = y; break; }
                }
                t.top[i] = (short) top;
                t.waterTop[i] = (short) water;
                t.cap[i] = summary(v, x, z, top);
            }
        return t;
    }

    /** cap thickness (solid run from the top, max 16) and whether air follows within 16 blocks below the run. */
    public static byte summary(VoxelVolume v, int x, int z, int top) {
        if (top < v.minY) return 0;
        int thick = 0, y = top;
        while (y >= v.minY && Block.isSolid(v.get(x, y, z)) && thick < 16) { thick++; y--; }
        boolean gap = false;
        if (thick < 16) {
            for (int k = 0; k < 16 && y - k >= v.minY; k++)
                if (!Block.isSolid(v.get(x, y - k, z))) { gap = true; break; }
        }
        return (byte) (thick | (gap ? TerrainTile.CAP_GAP_BELOW : 0));
    }
}
