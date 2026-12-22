package dev.legendaryspy.riversandstreams.lab.render;

import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Vertical slices through voxels: terrain by material, our water, seals highlighted. */
public final class Slices {
    private Slices() {}

    public static int color(byte b) {
        if (Block.isAir(b)) return 0xeef4fa;
        if (Block.isSource(b)) return 0x2f6fcf;
        if (Block.isWater(b)) return Block.isFalling(b) ? 0x7fd0ff : Png.mix(0x2f6fcf, 0xbfe6ff, 1 - Block.amount(b) / 8.0);
        if (b == Block.PLANT || b == Block.WOODY) return 0x4a8a3a;
        if (b == Block.LAVA) return 0xff6a00;
        return switch (Block.material(b)) {
            case Material.GRASS -> 0x5f9f3f;
            case Material.DIRT, Material.COARSE_DIRT, Material.PODZOL -> 0x8a6040;
            case Material.SAND -> 0xe0d090;
            case Material.SANDSTONE -> 0xd0b070;
            case Material.GRAVEL -> 0x8a8a8a;
            case Material.SNOW, Material.POWDER_SNOW -> 0xf8f8ff;
            case Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE -> 0xa0c8ff;
            case Material.DEEPSLATE -> 0x4a4a52;
            case Material.CLAY -> 0xa0a8b8;
            default -> 0x6e6e6e;
        };
    }

    /** Slice at fixed z across x (xAxis = true) or at fixed x across z, between y0 and y1. */
    public static Png slice(VoxelVolume v, boolean xAxis, int at, int y0, int y1, java.util.Set<Long> seals) {
        int from = xAxis ? v.x0 : v.z0;
        return slice(v, xAxis, at, from, from + (xAxis ? v.sizeX : v.sizeZ), y0, y1, seals);
    }

    /** Same, limited to [from, to) along the slice, in world coordinates. */
    public static Png slice(VoxelVolume v, boolean xAxis, int at, int from, int to, int y0, int y1, java.util.Set<Long> seals) {
        int len = to - from;
        Png img = new Png(len, y1 - y0);
        for (int k = 0; k < len; k++)
            for (int y = y0; y < y1; y++) {
                int x = xAxis ? from + k : at, z = xAxis ? at : from + k;
                int c = color(v.get(x, y, z));
                if (seals != null && seals.contains(dev.legendaryspy.riversandstreams.core.check.Invariants.key(x, y, z))) c = 0xff40c0;
                img.set(k, y1 - 1 - y, c);
            }
        return img;
    }
}
