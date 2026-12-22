package dev.legendaryspy.riversandstreams.core.hydro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.BucketQueue;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * Fine-level hydrology of one region: outlets, priority flood, flow directions, depressions, lake decisions and
 * discharge. Pure function of its input.
 */
public final class Hydrology {
    public final FineInput in;
    public final Window window;
    public final short[] height;
    public final Flood flood;
    public final FlowField flow;
    public final boolean[] outlet, thinCap, interior;
    /**
     * Cells whose water this region routes: owned, and either clear of the border margin or near one of its pins.
     * Their drainage stays among routable cells until it reaches an outlet of this region (its existing water or an
     * outlet pin), so water leaves the region only at pins.
     */
    public final boolean[] routable;
    /** Discharge per cell in wet block-areas, after closed lakes and sinks retain their inflow. */
    public final float[] discharge;
    /** Depression id per cell (every flood candidate), or -1. */
    public final int[] depression;
    /** Lakes, pools, sinks; index = {@link Lake#id}. Rejected depressions are not listed. */
    public final List<Lake> lakes;
    /** Lake id owning each depression id, or -1. */
    public final int[] lakeOfDepression;
    /** Pin index per cell for pins located in the window (outlet pins at b, inflow pins at b), or -1. */
    public final int[] pinAt;
    public final int depressionCount;
    /**
     * Ground height for bank purposes: depressions smaller than a lake (lakeMinArea) count as filled to their spill
     * level. A stream beside a shaft or a small pit is held by the pit's rim and the carver seals the pit side,
     * instead of the pit's floor capping the water surface of everything downstream.
     */
    public final short[] bankHeight;

    private Hydrology(FineInput in, short[] height, Flood flood, FlowField flow, boolean[] outlet, boolean[] thinCap,
                      boolean[] interior, float[] discharge, int[] depression, int depressionCount, List<Lake> lakes,
                      int[] lakeOfDepression, int[] pinAt, boolean[] routable) {
        this.in = in; this.window = in.window(); this.height = height; this.flood = flood; this.flow = flow;
        this.outlet = outlet; this.thinCap = thinCap; this.interior = interior; this.discharge = discharge;
        this.depression = depression; this.depressionCount = depressionCount; this.lakes = lakes;
        this.lakeOfDepression = lakeOfDepression; this.pinAt = pinAt; this.routable = routable;
        this.bankHeight = height.clone();
    }

    private void fillSmallPits(int maxArea) {
        int[] size = new int[depressionCount];
        for (int d : depression) if (d >= 0) size[d]++;
        for (int i = 0; i < bankHeight.length; i++) {
            int d = depression[i];
            if (d >= 0 && size[d] < maxArea) bankHeight[i] = flood.fill[i];
        }
    }

    /** Cells that carry a stream: enough discharge, or somewhere below a basin that is full and spills over. */
    public boolean[] stream;

    public int waterLevel(int i) { return in.terrain().waterTop[i]; }

    public boolean isExistingWater(int i) { return in.terrain().waterTop[i] != TerrainTile.NO_WATER; }

    /** Lake id whose current footprint contains the cell, or -1. Rebuild after changing a lake level. */
    public int[] footprint;

    public void rebuildFootprints() {
        if (footprint == null) footprint = new int[window.size()];
        Arrays.fill(footprint, -1);
        for (Lake l : lakes) {
            if (!l.holdsWater()) continue;
            for (int k = 0; k < l.cells.length; k++) if (l.inFootprint(k)) footprint[l.cells[k]] = l.id;
        }
    }

    public Lake lakeAt(int i) {
        int d = depression[i];
        if (d < 0) return null;
        int l = lakeOfDepression[d];
        return l < 0 ? null : lakes.get(l);
    }

    /** Basins at least this deep hold a lake on this share of a stream's discharge: bowls high in the mountains. */
    private static final int TARN_DEPTH = 6;
    private static final double TARN_INFLOW = 0.2;

    /** How the land drains, whatever the river settings: the slow half of the work, so a preview does it once. */
    public record Routing(FineInput in, Flood flood, FlowField flow, Depressions pits, boolean[] outlet, boolean[] thin,
                          boolean[] interior, boolean[] routable, int[] pinAt) {}

    public static Hydrology run(FineInput in, Params p) { return run(route(in, p), p); }

