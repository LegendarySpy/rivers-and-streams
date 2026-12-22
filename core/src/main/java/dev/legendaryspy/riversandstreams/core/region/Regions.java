package dev.legendaryspy.riversandstreams.core.region;

import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.concurrent.Memo;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;

/**
 * Region ownership of coarse cells, aligned with drainage. Cells farther than
 * {@code regionFlowSteps} cells from a jittered Voronoi border keep their Voronoi region; a cell inside that band takes
 * the region of its coarse downstream neighbour, recursively, so it belongs where its water leaves the band. Borders
 * therefore follow drainage divides except where a river crosses (exactly where pins are), and every cell is
 * 4-connected to its region's core through its own flow path, so regions have no islands.
 * A pure function of (seed, cell).
 */
public final class Regions {
    private final RegionGrid voronoi;
    private final CoarseField coarse;
    private final int steps, tile, maxChain;
    private final Memo<Long, long[]> tiles;

    public Regions(RegionGrid voronoi, CoarseField coarse, Params p) {
        this.voronoi = voronoi;
        this.coarse = coarse;
        this.steps = p.regionFlowSteps();
        this.tile = p.coarseTile();
        this.maxChain = 3 * steps;
        this.tiles = new Memo<>(256, this::solveTile);
    }

    public RegionGrid voronoi() { return voronoi; }
    public int cell() { return voronoi.cell(); }

    public long regionOf(int cx, int cz) {
        int tx = Math.floorDiv(cx, tile), tz = Math.floorDiv(cz, tile);
        return tiles.get(((long) tx << 32) | (tz & 0xFFFFFFFFL))[(cz - tz * tile) * tile + (cx - tx * tile)];
    }

    public long regionAtBlock(int x, int z) { return regionOf(Math.floorDiv(x, cell()), Math.floorDiv(z, cell())); }

    /** Coarse-cell bounding box of a region: {cx0, cz0, cx1, cz1}, max exclusive. */
    public int[] bounds(long id) {
        int per = voronoi.spacing() / cell(), lx = RegionGrid.lx(id), lz = RegionGrid.lz(id);
        int cx0 = (lx - 1) * per - maxChain, cz0 = (lz - 1) * per - maxChain;
        int cx1 = (lx + 2) * per + maxChain, cz1 = (lz + 2) * per + maxChain;
        int bx0 = Integer.MAX_VALUE, bz0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE, bz1 = Integer.MIN_VALUE;
        for (int cz = cz0; cz < cz1; cz++)
            for (int cx = cx0; cx < cx1; cx++)
                if (regionOf(cx, cz) == id) {
                    bx0 = Math.min(bx0, cx); bz0 = Math.min(bz0, cz); bx1 = Math.max(bx1, cx + 1); bz1 = Math.max(bz1, cz + 1);
                }
        if (bx0 == Integer.MAX_VALUE) throw new IllegalArgumentException("region owns no cells: " + lx + "," + lz);
        return new int[]{bx0, bz0, bx1, bz1};
    }

    private long[] solveTile(long key) {
        int tx = (int) (key >> 32), tz = (int) key;
        long[] out = new long[tile * tile];
        for (int z = 0; z < tile; z++)
            for (int x = 0; x < tile; x++) {
                int cx = tx * tile + x, cz = tz * tile + z;
                // Follow the flow while inside the border band; the step cap keeps this pure and bounded even where
                // tile windows disagree about a flat.
                for (int k = 0; k < maxChain && voronoi.borderDistance(cx, cz) < steps * cell(); k++) {
                    int d = coarse.dir(cx, cz);
                    if (d == Dirs.NONE) break;
                    cx += Dirs.DX[d];
                    cz += Dirs.DZ[d];
                }
                out[z * tile + x] = voronoi.regionOf(cx, cz);
            }
        return out;
    }
}
