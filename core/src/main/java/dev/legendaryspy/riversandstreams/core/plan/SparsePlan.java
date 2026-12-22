package dev.legendaryspy.riversandstreams.core.plan;

/**
 * A plan's columns over a block rectangle, kept only for 16 x 16 tiles (aligned to chunks) that hold any water, bank
 * or flow. Most of a region is dry, so this is a few hundred kilobytes where the full plan is tens of megabytes; it
 * is what a running game keeps per region.
 */
public final class SparsePlan implements PlanLookup {
    private final int tx0, tz0, tilesX, tilesZ;
    private final long[][] tiles;

    private SparsePlan(int tx0, int tz0, int tilesX, int tilesZ, long[][] tiles) {
        this.tx0 = tx0; this.tz0 = tz0; this.tilesX = tilesX; this.tilesZ = tilesZ; this.tiles = tiles;
    }

    /** Copies {@code plan} over blocks [x0, x1) x [z0, z1). */
    public static SparsePlan of(PlanLookup plan, int x0, int z0, int x1, int z1) {
        int tx0 = x0 >> 4, tz0 = z0 >> 4, tilesX = ((x1 - 1) >> 4) - tx0 + 1, tilesZ = ((z1 - 1) >> 4) - tz0 + 1;
        long[][] tiles = new long[tilesX * tilesZ][];
        long[] buf = new long[256];
        for (int tz = 0; tz < tilesZ; tz++)
            for (int tx = 0; tx < tilesX; tx++) {
                int bx = (tx0 + tx) << 4, bz = (tz0 + tz) << 4;
                boolean any = false;
                for (int i = 0; i < 256; i++) {
                    int x = bx + (i & 15), z = bz + (i >> 4);
                    buf[i] = x >= x0 && x < x1 && z >= z0 && z < z1 ? plan.column(x, z) : Column.NONE;
                    any |= buf[i] != Column.NONE;
                }
                if (any) tiles[tz * tilesX + tx] = buf.clone();
            }
        return new SparsePlan(tx0, tz0, tilesX, tilesZ, tiles);
    }

    @Override
    public long column(int x, int z) {
        int tx = (x >> 4) - tx0, tz = (z >> 4) - tz0;
        if (tx < 0 || tz < 0 || tx >= tilesX || tz >= tilesZ) return Column.NONE;
        long[] t = tiles[tz * tilesX + tx];
        return t == null ? Column.NONE : t[(z & 15) << 4 | (x & 15)];
    }

    /** Approximate heap size in bytes. */
    public long bytes() {
        long b = 16L + 8L * tiles.length;
        for (long[] t : tiles) if (t != null) b += 16 + 8 * 256;
        return b;
    }
}
