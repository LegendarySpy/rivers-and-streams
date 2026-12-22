package dev.legendaryspy.riversandstreams.core.terrain;

/**
 * Exact terrain for a rectangle of columns, as world generation's terrain step produces it (before carvers and
 * features). Arrays are row-major: index = (z - z0) * width + (x - x0).
 */
public final class TerrainTile {
    /** Marker for "no terrain water in this column". */
    public static final short NO_WATER = Short.MIN_VALUE;

    /** cap byte: bits 0..4 cap thickness (0..16), bit 5 air within 16 blocks below the cap, bit 6 top is lava. */
    public static final int CAP_THICKNESS_MASK = 0x1F, CAP_GAP_BELOW = 0x20, CAP_LAVA = 0x40;

    public final int x0, z0, width, depth;
    /** H: highest solid y per column, or minY - 1 when the column has no solid block. */
    public final short[] top;
    /** y of the topmost terrain water block above {@link #top}, or {@link #NO_WATER}. */
    public final short[] waterTop;
    /** 3D summary per column, see CAP_* masks. */
    public final byte[] cap;

    public TerrainTile(int x0, int z0, int width, int depth) {
        this.x0 = x0; this.z0 = z0; this.width = width; this.depth = depth;
        int n = Math.multiplyExact(width, depth);
        this.top = new short[n];
        this.waterTop = new short[n];
        this.cap = new byte[n];
        java.util.Arrays.fill(waterTop, NO_WATER);
    }

    public int index(int x, int z) { return (z - z0) * width + (x - x0); }

    public boolean contains(int x, int z) { return x >= x0 && x < x0 + width && z >= z0 && z < z0 + depth; }

    public int top(int x, int z) { return top[index(x, z)]; }

    public int capThickness(int i) { return cap[i] & CAP_THICKNESS_MASK; }

    public boolean gapBelowCap(int i) { return (cap[i] & CAP_GAP_BELOW) != 0; }

    /** Copy the overlapping part of {@code src} into this tile. */
    public void copyFrom(TerrainTile src) {
        int xa = Math.max(x0, src.x0), xb = Math.min(x0 + width, src.x0 + src.width);
        int za = Math.max(z0, src.z0), zb = Math.min(z0 + depth, src.z0 + src.depth);
        for (int z = za; z < zb; z++) {
            int d = index(xa, z), s = src.index(xa, z), n = xb - xa;
            if (n <= 0) continue;
            System.arraycopy(src.top, s, top, d, n);
            System.arraycopy(src.waterTop, s, waterTop, d, n);
            System.arraycopy(src.cap, s, cap, d, n);
        }
    }
}
