package dev.legendaryspy.riversandstreams.core.fluid;

import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Axis-aligned block box in world coordinates. Minimum corner inclusive, maximum corner exclusive. */
public record Box(int x0, int y0, int z0, int x1, int y1, int z1) {
    public Box {
        if (x1 <= x0 || y1 <= y0 || z1 <= z0) throw new IllegalArgumentException("empty box");
    }

    public static Box of(VoxelVolume v) {
        return new Box(v.x0, v.minY, v.z0, v.x0 + v.sizeX, v.minY + v.sizeY, v.z0 + v.sizeZ);
    }

    public boolean contains(int x, int y, int z) {
        return x >= x0 && x < x1 && y >= y0 && y < y1 && z >= z0 && z < z1;
    }

    public int volume() { return Math.multiplyExact(Math.multiplyExact(x1 - x0, y1 - y0), z1 - z0); }
}
