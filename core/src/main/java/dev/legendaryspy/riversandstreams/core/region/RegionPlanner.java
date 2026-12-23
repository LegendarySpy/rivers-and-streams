package dev.legendaryspy.riversandstreams.core.region;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.Planner;
import dev.legendaryspy.riversandstreams.core.concurrent.Memo;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Climate;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.hydro.Flood;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.Seam;
import dev.legendaryspy.riversandstreams.core.plan.SparsePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * Plans regions: window = region bounds plus halo, exact terrain and climate over it, coarse answers for
 * the window edge, pins on the border, then the fine planner. Every plan is a pure function of (seed, region), so
 * regions can be planned in any order on any thread. Also serves as the cross-region {@link PlanLookup}.
 */
public final class RegionPlanner implements PlanLookup {
    private final TerrainSource src;
    private final Params p;
    private final long seed;
    private final Regions grid;
    private final CoarseField coarse;
    private final Memo<Long, RegionPlan> plans;
    private final Memo<Long, Kept> kept;
    private final Memo<Long, PlanLookup> cells;

    public RegionPlanner(TerrainSource src, Params p, long seed, int cachedRegions) {
        this(src, p, seed, cachedRegions, Math.max(64, cachedRegions));
    }

    /**
     * @param cachedPlans   full region plans kept (for tools that inspect them; 0 in the game)
     * @param cachedColumns compact per-region columns kept for {@link #column}
     */
    public RegionPlanner(TerrainSource src, Params p, long seed, int cachedPlans, int cachedColumns) {
        this.src = src;
        this.p = p;
        this.seed = seed;
        this.coarse = new CoarseField(src, p);
        this.grid = new Regions(new RegionGrid(seed, p), coarse, p);
        this.plans = new Memo<>(cachedPlans, this::compute);
        this.kept = new Memo<>(cachedColumns, this::keep);
        this.cells = new Memo<>(CACHED_CELLS, this::cell);
    }

    public Regions grid() { return grid; }
    public CoarseField coarse() { return coarse; }
    public Params params() { return p; }

    public RegionPlan plan(long region) { return plans.get(region); }

    /** What is kept of a region: its columns over its own area, and what it asks of the ground around its border. */
    public record Kept(SparsePlan columns, SparsePlan seam) {
        public long bytes() { return columns.bytes() + seam.bytes(); }
    }

    /** The region's own part of the plan, planning it first if needed; {@link #column} joins it with its neighbours'. */
    public Kept kept(long region) { return kept.get(region); }

    private static final int CACHED_CELLS = 4096;

    /** The final columns of a coarse cell: its region's plan, joined with those of the regions that reach into it. */
    private PlanLookup cell(long key) {
        int cx = (int) (key >> 32), cz = (int) key, size = grid.cell();
        long own = grid.regionOf(cx, cz);
        Set<Long> others = new TreeSet<>();
        for (int k = 0; k < 9; k++) others.add(grid.regionOf(cx + k % 3 - 1, cz + k / 3 - 1));
        others.remove(own);
        Kept mine = kept(own);
        if (others.isEmpty()) return mine.columns;
        long[] out = new long[size * size];
        for (int i = 0; i < out.length; i++) out[i] = mine.columns.column(cx * size + i % size, cz * size + i / size);
        for (int i = 0; i < out.length; i++) {
            int kind = Column.kind(out[i]), x = cx * size + i % size, z = cz * size + i / size;
            if (kind != WaterPlan.NONE && kind != WaterPlan.BANK) continue;
            long theirs = Seam.NONE;
            for (long o : others) theirs = Seam.join(theirs, kept(o).seam.column(x, z));
            if (theirs != Seam.NONE) out[i] = Seam.column(Seam.join(mine.seam.column(x, z), theirs));
        }
        return (x, z) -> out[Math.floorMod(z, size) * size + Math.floorMod(x, size)];
    }

