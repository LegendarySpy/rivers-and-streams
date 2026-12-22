package dev.legendaryspy.riversandstreams.core.region;

import dev.legendaryspy.riversandstreams.core.Params;

/**
 * Jittered Voronoi cells, decided per coarse cell (by its center), so borders run along coarse
 * cell edges and every chunk lies in exactly one cell. Ids pack the lattice cell. {@link Regions} turns these into
 * drainage-aligned regions.
 */
public final class RegionGrid {
    private final long seed;
    private final int spacing, cell;
    private final double jitter;

    public RegionGrid(long seed, Params p) {
        this.seed = seed;
        this.spacing = p.regionSpacing();
        this.cell = p.coarseCell();
        this.jitter = p.regionJitter();
    }

    public int cell() { return cell; }
    public int spacing() { return spacing; }

    public static long id(int lx, int lz) { return ((long) lx << 32) | (lz & 0xFFFFFFFFL); }
    public static int lx(long id) { return (int) (id >> 32); }
    public static int lz(long id) { return (int) id; }

    /** Seed point of a lattice cell, offset within +-jitter*S/2 of the cell center (3x3 search stays exact). */
    public double[] seedPoint(int lx, int lz) {
        long h = mix(seed ^ (lx * 0x9E3779B97F4A7C15L) ^ (lz * 0xC2B2AE3D27D4EB4FL));
        double ox = ((h & 0xFFFFFF) / (double) 0x1000000 - 0.5) * jitter * spacing * 0.5;
        double oz = (((h >>> 24) & 0xFFFFFF) / (double) 0x1000000 - 0.5) * jitter * spacing * 0.5;
        return new double[]{(lx + 0.5) * spacing + ox, (lz + 0.5) * spacing + oz};
    }

    /** Region owning coarse cell (cx, cz). */
    public long regionOf(int cx, int cz) {
        double px = (cx + 0.5) * cell, pz = (cz + 0.5) * cell;
        int lx = Math.floorDiv((int) Math.floor(px), spacing), lz = Math.floorDiv((int) Math.floor(pz), spacing);
        long best = 0;
        double bd = Double.MAX_VALUE;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                double[] s = seedPoint(lx + dx, lz + dz);
                double d = (s[0] - px) * (s[0] - px) + (s[1] - pz) * (s[1] - pz);
                if (d < bd) { bd = d; best = id(lx + dx, lz + dz); }
            }
        return best;
    }

    /** Distance in blocks from the center of coarse cell (cx, cz) to the nearest Voronoi border. */
    public double borderDistance(int cx, int cz) {
        double px = (cx + 0.5) * cell, pz = (cz + 0.5) * cell;
        int lx = Math.floorDiv((int) Math.floor(px), spacing), lz = Math.floorDiv((int) Math.floor(pz), spacing);
        double[][] seeds = new double[9][];
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int k = 0; k < 9; k++) {
            seeds[k] = seedPoint(lx + k % 3 - 1, lz + k / 3 - 1);
            double d = sq(seeds[k][0] - px) + sq(seeds[k][1] - pz);
            if (d < bd) { bd = d; best = k; }
        }
        // Distance to the bisector with each other seed: (|p - s|^2 - |p - s1|^2) / (2 |s - s1|).
        double m = Double.MAX_VALUE;
        for (int k = 0; k < 9; k++) {
            if (k == best) continue;
            double d = sq(seeds[k][0] - px) + sq(seeds[k][1] - pz);
            double sep = Math.sqrt(sq(seeds[k][0] - seeds[best][0]) + sq(seeds[k][1] - seeds[best][1]));
            m = Math.min(m, (d - bd) / (2 * sep));
        }
        return m;
    }

    private static double sq(double v) { return v * v; }

    public long regionAtBlock(int x, int z) { return regionOf(Math.floorDiv(x, cell), Math.floorDiv(z, cell)); }

    /** Coarse-cell bounding box of a Voronoi cell: {cx0, cz0, cx1, cz1} (max exclusive). */
    public int[] bounds(long id) {
        int lx = lx(id), lz = lz(id);
        int perLattice = spacing / cell;
        int cx0 = (lx - 1) * perLattice, cz0 = (lz - 1) * perLattice, cx1 = (lx + 2) * perLattice, cz1 = (lz + 2) * perLattice;
        int bx0 = Integer.MAX_VALUE, bz0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE, bz1 = Integer.MIN_VALUE;
        for (int cz = cz0; cz < cz1; cz++)
            for (int cx = cx0; cx < cx1; cx++)
                if (regionOf(cx, cz) == id) {
                    bx0 = Math.min(bx0, cx); bz0 = Math.min(bz0, cz); bx1 = Math.max(bx1, cx + 1); bz1 = Math.max(bz1, cz + 1);
                }
        return new int[]{bx0, bz0, bx1, bz1};
    }

    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