    public static Routing route(FineInput in, Params p) {
        Window w = in.window();
        int n = w.size(), width = w.width();
        TerrainTile t = in.terrain();
        short[] h = t.top;

        // Step 1: outlets.
        int[] seed = new int[n];
        Arrays.fill(seed, Flood.NOT_SEED);
        boolean[] outlet = new boolean[n];
        int[] pinAt = new int[n];
        Arrays.fill(pinAt, -1);
        for (int i = 0; i < n; i++) {
            if (t.waterTop[i] != TerrainTile.NO_WATER) { seed[i] = t.waterTop[i]; outlet[i] = true; }
        }
        List<Pin> pins = in.pins();
        for (int k = 0; k < pins.size(); k++) {
            Pin pin = pins.get(k);
            if (!w.contains(pin.bx(), pin.bz())) continue;
            int b = w.index(pin.bx(), pin.bz());
            pinAt[b] = k;
            if (pin.upstreamRegion() == in.regionId() && !outlet[b]) { seed[b] = pin.level(); outlet[b] = true; }
        }
        for (int i = 0; i < n; i++) {
            if (!outlet[i] && w.isEdge(i) && in.edgeFloor()[i] != Flood.NOT_SEED) {
                seed[i] = Math.max(h[i], in.edgeFloor()[i]);
                outlet[i] = true;
            }
        }

        boolean[] thin = new boolean[n];
        for (int i = 0; i < n; i++) thin[i] = t.gapBelowCap(i) && t.capThickness(i) <= p.capThin();

        // Steps 2 and 3, guarded so routable cells drain only through this region's own outlets.
        boolean[] interior = interiorMask(w, in.owned(), p.borderMargin());
        boolean[] routable = new boolean[n], gate = new boolean[n];
        markPinZones(in, p, routable);
        for (int i = 0; i < n; i++) {
            routable[i] = in.owned()[i] && (interior[i] || routable[i]) && !outlet[i];
            gate[i] = outlet[i] && (in.owned()[i] || pinAt[i] >= 0 && pins.get(pinAt[i]).upstreamRegion() == in.regionId());
        }
        short[] route = Breach.route(w, h, Flood.run(w, h, seed, in.minY() - 1, in.maxY() + 1, routable, gate), seed, routable);
        Flood flood = Flood.run(w, route, seed, in.minY() - 1, in.maxY() + 1, routable, gate);
        for (int i = 0; i < n; i++) if (flood.sink[i]) outlet[i] = true;
        FlowField flow = FlowField.compute(flood, route, thin, outlet, routable, gate);

        // F is uniform on each pit.
        return new Routing(in, flood, flow, Depressions.of(w, h, route, flood, routable), outlet, thin, interior, routable, pinAt);
    }

    public static Hydrology run(Routing r, Params p) {
        FineInput in = r.in;
        Window w = in.window();
        int n = w.size();
        short[] h = in.terrain().top;
        Flood flood = r.flood;
        FlowField flow = r.flow;
        Depressions pits = r.pits;
        boolean[] outlet = r.outlet, thin = r.thin, interior = r.interior, routable = r.routable;
        int[] pinAt = r.pinAt;
        List<Pin> pins = in.pins();
        int[] dep = pits.id;
        int depCount = pits.count;

        // Step 5 with lake decisions at each depression's exit (all of its inflow is known there).
        float[] q = new float[n];
        double[] pinInflow = new double[n];
        for (int k = 0; k < pins.size(); k++) {
            Pin pin = pins.get(k);
            if (pin.downstreamRegion() == in.regionId() && w.contains(pin.bx(), pin.bz()))
                pinInflow[w.index(pin.bx(), pin.bz())] += pin.discharge();
        }
        int[] lakeOfDep = new int[depCount];
        Arrays.fill(lakeOfDep, -1);
        List<Lake> lakes = new ArrayList<>();
        double[] acc = new double[n];
        boolean[] stream = new boolean[n];
        LakeDecider decider = new LakeDecider(in, p, h, dep, depCount, interior, flood.parent, routable, outlet);
        for (int k = n - 1; k >= 0; k--) {
            int i = flow.order[k];
            acc[i] += (in.owned()[i] ? in.wetness()[i] : 0) + pinInflow[i];
            boolean retain = false;
            int d = dep[i];
            if (d >= 0 && pits.exit[d] == i && flood.fill[i] > h[pits.lowest[d]]
                && (stream[i] || acc[i] >= (flood.fill[i] - h[pits.lowest[d]] >= TARN_DEPTH ? TARN_INFLOW * p.q0() : p.q0()))) {
                Lake lake = decider.decide(lakes.size(), d, pits.lowest[d], i, flood.fill[i], acc[i]);
                lakeOfDep[d] = lake.id;
                lakes.add(lake);
                retain = !lake.hasOutlet();
                stream[i] = !retain;
            }
            stream[i] |= acc[i] >= p.q0();
            q[i] = (float) acc[i];
            int down = flow.downstream(i);
            if (down >= 0 && !retain) { acc[down] += acc[i]; stream[down] |= stream[i]; }
        }
        Hydrology hy = new Hydrology(in, h, flood, flow, outlet, thin, interior, q, dep, depCount, lakes, lakeOfDep, pinAt, routable);
        hy.stream = stream;
        hy.fillSmallPits(p.lakeMinArea());
        hy.rebuildFootprints();
        return hy;
    }