    @Override
    public long column(int x, int z) {
        int cx = Math.floorDiv(x, grid.cell()), cz = Math.floorDiv(z, grid.cell());
        Recent r = recent.get();
        int slot = (cz & 1) << 1 | cx & 1;
        if (r.plan[slot] == null || r.cx[slot] != cx || r.cz[slot] != cz) {
            r.plan[slot] = cells.get((long) cx << 32 | cz & 0xFFFFFFFFL);
            r.cx[slot] = cx;
            r.cz[slot] = cz;
        }
        return r.plan[slot].column(x, z);
    }

    /** The plans of the coarse cells a thread asked for last. Chunks ask column by column, and the memos lock. */
    private static final class Recent {
        final int[] cx = new int[4], cz = new int[4];
        final PlanLookup[] plan = new PlanLookup[4];
    }

    private final ThreadLocal<Recent> recent = ThreadLocal.withInitial(Recent::new);

    private Kept keep(long region) {
        RegionPlan r = plan(region);
        int cell = p.coarseCell(), x0 = r.bounds()[0] * cell, z0 = r.bounds()[1] * cell, x1 = r.bounds()[2] * cell, z1 = r.bounds()[3] * cell;
        return new Kept(SparsePlan.of(r.fine().lookup(), x0, z0, x1, z1),
            SparsePlan.of(r.fine().seam(), x0 - Seam.REACH, z0 - Seam.REACH, x1 + Seam.REACH, z1 + Seam.REACH));
    }

    /** Uncached planning; {@link #plan} memoizes this. */
    public RegionPlan compute(long region) {
        double[] ms = new double[4];
        FineInput in = input(region, ms);
        FinePlan fine = Planner.plan(in, p, seed);
        return new RegionPlan(region, grid.bounds(region), fine, in.pins(), new RegionPlan.Timings(ms[1], ms[2], ms[0], ms[3], fine.timings().total()));
    }

    /** What the fine planner reads for a region. */
    public FineInput input(long region) { return input(region, new double[4]); }

    private FineInput input(long region, double[] ms) {
        long t0 = System.nanoTime();
        int cell = p.coarseCell();
        int[] b = grid.bounds(region);
        int halo = p.halo();
        Window w = new Window(b[0] * cell - halo, b[1] * cell - halo, (b[2] - b[0]) * cell + 2 * halo,
            (b[3] - b[1]) * cell + 2 * halo);
        int n = w.size();
        boolean[] owned = new boolean[n];
        int[] edgeFloor = new int[n];
        Arrays.fill(edgeFloor, Flood.NOT_SEED);
        int ccx0 = Math.floorDiv(w.x0(), cell), ccz0 = Math.floorDiv(w.z0(), cell);
        int ccx1 = Math.floorDiv(w.x1() - 1, cell), ccz1 = Math.floorDiv(w.z1() - 1, cell);
        for (int cz = ccz0; cz <= ccz1; cz++)
            for (int cx = ccx0; cx <= ccx1; cx++) {
                boolean mine = grid.regionOf(cx, cz) == region;
                int floor = coarse.fill(cx, cz);
                int x0 = Math.max(w.x0(), cx * cell), x1 = Math.min(w.x1(), cx * cell + cell);
                int z0 = Math.max(w.z0(), cz * cell), z1 = Math.min(w.z1(), cz * cell + cell);
                for (int z = z0; z < z1; z++)
                    for (int x = x0; x < x1; x++) {
                        int i = w.index(x, z);
                        owned[i] = mine;
                        if (w.isEdge(i)) edgeFloor[i] = floor;
                    }
            }
        long t1 = System.nanoTime();

        // Only columns within the halo of owned cells are ever read.
        CellCount ownedCells = new CellCount(ccx0, ccz0, ccx1, ccz1, (cx, cz) -> grid.regionOf(cx, cz) == region);
        int reach = Math.ceilDiv(halo, cell);
        TerrainTile terrain = src.sample(w.x0(), w.z0(), w.width(), w.depth(), (x0, z0, x1, z1) ->
            ownedCells.any(Math.floorDiv(x0, cell) - reach, Math.floorDiv(z0, cell) - reach,
                Math.floorDiv(x1 - 1, cell) + reach, Math.floorDiv(z1 - 1, cell) + reach));
        long t2 = System.nanoTime();

        float[] wet = new float[n], dry = new float[n];
        climate(w, wet, dry);
        long t3 = System.nanoTime();

        List<Pin> pins = PinFinder.find(region, b, grid, coarse, p, terrain);
        long t4 = System.nanoTime();

        ms[0] = ms(t0, t1); ms[1] = ms(t1, t2); ms[2] = ms(t2, t3); ms[3] = ms(t3, t4);
        return new FineInput(w, terrain, wet, dry, owned, edgeFloor, pins, region, src.seaLevel(), src.minY(), src.maxY(), coarse::toSea);
    }

