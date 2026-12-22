package dev.legendaryspy.riversandstreams.core.world;

import java.util.Arrays;

/** Dense box of blocks, x/z in world coordinates, layout index = ((y - minY) * sizeZ + (z - z0)) * sizeX + (x - x0). */
public final class VoxelVolume implements BlockView {
    public final int x0, z0, sizeX, sizeZ, minY, sizeY;
    private final byte[] blocks;
    /** Out-of-bounds reads return this. */
    private final byte outside;

    public VoxelVolume(int x0, int z0, int sizeX, int sizeZ, int minY, int sizeY, byte outside) {
        this.x0 = x0; this.z0 = z0; this.sizeX = sizeX; this.sizeZ = sizeZ; this.minY = minY; this.sizeY = sizeY;
        this.outside = outside;
        this.blocks = new byte[Math.multiplyExact(Math.multiplyExact(sizeX, sizeZ), sizeY)];
    }

    private VoxelVolume(VoxelVolume o) {
        this.x0 = o.x0; this.z0 = o.z0; this.sizeX = o.sizeX; this.sizeZ = o.sizeZ; this.minY = o.minY; this.sizeY = o.sizeY;
        this.outside = o.outside;
        this.blocks = o.blocks.clone();
    }

    public VoxelVolume copy() { return new VoxelVolume(this); }

    @Override public int minY() { return minY; }
    @Override public int maxY() { return minY + sizeY; }

    public boolean contains(int x, int y, int z) {
        return x >= x0 && x < x0 + sizeX && z >= z0 && z < z0 + sizeZ && y >= minY && y < minY + sizeY;
    }

    public int index(int x, int y, int z) { return ((y - minY) * sizeZ + (z - z0)) * sizeX + (x - x0); }

    @Override public byte get(int x, int y, int z) { return contains(x, y, z) ? blocks[index(x, y, z)] : outside; }

    @Override public void set(int x, int y, int z, byte b) { if (contains(x, y, z)) blocks[index(x, y, z)] = b; }

    public byte[] raw() { return blocks; }

    public void fill(byte b) { Arrays.fill(blocks, b); }

    /** Highest y in the column holding a solid block, or minY - 1. */
    public int topSolid(int x, int z) {
        for (int y = minY + sizeY - 1; y >= minY; y--) if (Block.isSolid(get(x, y, z))) return y;
        return minY - 1;
    }
}