    /** Owned cells near this region's pins (both directions): the corridor through the border margin. */
    private static void markPinZones(FineInput in, Params p, boolean[] zone) {
        Window w = in.window();
        for (Pin pin : in.pins()) {
            boolean outlet = pin.upstreamRegion() == in.regionId();
            int ox = outlet ? pin.ax() : pin.bx(), oz = outlet ? pin.az() : pin.bz();
            int rad = pin.halfWidth() + p.bankMargin() + 3;
            for (int dz = -rad; dz <= rad; dz++)
                for (int dx = -rad; dx <= rad; dx++) {
                    int x = ox + dx, z = oz + dz;
                    if (w.contains(x, z) && in.owned()[w.index(x, z)]) zone[w.index(x, z)] = true;
                }
        }
    }

    /** Owned cells at Chebyshev distance >= margin from any cell not owned (or the window edge). */
    static boolean[] interiorMask(Window w, boolean[] owned, int margin) {
        int n = w.size(), width = w.width(), depth = w.depth();
        int[] dist = new int[n];
        int[] queue = new int[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            if (!owned[i] || w.isEdge(i)) { dist[i] = 0; queue[tail++] = i; } else dist[i] = Integer.MAX_VALUE;
        }
        while (head < tail) {
            int c = queue[head++], cx = c % width, cz = c / width;
            if (dist[c] >= margin) continue;
            for (int d = 0; d < 8; d++) {
                int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= width || nz >= depth) continue;
                int j = nz * width + nx;
                if (dist[j] > dist[c] + 1) { dist[j] = dist[c] + 1; queue[tail++] = j; }
            }
        }
        boolean[] interior = new boolean[n];
        for (int i = 0; i < n; i++) interior[i] = dist[i] >= margin;
        return interior;
    }

    /** Decides what a depression with a stream through it becomes. */
    private static final class LakeDecider {
        private final FineInput in;
        private final Params p;
        private final short[] h;
        private final int[] dep;
        private final boolean[] interior;
        private final byte[] parent;
        private final Window w;
        private final int[] depStart, depCells;
        /** Window index to slot inside the current depression; valid only for the current depression's cells. */
        private final int[] slot;

        private final boolean[] routable, outlet;

        LakeDecider(FineInput in, Params p, short[] h, int[] dep, int depCount, boolean[] interior, byte[] parent,
                    boolean[] routable, boolean[] outlet) {
            this.in = in; this.p = p; this.h = h; this.dep = dep; this.interior = interior; this.parent = parent;
            this.routable = routable; this.outlet = outlet;
            this.w = in.window();
            int n = w.size();
            depStart = new int[depCount + 1];
            for (int i = 0; i < n; i++) if (dep[i] >= 0) depStart[dep[i] + 1]++;
            for (int d = 0; d < depCount; d++) depStart[d + 1] += depStart[d];
            depCells = new int[depStart[depCount]];
            int[] fill = depStart.clone();
            for (int i = 0; i < n; i++) if (dep[i] >= 0) depCells[fill[dep[i]]++] = i;
            slot = new int[n];
        }

        /** Lowest ground among the 4-neighbours of c that are neither routed by this region nor outlets. */
        private int lowestUnrouted(int c) {
            int width = w.width(), cx = c % width, cz = c / width, m = Integer.MAX_VALUE;
            for (int d = 0; d < 4; d++) {
                int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                int j = nz * width + nx;
                if (!routable[j] && !outlet[j]) m = Math.min(m, h[j]);
            }
            return m;
        }

        Lake decide(int id, int depId, int lowest, int exit, int spill, double inflow) {
            int from = depStart[depId], count = depStart[depId + 1] - from;
            int[] cells = java.util.Arrays.copyOfRange(depCells, from, from + count);
            for (int k = 0; k < count; k++) slot[cells[k]] = k;
            int width = w.width(), lo = h[lowest];

            // Minimax entry level of every cell from the lowest one: footprint(z) = {entry < z}.
            short[] entry = new short[count];
            boolean[] seen = new boolean[count];
            int[] hist = new int[spill - lo + 1];
            BucketQueue q = new BucketQueue(lo, spill, count);
            int s0 = slot[lowest];
            seen[s0] = true;
            entry[s0] = (short) lo;
            q.push(s0, lo);
            while (!q.isEmpty()) {
                int s = q.pop(), c = cells[s];
                hist[entry[s] - lo]++;
                int cx = c % width, cz = c / width;
                for (int d = 0; d < 4; d++) {
                    int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                    if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                    int j = nz * width + nx;
                    if (dep[j] != depId || seen[slot[j]]) continue;
                    int sj = slot[j];
                    seen[sj] = true;
                    entry[sj] = (short) Math.min(spill, Math.max(h[j], entry[s])); // a breach line's real ground may stand above
                    q.push(sj, entry[sj]);
                }
            }

            // Water balance: the lowest z with inflow <= evaporation * A(z).
            double evap = p.evaporation() * in.dryness()[lowest];
            int level = spill, area = 0;
            boolean closed = false;
            for (int z = lo + 1; z <= spill && evap > 0; z++) {
                area += hist[z - 1 - lo];
                if (inflow <= evap * area) { level = z; closed = true; break; }
            }

            // Real containment: the routing guard can fill a pit past rim cells this region does not route (its border
            // margin), where the water would actually leave the region away from a pin. The level may not exceed
            // those cells; a pit capped this way overflows nowhere we can follow, so it is closed.
            int cap = spill;
            for (int k = 0; k < count; k++) {
                int low = lowestUnrouted(cells[k]);
                if (low != Integer.MAX_VALUE) cap = Math.min(cap, Math.max(entry[k], low));
            }
            if (cap < level) { level = cap; closed = true; }

            int fArea = 0, capCells = 0;
            boolean inside = true;
            for (int k = 0; k < count; k++) {
                if (entry[k] >= level) continue;
                int c = cells[k];
                fArea++;
                if (!interior[c]) inside = false;
                if (in.terrain().gapBelowCap(c) && in.terrain().capThickness(c) <= p.capThin()) capCells++;
            }
            int depth = level - lo;
            boolean capsOk = capCells * 2 < fArea;
            int pd = parent[exit];
            int pour = exit + Dirs.DZ[pd] * width + Dirs.DX[pd];
            if (closed) {
                boolean ok = capsOk && fArea >= p.lakeMinArea() && depth >= p.lakeMinDepth() && fArea <= p.maxLakeArea();
                return new Lake(id, ok ? Lake.Kind.CLOSED : Lake.Kind.SINK, spill, ok ? level : lo, lowest, exit, pour,
                    cells, entry, inflow);
            }
            // A pit a stream passes through holds water to its spill level (I3), as a lake when big, deep and fed
            // enough, otherwise as a pool. One that cannot (floored mostly by thin caps over a cave, or larger than
            // any lake we plan) is a sink: the stream ends there, since a dry crossing could never climb back out.
            if (!capsOk || fArea > p.maxLakeArea())
                return new Lake(id, Lake.Kind.SINK, spill, lo, lowest, exit, pour, cells, entry, inflow);
            boolean lake = inside && fArea >= p.lakeMinArea() && depth >= p.lakeMinDepth() && inflow >= p.qLake();
            return new Lake(id, lake ? Lake.Kind.OPEN : Lake.Kind.POOL, spill, level, lowest, exit, pour, cells, entry, inflow);
        }
    }
}