    /** Wetness and dryness per column, bilinear between climate samples every 16 blocks. */
    private void climate(Window w, float[] wet, float[] dry) {
        int step = 16, strideQ = step / 4;
        int sx0 = Math.floorDiv(w.x0(), step) - 1, sz0 = Math.floorDiv(w.z0(), step) - 1;
        int sw = Math.floorDiv(w.x1() - 1, step) - sx0 + 2, sd = Math.floorDiv(w.z1() - 1, step) - sz0 + 2;
        // Sample k sits at block (sx0 + k) * step + step / 2.
        ClimateGrid c = src.climate((sx0 * step + step / 2) >> 2, (sz0 * step + step / 2) >> 2, sw, sd, strideQ);
        float[] gw = new float[sw * sd], gd = new float[sw * sd];
        for (int i = 0; i < gw.length; i++) {
            gw[i] = Climate.wetness(c.temperature()[i], c.vegetation()[i], p.wetDry());
            gd[i] = Climate.dryness(c.temperature()[i], c.vegetation()[i]);
        }
        for (int z = w.z0(); z < w.z1(); z++) {
            double fz = (z - step / 2.0) / step - sz0;
            int j = (int) Math.floor(fz);
            double vz = fz - j;
            for (int x = w.x0(); x < w.x1(); x++) {
                double fx = (x - step / 2.0) / step - sx0;
                int i = (int) Math.floor(fx);
                double vx = fx - i;
                int k = j * sw + i, o = w.index(x, z);
                wet[o] = (float) lerp2(gw, k, sw, vx, vz);
                dry[o] = (float) lerp2(gd, k, sw, vx, vz);
            }
        }
    }

    private static double lerp2(float[] g, int k, int sw, double vx, double vz) {
        double a = g[k] + (g[k + 1] - g[k]) * vx, b = g[k + sw] + (g[k + sw + 1] - g[k + sw]) * vx;
        return a + (b - a) * vz;
    }

    private static double ms(long a, long b) { return (b - a) / 1e6; }

    /** Summed-area table of a predicate over a rectangle of coarse cells, for O(1) "any cell in this box" queries. */
    private static final class CellCount {
        private final int cx0, cz0, cx1, cz1, w;
        private final int[] sum;

        CellCount(int cx0, int cz0, int cx1, int cz1, java.util.function.BiPredicate<Integer, Integer> test) {
            this.cx0 = cx0; this.cz0 = cz0; this.cx1 = cx1; this.cz1 = cz1;
            this.w = cx1 - cx0 + 2;
            this.sum = new int[w * (cz1 - cz0 + 2)];
            for (int cz = cz0; cz <= cz1; cz++)
                for (int cx = cx0; cx <= cx1; cx++) {
                    int k = (cz - cz0 + 1) * w + (cx - cx0 + 1);
                    sum[k] = (test.test(cx, cz) ? 1 : 0) + sum[k - 1] + sum[k - w] - sum[k - w - 1];
                }
        }

        /** True when any cell of [ax, bx] x [az, bz] (inclusive, clamped to the table) passes. */
        boolean any(int ax, int az, int bx, int bz) {
            ax = Math.max(ax, cx0) - cx0; az = Math.max(az, cz0) - cz0;
            bx = Math.min(bx, cx1) - cx0; bz = Math.min(bz, cz1) - cz0;
            if (ax > bx || az > bz) return false;
            return sum[(bz + 1) * w + bx + 1] - sum[az * w + bx + 1] - sum[(bz + 1) * w + ax] + sum[az * w + ax] > 0;
        }
    }
}
