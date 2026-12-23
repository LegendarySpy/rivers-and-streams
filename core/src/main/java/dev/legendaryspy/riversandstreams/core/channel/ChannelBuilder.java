package dev.legendaryspy.riversandstreams.core.channel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.plan.Seam;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/**
 * Turns the stream graph and lakes into a column plan: centerlines, meanders, hydraulic geometry, the
 * footprint raster, the water surface rule and bank cuts.
 *
 * <p>The water surface rule is the only rule for W: per centerline sample, the ceiling is the lowest ground among the
 * dry 4-neighbours of the sample's columns; W is the running minimum of ceilings downstream, then clamped up to the
 * terminal level where the ceiling allows. Every dry neighbour of every water column therefore has H >= W (I3) and W
 * never rises downstream (I4), by construction. A lake that an inlet cannot reach at its level is lowered.
 */
public final class ChannelBuilder {
    public record Conflict(int reach, int sample, int terminalLevel, int ceiling, Reach.End end) {}

    public record Result(WaterPlan plan, long[] seam, List<Reach> reaches, List<Conflict> conflicts, int lakeLowerings,
                         int iterations) {}

    private static final int INF = Short.MAX_VALUE;

    private final Hydrology hy;
    private final Network net;
    private final Params p;
    private final long seed;
    private final Window w;
    private final int width, n;
    /** Columns on the other side of our pins: water the neighbour region places at the pin level. */
    private final short[] foreign;
    /** Signed distance of each channel column from its reach axis, positive on the +90 degree side. */
    private float[] side;
    /** How far each column is from the water's edge, from all the water near it. */
    private Field field;
    /** What our water asks of the ground near a region border, on both sides of it; see {@link Seam}. */
    private long[] seam;
    /** Channel columns in the margin of a region border, where a stream opens into natural water at that water's level. */
    private boolean[] mouth;
    /** Side columns dropped from channel footprints by {@link #narrow}; only ever grows. */
    private final boolean[] narrowed;

    private ChannelBuilder(Hydrology hy, Network net, Params p, long seed) {
        this.hy = hy; this.net = net; this.p = p; this.seed = seed;
        this.w = hy.window; this.width = w.width(); this.n = w.size();
        this.foreign = new short[n];
        this.narrowed = new boolean[n];
        Arrays.fill(foreign, (short) INF);
        markPins();
    }

    public static Result build(Hydrology hy, Network net, Params p, long seed) {
        return new ChannelBuilder(hy, net, p, seed).run();
    }

    private Result run() {
        List<Conflict> conflicts = new ArrayList<>();
        int lowerings = 0, iter = 0;
        WaterPlan plan;
        while (true) {
            iter++;
            for (Reach r : net.reaches) r.line = centerline(r, effectiveCells(r));
            plan = new WaterPlan(w);
            float[] dist = new float[n];
            side = new float[n];
            field = new Field(n);
            rasterLakes(plan);
            rasterPins(plan);
            rasterReaches(plan, dist);
            ceilings(plan);
            conflicts.clear();
            solveLevels(conflicts);
            int lowered = lowerLakes(conflicts);
            int narrowedNow = narrow(plan, dist, conflicts);
            if (lowered == 0 && narrowedNow == 0 || iter >= 12) { finish(plan, dist); break; }
            lowerings += lowered;
            hy.rebuildFootprints();
        }
        conflicts.removeIf(c -> c.end == Reach.End.LAKE);
        return new Result(plan, seam, net.reaches, List.copyOf(conflicts), lowerings, iter);
    }

    // ---------------------------------------------------------------- pins

    private void markPins() {
        long self = hy.in.regionId();
        for (Pin pin : hy.in.pins()) {
            boolean outlet = pin.upstreamRegion() == self;
            int fx = outlet ? pin.bx() : pin.ax(), fz = outlet ? pin.bz() : pin.az();
            for (int k = -pin.halfWidth(); k <= pin.halfWidth(); k++) {
                int x = fx + pin.tx() * k, z = fz + pin.tz() * k;
                if (w.contains(x, z)) foreign[w.index(x, z)] = (short) pin.level();
            }
        }
    }

    /**
     * How well the ground along a line resists erosion, smoothed along it: -1 loose sand (the river spreads wide and
     * shallow), 0 soil, 1 steep rock (it cuts narrow and deep). Sand is read from the dry climate, rock from the slope.
     */
    private double[] firmness(Centerline c) {
        double[] v = new double[c.size];
        for (int k = 0; k < c.size; k++) {
            int cell = c.cell[k], x = cell % width, z = cell / width;
            double rise = 0;
            int seen = 0;
            for (int d = 0; d < 4; d++) {
                int j = neighbourAt(x + 8 * Dirs.DX[d], z + 8 * Dirs.DZ[d]);
                if (j < 0 || !hy.in.owned()[j]) continue;
                rise += Math.abs(hy.height[j] - hy.height[cell]) / 8.0;
                seen++;
            }
            double rock = seen == 0 ? 0 : smoothstep(0.4, 1.1, rise / seen);
            v[k] = rock - hy.in.dryness()[cell] * (1 - rock);
        }
        return smoothed(v, 12);
    }

    /**
     * Columns our channels may take. Never one beside another region's column: the only water touching
     * a region border is a pin section at its pin level, which both sides know, and the neighbour planned its own
     * water against our border columns' original ground.
     */
    private boolean allowed(int i) {
        return hy.routable[i] && hy.footprint[i] < 0 && foreign[i] == INF && !bordersOtherRegion(i);
    }

    // ---------------------------------------------------------------- geometry

    /** Routing cells of the reach, extended into lake footprints and out through lake outlet notches. */
    private int[] effectiveCells(Reach r) {
        IntList out = new IntList(r.cells.length + 8);
        if (r.start == Reach.Start.LAKE_OUTLET) {
            Lake lake = hy.lakes.get(r.startTarget);
            int[] notch = notchPath(lake);
            for (int c : notch) out.add(c);
        }
        for (int c : r.cells) out.add(c);
        if (r.end == Reach.End.LAKE || r.end == Reach.End.SINK) {
            Lake lake = hy.lakes.get(r.endTarget);
            int c = hy.flow.downstream(r.last());
            int dep = lake.cells.length > 0 ? hy.depression[lake.lowest] : -1;
            int guard = 0;
            while (c >= 0 && hy.footprint[c] != lake.id && guard++ < 4096) {
                out.add(c);
                if (c == lake.lowest && !lake.holdsWater()) break;
                int next = steepestOnH(c, dep);
                if (next < 0) break;
                c = next;
            }
        }
        return out.toArray();
    }

    private int steepestOnH(int c, int dep) {
        int cx = c % width, cz = c / width, best = -1, bh = hy.height[c];
        for (int d = 0; d < 8; d++) {
            int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
            if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
            int j = nz * width + nx;
            if (hy.depression[j] == dep && hy.height[j] < bh) { bh = hy.height[j]; best = j; }
        }
        return best;
    }

    /** Cells from the lake footprint (exclusive) to the pour point (exclusive) through the depression. */
    private int[] notchPath(Lake lake) {
        if (hy.footprint[lake.exit] == lake.id) return new int[0];
        int dep = hy.depression[lake.exit];
        // Breadth-first from the exit inside the depression to the nearest footprint cell (or the lowest cell).
        java.util.HashMap<Integer, Integer> from = new java.util.HashMap<>();
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        queue.add(lake.exit);
        from.put(lake.exit, -1);
        int hit = -1;
        while (!queue.isEmpty()) {
            int c = queue.poll();
            if (hy.footprint[c] == lake.id || (!lake.holdsWater() && c == lake.lowest)) { hit = c; break; }
            int cx = c % width, cz = c / width;
            for (int d = 0; d < 4; d++) {
                int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                int j = nz * width + nx;
                if (hy.depression[j] != dep || from.containsKey(j)) continue;
                from.put(j, c);
                queue.add(j);
            }
        }
        if (hit < 0) return new int[0];
        IntList path = new IntList();
        for (int c = from.get(hit); c >= 0; c = from.get(c)) path.add(c);
        if (!lake.holdsWater()) { IntList withLow = new IntList(); withLow.add(hit); for (int k = 0; k < path.size(); k++) withLow.add(path.get(k)); path = withLow; }
        return path.toArray();
    }

    private Centerline centerline(Reach r, int[] cells) {
        // Polyline through cell centers, with connection points to whatever the reach joins.
        List<double[]> pts = new ArrayList<>(cells.length + 2);
        IntList src = new IntList(cells.length + 2);
        int before = connectBefore(r, cells[0]);
        if (before >= 0) { pts.add(center(before)); src.add(cells[0]); }
        for (int c : cells) { pts.add(center(c)); src.add(c); }
        int after = connectAfter(r, cells[cells.length - 1]);
        if (after >= 0) { pts.add(center(after)); src.add(cells[cells.length - 1]); }

        Centerline routed = resample(pts, src, r);
        List<double[]> smooth = new ArrayList<>();
        IntList smoothSrc = new IntList();
        bandFit(r, routed, smooth, smoothSrc);
        for (int pass = 0; pass < p.smoothPasses() && smooth.size() > 2; pass++) {
            List<double[]> next = new ArrayList<>(smooth.size() * 2);
            IntList nextSrc = new IntList(smooth.size() * 2);
            next.add(smooth.get(0)); nextSrc.add(smoothSrc.get(0));
            for (int k = 0; k + 1 < smooth.size(); k++) {
                double[] a = smooth.get(k), b = smooth.get(k + 1);
                next.add(new double[]{0.75 * a[0] + 0.25 * b[0], 0.75 * a[1] + 0.25 * b[1]}); nextSrc.add(smoothSrc.get(k));
                next.add(new double[]{0.25 * a[0] + 0.75 * b[0], 0.25 * a[1] + 0.75 * b[1]}); nextSrc.add(smoothSrc.get(k + 1));
            }
            next.add(smooth.get(smooth.size() - 1)); nextSrc.add(smoothSrc.get(smoothSrc.size() - 1));
            // Keep the line on the valley floor: a smoothed point may not sit on ground filled higher than its source.
            for (int k = 1; k + 1 < next.size(); k++) {
                double[] q = next.get(k);
                int col = columnAt(q[0], q[1]), s = nextSrc.get(k);
                if (col < 0 || hy.flood.fill[col] > floorAt(s) + 1) next.set(k, center(s));
            }
            smooth = next;
            smoothSrc = nextSrc;
        }
        Centerline base = resample(smooth, smoothSrc, r);
        return roundCorners(r, meander(r, base));
    }

    /**
     * Rounds hard corners of wide rivers. Routes step in eight directions, and a corner a few blocks across that suits
     * a brook looks like a canal's on a river wider than itself.
     */
    private Centerline roundCorners(Reach r, Centerline c) {
        double[] turn = new double[c.size];
        boolean any = false;
        for (int k = 0; k < c.size; k++) {
            int half = cornerHalf(c, k);
            if (half < 3) continue;
            double dot = c.tx[k - half] * c.tx[k + half] + c.tz[k - half] * c.tz[k + half];
            turn[k] = smoothstep(35, 65, Math.toDegrees(Math.acos(clamp(dot, -1, 1)))) * smoothstep(5, 8, c.width[k]);
            any |= turn[k] > 0;
        }
        if (!any) return c;
        turn = smoothed(turn, 4);
        List<double[]> pts = new ArrayList<>(c.size);
        IntList src = new IntList(c.size);
        for (int k = 0; k < c.size; k++) {
            int half = cornerHalf(c, k);
            double mx = 0, mz = 0;
            for (int j = k - half; j <= k + half; j++) { mx += c.x[j]; mz += c.z[j]; }
            double dx = turn[k] * (mx / (2 * half + 1) - c.x[k]), dz = turn[k] * (mz / (2 * half + 1) - c.z[k]);
            for (int tries = 0; ; tries++) {
                int col = columnAt(c.x[k] + dx, c.z[k] + dz);
                if (col >= 0 && allowed(col) && hy.flood.fill[col] <= floorAt(c.cell[k]) + cutTolerance(c, k)) break;
                if (tries == 3) { dx = dz = 0; break; }
                dx *= 0.5;
                dz *= 0.5;
            }
            pts.add(new double[]{c.x[k] + dx, c.z[k] + dz});
            src.add(c.cell[k]);
        }
        return resample(pts, src, r);
    }

    /** Samples either side of one that its corner is rounded over: about a width, none at the ends. */
    private static int cornerHalf(Centerline c, int k) {
        return Math.min((int) Math.round(4 + c.width[k]), Math.min(k, c.size - 1 - k));
    }

    /** Valley floor at a route cell: the filled surface, or the real ground where the route was cut below it. */
    private int floorAt(int cell) { return Math.max(hy.flood.fill[cell], hy.height[cell]); }

    /** Spacing of band-fit samples along the routed line, and the lateral cost per block of sideways change. */
    private static final int FIT_STEP = 4;
    private static final double FIT_TURN_COST = 0.5, FIT_NOISE = 2.5;

    /**
     * Fits the routed line to the valley floor (output: points and their source cells). Routing on the filled
     * surface walks D8 steps, which leave long straight diagonals across flats and gentle slopes. Every FIT_STEP
     * blocks this considers sideways offsets within about a width plus 2 of the route and picks, by dynamic
     * programming, the continuous line (at most 2 blocks of offset change per step) that minimises ground height
     * plus smooth noise plus a turning cost. The line follows the real valley bottom, and on uniform ground the
     * noise makes it wander instead of running straight. Both ends stay put so joins, lakes and pins still meet.
     */
    private void bandFit(Reach r, Centerline c, List<double[]> outPts, IntList outSrc) {
        int m = (c.size - 1) / FIT_STEP;
        if (m < 3) {
            for (int k = 0; k < c.size; k++) { outPts.add(new double[]{c.x[k], c.z[k]}); outSrc.add(c.cell[k]); }
            return;
        }
        int[] at = new int[m + 1];
        for (int j = 0; j < m; j++) at[j] = j * FIT_STEP;
        at[m] = c.size - 1;
        int reach = 2;
        for (int j = 0; j <= m; j++) reach = Math.max(reach, (int) Math.ceil(Math.max(4, c.width[at[j]] / 2 + 2)));
        int span = 2 * reach + 1;
        double[] cost = new double[(m + 1) * span];
        int[] from = new int[(m + 1) * span];
        Arrays.fill(cost, Double.MAX_VALUE);
        for (int j = 0; j <= m; j++) {
            int k = at[j], lim = j == 0 || j == m ? 0 : (int) Math.ceil(Math.max(4, c.width[k] / 2 + 2));
            double nx = -c.tz[k], nz = c.tx[k];
            int srcFill = floorAt(c.cell[k]);
            for (int o = -lim; o <= lim; o++) {
                double x = c.x[k] + nx * o, z = c.z[k] + nz * o;
                int col = columnAt(x, z);
                double node;
                if (o == 0) node = col < 0 ? 0 : hy.height[col];
                else if (col < 0 || !allowed(col) && hy.footprint[col] < 0 || hy.flood.fill[col] > srcFill + 1) continue;
                else node = hy.height[col];
                int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
                node += FIT_NOISE * ValueNoise.at(bx, bz, 14, 0x0B1D);
                int idx = j * span + o + reach;
                if (j == 0) { cost[idx] = node; continue; }
                double best = Double.MAX_VALUE;
                int arg = -1;
                for (int d = -2; d <= 2; d++) {
                    int po = o + d;
                    if (po < -reach || po > reach) continue;
                    double pc = cost[(j - 1) * span + po + reach];
                    if (pc == Double.MAX_VALUE) continue;
                    double t = pc + FIT_TURN_COST * Math.abs(d);
                    if (t < best) { best = t; arg = po; }
                }
                if (best == Double.MAX_VALUE) continue;
                cost[idx] = best + node;
                from[idx] = arg;
            }
        }
        int[] off = new int[m + 1];
        if (cost[m * span + reach] == Double.MAX_VALUE) {
            for (int k = 0; k < c.size; k++) { outPts.add(new double[]{c.x[k], c.z[k]}); outSrc.add(c.cell[k]); }
            return;
        }
        int o = 0;
        for (int j = m; j >= 0; j--) { off[j] = o; if (j > 0) o = from[j * span + o + reach]; }
        for (int j = 0; j <= m; j++) {
            int k = at[j];
            outPts.add(new double[]{c.x[k] - c.tz[k] * off[j], c.z[k] + c.tx[k] * off[j]});
            outSrc.add(c.cell[k]);
        }
    }

    private int connectBefore(Reach r, int first) {
        if (r.start == Reach.Start.LAKE_OUTLET) {
            Lake lake = hy.lakes.get(r.startTarget);
            int c = first, cx = c % width, cz = c / width;
            for (int d = 0; d < 4; d++) {
                int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                int j = nz * width + nx;
                if (hy.footprint[j] == lake.id) return j;
            }
        }
        if (r.start == Reach.Start.PIN_INFLOW) {
            Pin pin = hy.in.pins().get(r.startTarget);
            if (w.contains(pin.ax(), pin.az())) return w.index(pin.ax(), pin.az());
        }
        return -1;
    }

    private int connectAfter(Reach r, int last) {
        if (r.end == Reach.End.JUNCTION) return net.reaches.get(r.endTarget).first();
        int d = hy.flow.downstream(last);
        if (r.end == Reach.End.SEA || r.end == Reach.End.WATER) return d;
        if (r.end == Reach.End.PIN) {
            Pin pin = hy.in.pins().get(r.endTarget);
            return w.contains(pin.bx(), pin.bz()) ? w.index(pin.bx(), pin.bz()) : -1;
        }
        if (r.end == Reach.End.LAKE) {
            int cx = last % width, cz = last / width;
            for (int k = 0; k < 8; k++) {
                int nx = cx + Dirs.DX[k], nz = cz + Dirs.DZ[k];
                if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                int j = nz * width + nx;
                if (hy.footprint[j] == r.endTarget) return j;
            }
        }
        return -1;
    }

    private double[] center(int c) { return new double[]{w.x(c) + 0.5, w.z(c) + 0.5}; }

    private int columnAt(double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        return w.contains(bx, bz) ? w.index(bx, bz) : -1;
    }

    /** Resample a polyline at 1-block spacing and attach hydraulic geometry. */
    private Centerline resample(List<double[]> pts, IntList src, Reach r) {
        double total = 0;
        double[] cum = new double[pts.size()];
        for (int k = 1; k < pts.size(); k++) {
            total += Math.hypot(pts.get(k)[0] - pts.get(k - 1)[0], pts.get(k)[1] - pts.get(k - 1)[1]);
            cum[k] = total;
        }
        int m = Math.max(1, (int) Math.floor(total) + 1);
        Centerline c = new Centerline(m);
        int seg = 0;
        for (int k = 0; k < m; k++) {
            double s = Math.min(k, total);
            while (seg + 2 < pts.size() && cum[seg + 1] < s) seg++;
            double[] a = pts.get(seg), b = pts.get(Math.min(seg + 1, pts.size() - 1));
            double len = cum[Math.min(seg + 1, pts.size() - 1)] - cum[seg];
            double t = len > 0 ? (s - cum[seg]) / len : 0;
            c.x[k] = (float) (a[0] + (b[0] - a[0]) * t);
            c.z[k] = (float) (a[1] + (b[1] - a[1]) * t);
            c.cell[k] = t < 0.5 ? src.get(seg) : src.get(Math.min(seg + 1, src.size() - 1));
        }
        tangents(c);
        hydraulics(c, r);
        return c;
    }

    private static void tangents(Centerline c) {
        for (int k = 0; k < c.size; k++) {
            int a = Math.max(0, k - 1), b = Math.min(c.size - 1, k + 1);
            double dx = c.x[b] - c.x[a], dz = c.z[b] - c.z[a], l = Math.hypot(dx, dz);
            c.tx[k] = l > 0 ? (float) (dx / l) : 1;
            c.tz[k] = l > 0 ? (float) (dz / l) : 0;
        }
    }

    private void hydraulics(Centerline c, Reach r) {
        // Discharge follows the routing cell; reaches that meet a pin take the pin's discharge so both sides of the
        // border size the channel from the same number.
        double pinQ = -1;
        if (r.end == Reach.End.PIN) pinQ = hy.in.pins().get(r.endTarget).discharge();
        if (r.start == Reach.Start.PIN_INFLOW) pinQ = hy.in.pins().get(r.startTarget).discharge();
        for (int k = 0; k < c.size; k++) {
            double q = hy.discharge[c.cell[k]];
            if (q < p.q0()) q = p.q0();
            if (pinQ > 0) {
                double d = r.end == Reach.End.PIN ? c.size - 1 - k : k;
                double blend = Math.max(0, 1 - d / 24.0);
                q = q + (pinQ - q) * blend;
            }
            c.q[k] = (float) q;
        }
        double[] firm = firmness(c);
        for (int k = 0; k < c.size; k++) {
            // Pin sections are sized from discharge alone, by both regions.
            double away = 1;
            if (r.end == Reach.End.PIN) away = Math.min(away, (c.size - 1 - k) / 24.0);
            if (r.start == Reach.Start.PIN_INFLOW) away = Math.min(away, k / 24.0);
            double f = firm[k] * away;
            // Rivers pinch and broaden along their course.
            int wx = w.x(c.cell[k]), wz = w.z(c.cell[k]);
            double vary = 1 + 0.6 * away * (ValueNoise.at(wx, wz, 26, 0x57A1) - 0.5);
            // Steep streams swell into pools.
            vary += away * smoothstep(0.25, 0.6, slope(c, k)) * 1.2 * ValueNoise.at(wx, wz, 7, 0x33C7);
            c.width[k] = (float) clamp(Hydraulics.width(p, c.q[k]) * vary * (f < 0 ? 1 - 0.35 * f : 1 - 0.2 * f), p.wMin(), p.wMax());
            c.depth[k] = (int) Math.round(clamp(Hydraulics.depth(p, c.q[k]) * (1 + 0.25 * f), p.dMin(), p.dMax()));
        }
        for (int k = 0; k < c.size; k++) {
            c.velocity[k] = (float) clamp(p.aV() * Math.pow(c.q[k], 0.1) * (1 + p.kS() * slope(c, k)), p.vMin(), p.vMax());
        }
        bends(c);
    }

    /** Fall of the ground along the channel around a sample, per block. */
    private double slope(Centerline c, int k) {
        int a = Math.max(0, k - 6), b = Math.min(c.size - 1, k + 6);
        return b > a ? Math.max(0, hy.flood.fill[c.cell[a]] - hy.flood.fill[c.cell[b]]) / (double) (b - a) : 0;
    }

    /**
     * Curvature over a window of about one width, scaled by width: 1 means the river turns through a radius of one
     * width, a tight bend. Drives the asymmetric cross section (pools on the outside of bends, bars on the inside).
     */
    private static void bends(Centerline c) {
        float[] raw = new float[c.size];
        for (int k = 0; k < c.size; k++) {
            int h = Math.max(2, Math.round(c.width[k] / 2));
            int a = Math.max(0, k - h), b = Math.min(c.size - 1, k + h);
            if (b - a < 2) continue;
            double turn = Math.atan2(c.tx[a] * c.tz[b] - c.tz[a] * c.tx[b], c.tx[a] * c.tx[b] + c.tz[a] * c.tz[b]);
            raw[k] = (float) Math.clamp(turn / (b - a) * c.width[k] * 1.5, -1, 1);
        }
        for (int k = 0; k < c.size; k++) {
            int h = Math.max(2, Math.round(c.width[k] / 2));
            double sum = 0; int cnt = 0;
            for (int j = Math.max(0, k - h); j <= Math.min(c.size - 1, k + h); j++) { sum += raw[j]; cnt++; }
            c.bend[k] = (float) (sum / cnt);
        }
    }

    /** Lateral offset that grows on flat, wide valley floors and vanishes in steep or narrow ones. */
    private Centerline meander(Reach r, Centerline c) {
        if (p.meanderK() <= 0 || c.size < 16) return c;
        // Amplitude per side: what the river wants (a few widths, less on steep ground, never nothing) limited by
        // how far that side of the valley stays low enough to cut into.
        double[] wantPos = new double[c.size], wantNeg = new double[c.size];
        for (int k = 0; k < c.size; k++) {
            double steep = clamp(1 - slope(c, k) / p.meanderSlopeCut(), 0.3, 1);
            double want = Math.max(3, p.meanderK() * c.width[k]) * steep;
            wantPos[k] = Math.min(want, p.meanderAvailFrac() * availableSide(c, k, 1));
            wantNeg[k] = Math.min(want, p.meanderAvailFrac() * availableSide(c, k, -1));
        }
        double[] ampPos = smoothed(wantPos, 12), ampNeg = smoothed(wantNeg, 12);
        long h = mix(seed ^ (long) r.first() * 0x9E3779B97F4A7C15L);
        double phase = (h & 0xFFFF) / 65536.0 * Math.PI * 2;
        double wobble = ((h >>> 16) & 0xFFFF) / 65536.0, skew = (((h >>> 32) & 0xFFFF) / 65536.0) * Math.PI * 2;
        List<double[]> pts = new ArrayList<>(c.size);
        IntList src = new IntList(c.size);
        for (int k = 0; k < c.size; k++) {
            // Wavelength about 11 widths (Leopold and Wolman's 10 to 14), never under 30 blocks; it drifts slowly
            // so bends are not evenly spaced.
            double lambda = 11 * Math.max(2, c.width[k]) + 24;
            phase += 2 * Math.PI / lambda * (1 + 0.3 * Math.sin(k / lambda * 1.7 + wobble * 6.28));
            // A second harmonic skews each bend so it leans downstream, like real meander loops.
            double y = (Math.sin(phase) + 0.25 * Math.sin(2 * phase + skew)) / 1.25;
            double edge = Math.min(k, c.size - 1 - k);
            double taper = smoothstep(0, lambda * 0.5, edge);
            double off = (y >= 0 ? ampPos[k] : ampNeg[k]) * taper * y;
            int tol = cutTolerance(c, k);
            double x = c.x[k] - c.tz[k] * off, z = c.z[k] + c.tx[k] * off;
            int col = columnAt(x, z);
            // Back off toward the axis until the offset point is low enough to cut into and inside the region.
            for (int tries = 0; tries < 4 && (col < 0 || !allowed(col) && hy.footprint[col] < 0
                || hy.flood.fill[col] > floorAt(c.cell[k]) + tol); tries++) {
                off *= 0.5;
                x = c.x[k] - c.tz[k] * off; z = c.z[k] + c.tx[k] * off;
                col = columnAt(x, z);
            }
            pts.add(new double[]{x, z});
            src.add(c.cell[k]);
        }
        return resample(pts, src, r);
    }

    /** How much higher than the axis ground a meander may swing onto: rivers cut their banks, deeper ones more. */
    private int cutTolerance(Centerline c, int k) { return 2 + c.depth[k] / 2; }

    private static double[] smoothed(double[] v, int half) {
        double[] out = new double[v.length];
        for (int k = 0; k < v.length; k++) {
            double sum = 0; int cnt = 0;
            for (int j = Math.max(0, k - half); j <= Math.min(v.length - 1, k + half); j++) { sum += v[j]; cnt++; }
            out[k] = sum / cnt;
        }
        return out;
    }

    /** Distance across the valley floor on one side (+1 the tangent's +90 side) before the ground rises too far. */
    private double availableSide(Centerline c, int k, int side) {
        int fc = floorAt(c.cell[k]), tol = cutTolerance(c, k);
        double nx = -c.tz[k], nz = c.tx[k];
        int d = 1;
        for (; d <= 64; d++) {
            int j = columnAt(c.x[k] + side * nx * d, c.z[k] + side * nz * d);
            if (j < 0 || hy.flood.fill[j] > fc + tol || !hy.in.owned()[j]) break;
        }
        return d - 1;
    }

    // ---------------------------------------------------------------- raster

    private void rasterLakes(WaterPlan plan) {
        int[] shore = new int[n];
        for (int i = 0; i < n; i++) shore[i] = hy.footprint[i] >= 0 ? INF : 0;
        sweep(shore, 1);
        for (Lake l : hy.lakes) {
            if (!l.holdsWater()) continue;
            byte kind = l.kind == Lake.Kind.POOL ? WaterPlan.POOL : WaterPlan.LAKE;
            for (int k = 0; k < l.cells.length; k++) {
                if (!l.inFootprint(k)) continue;
                int c = l.cells[k];
                plan.kind[c] = kind;
                plan.level[c] = (short) l.level;
                plan.bed[c] = (short) Math.max(hy.height[c], l.level - lakeDepth(c, shore[c]));
                plan.feature[c] = l.id;
                field.add(c, ~l.id, -0.5f, 0, 0);
                if (shoreOf(l, c)) spreadShore(l, c);
            }
        }
    }

    /** Deepest a lake may be this far from its shore, so ponds stay shallow and no cave mouth opens in their floor. */
    private int lakeDepth(int c, int shore) {
        double slope = 0.2 + 0.35 * ValueNoise.at(w.x(c), w.z(c), 40, 0x3E91);
        return 1 + (int) (slope * shore + ValueNoise.at(w.x(c), w.z(c), 6, 0x52B7));
    }

    private boolean shoreOf(Lake l, int c) {
        for (int d = 0; d < 4; d++) {
            int j = neighbour(c % width, c / width, d);
            if (j >= 0 && hy.footprint[j] != l.id) return true;
        }
        return false;
    }

    private void spreadShore(Lake l, int c) {
        for (int dz = -Field.REACH; dz <= Field.REACH; dz++)
            for (int dx = -Field.REACH; dx <= Field.REACH; dx++) {
                int j = neighbourAt(c % width + dx, c / width + dz);
                if (j >= 0 && hy.footprint[j] != l.id) field.add(j, ~l.id, (float) Math.hypot(dx, dz) - 0.5f, 0, 0);
            }
    }

    private void rasterPins(WaterPlan plan) {
        long self = hy.in.regionId();
        for (Reach r : net.reaches) {
            Pin pin = null;
            int sample = 0;
            if (r.end == Reach.End.PIN) { pin = hy.in.pins().get(r.endTarget); sample = r.line.size - 1; }
            else if (r.start == Reach.Start.PIN_INFLOW) pin = hy.in.pins().get(r.startTarget);
            if (pin == null) continue;
            boolean outlet = pin.upstreamRegion() == self;
            int ox = outlet ? pin.ax() : pin.bx(), oz = outlet ? pin.az() : pin.bz();
            for (int k = -pin.halfWidth(); k <= pin.halfWidth(); k++) {
                int x = ox + pin.tx() * k, z = oz + pin.tz() * k;
                if (!w.contains(x, z)) continue;
                int i = w.index(x, z);
                if (!hy.in.owned()[i] || hy.isExistingWater(i) || hy.footprint[i] >= 0) continue;
                plan.kind[i] = WaterPlan.CHANNEL;
                plan.feature[i] = r.id;
                plan.sample[i] = sample;
            }
        }
    }

    private void rasterReaches(WaterPlan plan, float[] dist) {
        for (Reach r : net.reaches) {
            Centerline c = r.line;
            for (int k = 0; k < c.size; k++) {
                int k2 = Math.min(k + 1, c.size - 1);
                double rad = Math.max(c.width[k], c.width[k2]) / 2.0 + Field.REACH;
                double ax = c.x[k], az = c.z[k], bx = c.x[k2], bz = c.z[k2];
                int x0 = (int) Math.floor(Math.min(ax, bx) - rad), x1 = (int) Math.floor(Math.max(ax, bx) + rad);
                int z0 = (int) Math.floor(Math.min(az, bz) - rad), z1 = (int) Math.floor(Math.max(az, bz) + rad);
                double sx = bx - ax, sz = bz - az, sl = sx * sx + sz * sz;
                for (int z = z0; z <= z1; z++)
                    for (int x = x0; x <= x1; x++) {
                        if (!w.contains(x, z)) continue;
                        double px = x + 0.5 - ax, pz = z + 0.5 - az;
                        double t = sl > 0 ? clamp((px * sx + pz * sz) / sl, 0, 1) : 0;
                        double d = Math.hypot(px - t * sx, pz - t * sz), half = (c.width[k] + (c.width[k2] - c.width[k]) * t) / 2.0;
                        if (d <= half + Field.REACH) field.add(w.index(x, z), r.id, (float) (d - half), t < 0.5 ? k : k2, (float) (sx * pz - sz * px >= 0 ? d : -d));
                    }
            }
        }
        joinNatural(plan);
        mouth = new boolean[n];
        IntList mouths = new IntList(16);
        Arrays.fill(dist, Float.MAX_VALUE);
        for (int i = 0; i < n; i++) {
            if (plan.kind[i] != WaterPlan.NONE || narrowed[i]) continue;
            boolean allowed = allowed(i);
            if (!allowed && !opensMargin(i)) continue;
            int slot = channelAt(i);
            if (slot < 0) continue;
            Reach r = net.reaches.get(field.body[slot]);
            double half = r.line.width[field.sample[slot]] / 2.0;
            // The waterline wanders in and out, more on wide rivers, but never pinches a stream.
            double ragged = (ValueNoise.at(w.x(i), w.z(i), 3.5, 0x1C4B) - 0.6) * Math.min(2.4, 0.4 + 0.2 * half);
            if (edge(i) > Math.max(ragged, MIN_HALF - half)) continue;
            plan.kind[i] = WaterPlan.CHANNEL;
            plan.feature[i] = r.id;
            plan.sample[i] = field.sample[slot];
            side[i] = field.side[slot];
            dist[i] = Math.abs(side[i]);
            if (!allowed) { mouth[i] = true; mouths.add(i); }
        }
        // Ground lower than the natural water stays land, and so does any that leaned on it.
        for (boolean again = true; again; ) {
            again = false;
            for (int k = 0; k < mouths.size(); k++) {
                int i = mouths.get(k);
                if (!mouth[i] || !spills(plan, i, net.reaches.get(plan.feature[i]).endLevel)) continue;
                mouth[i] = false;
                plan.kind[i] = WaterPlan.NONE;
                plan.feature[i] = plan.sample[i] = -1;
                dist[i] = Float.MAX_VALUE;
                again = true;
            }
        }
    }

    /**
     * Whether a column we may not route through, close to a region border, lies between a stream's end and the natural
     * water it runs into. Both regions know that water and its level, so opening the way to it needs no agreement.
     */
    private boolean opensMargin(int i) {
        if (!hy.in.owned()[i] || hy.isExistingWater(i) || hy.footprint[i] >= 0 || foreign[i] != INF) return false;
        return meet(i) && (field.body[2 * i] == Field.NATURAL || field.body[2 * i + 1] == Field.NATURAL);
    }

    /**
     * Water that was there before joins in: beside the last stretch of each channel that runs into it, and across the
     * thin strips that part it from a lake at the same level.
     */
    private void joinNatural(WaterPlan plan) {
        int[] away = new int[n];
        for (int i = 0; i < n; i++) away[i] = hy.isExistingWater(i) ? 0 : INF;
        sweep(away, 1);
        IntList strips = new IntList(64);
        for (int i = 0; i < n; i++) {
            int body = field.body[2 * i];
            if (body == Field.NONE || away[i] == 0 || away[i] > Field.REACH) continue;
            if (body < 0) {
                Lake l = hy.lakes.get(~body);
                if (plan.kind[i] != WaterPlan.NONE || !allowed(i) || hy.height[i] > l.level + 2 || !naturalAt(i, away[i], l.level)
                    || Field.blend(field.edge[2 * i], away[i] - 0.5f) > 0) continue;
                plan.kind[i] = WaterPlan.LAKE;
                plan.level[i] = (short) l.level;
                plan.bed[i] = (short) Math.min(hy.height[i], l.level - 2);
                plan.feature[i] = l.id;
                strips.add(i);
                continue;
            }
            Reach r = net.reaches.get(body);
            if (joins(r, Field.NATURAL) && field.sample[2 * i] >= r.line.size - MOUTH && naturalAt(i, away[i], r.endLevel)) field.add(i, Field.NATURAL, away[i] - 0.5f, 0, 0);
        }
        // A strip beside lower dry ground stays land, and so does any that leaned on it.
        for (boolean again = true; again; ) {
            again = false;
            for (int k = 0; k < strips.size(); k++) {
                int i = strips.get(k);
                if (plan.kind[i] != WaterPlan.LAKE || !spills(plan, i, plan.level[i])) continue;
                plan.kind[i] = WaterPlan.NONE;
                again = true;
            }
        }
    }

    /** Whether dry ground beside the column is lower than its water would be. */
    private boolean spills(WaterPlan plan, int i, int level) {
        for (int d = 0; d < 4; d++) {
            int j = neighbourAt(i % width + Dirs.DX[d], i / width + Dirs.DZ[d]);
            if (j >= 0 && !isWaterColumn(plan, j) && hy.height[j] < level) return true;
        }
        return false;
    }

    /** Whether the nearest natural water, this many steps away, stands at the level. */
    private boolean naturalAt(int i, int steps, int level) {
        for (int dz = -steps; dz <= steps; dz++)
            for (int dx = Math.abs(dz) - steps; dx <= steps - Math.abs(dz); dx++) {
                int j = neighbourAt(i % width + dx, i / width + dz);
                if (j >= 0 && hy.isExistingWater(j) && hy.waterLevel(j) != level) return false;
            }
        return true;
    }

    /** Length of a channel's last stretch, which melts into the natural water it ends in. */
    private static final int MOUTH = 24;

    /** Half the narrowest stream. */
    private static final double MIN_HALF = 1.5;

    /** Distance of a column to the water's edge, negative in the water; bodies that meet melt together. */
    private float edge(int i) {
        return meet(i) ? Field.blend(field.edge[2 * i], field.edge[2 * i + 1]) : field.edge[2 * i];
    }

    /** Field slot of the channel a column belongs to: the nearest, but a river keeps its own water where a stream enters. -1 for none. */
    private int channelAt(int i) {
        int a = 2 * i, b = a + 1;
        if (field.body[a] == Field.NONE || field.body[a] < 0 && (!meet(i) || field.body[b] < 0)) return -1;
        if (field.body[a] < 0) return b;
        if (!meet(i) || field.body[b] < 0 || field.edge[b] > 0) return a;
        Reach r = net.reaches.get(field.body[a]);
        return r.end == Reach.End.JUNCTION && r.endTarget == field.body[b] ? b : a;
    }

    /** Whether the two bodies of water nearest a column run into each other. */
    private boolean meet(int i) {
        int a = field.body[2 * i], b = field.body[2 * i + 1];
        return b != Field.NONE && (a >= 0 && joins(net.reaches.get(a), b) || b >= 0 && joins(net.reaches.get(b), a));
    }

    private static boolean joins(Reach r, int body) {
        if (body >= 0) return r.end == Reach.End.JUNCTION && r.endTarget == body;
        if (body == Field.NATURAL) return r.end == Reach.End.SEA || r.end == Reach.End.WATER;
        return r.end == Reach.End.LAKE && r.endTarget == ~body || r.start == Reach.Start.LAKE_OUTLET && r.startTarget == ~body;
    }

    private boolean isWaterColumn(WaterPlan plan, int j) {
        return plan.isWater(j) || hy.isExistingWater(j) || foreign[j] != INF;
    }

    private void ceilings(WaterPlan plan) {
        for (Reach r : net.reaches) Arrays.fill(r.line.ceiling, INF);
        for (int i = 0; i < n; i++) {
            if (plan.kind[i] != WaterPlan.CHANNEL || mouth[i]) continue;
            Centerline c = net.reaches.get(plan.feature[i]).line;
            int s = plan.sample[i], cx = i % width, cz = i / width;
            for (int d = 0; d < 4; d++) {
                int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                int j = nz * width + nx;
                if (!isWaterColumn(plan, j)) c.ceiling[s] = Math.min(c.ceiling[s], hy.bankHeight[j]);
            }
        }
    }

    private int startCap(Reach r) {
        return switch (r.start) {
            case LAKE_OUTLET -> hy.lakes.get(r.startTarget).holdsWater() ? hy.lakes.get(r.startTarget).level : INF;
            case PIN_INFLOW -> r.startLevel;
            default -> INF;
        };
    }

    /**
     * Samples below a lake outlet that stay at the lake's level when the banks allow: the lake narrows into its river
     * and the first drop comes a few widths downstream, not as a slot in the rim. Zero for other reaches.
     */
    private static int calm(Reach r) {
        return r.start == Reach.Start.LAKE_OUTLET && r.line.size > 0 ? Math.max(6, (int) Math.ceil(2 * r.line.width[0])) : 0;
    }

    /** How far below its lowest bank a channel prefers its water: 1 for streams, up to 3 for wide rivers. */
    private static int inset(double width) { return width >= 14 ? 3 : width >= 6 ? 2 : 1; }

    /** Running minimum downstream, then clamp up to terminal levels upstream. */
    private void solveLevels(List<Conflict> conflicts) {
        List<Reach> rs = net.reaches;
        int[] topo = net.topo;
        // Drained lakes pass the lowest inlet level through to their outlet, like a junction.
        int[] drainedLevel = new int[hy.lakes.size()];
        Arrays.fill(drainedLevel, INF);
        for (int t : topo) {
            Reach r = rs.get(t);
            Centerline c = r.line;
            int start = startCap(r);
            if (r.start == Reach.Start.JUNCTION) {
                int m = INF;
                for (int u = 0; u < r.upstream.size(); u++) {
                    Centerline uc = rs.get(r.upstream.get(u)).line;
                    m = Math.min(m, uc.level[uc.size - 1]);
                }
                start = Math.min(start, m);
            }
            if (r.start == Reach.Start.LAKE_OUTLET && !hy.lakes.get(r.startTarget).holdsWater())
                start = Math.min(start, drainedLevel[r.startTarget]);
            int level = start;
            for (int k = 0; k < c.size; k++) {
                // Soft: rivers sit below their banks, as if they had cut down for a long time. Fixed levels
                // downstream may still raise the water up to the hard ceiling in the pass below.
                int ceiling = c.ceiling[k] >= INF ? INF : c.ceiling[k] - (k < calm(r) ? 0 : inset(c.width[k]));
                level = Math.min(level, ceiling);
                c.level[k] = level;
            }
            // Samples before the first bank (a head at the window edge) take the first real level.
            int first = 0;
            while (first < c.size && c.level[first] >= INF) first++;
            int fill = first < c.size ? c.level[first] : hy.flood.fill[c.cell[0]];
            for (int k = 0; k < first; k++) c.level[k] = fill;
            if (r.end == Reach.End.LAKE && !hy.lakes.get(r.endTarget).holdsWater())
                drainedLevel[r.endTarget] = Math.min(drainedLevel[r.endTarget], c.level[c.size - 1]);
        }
        for (int k = topo.length - 1; k >= 0; k--) {
            Reach r = rs.get(topo[k]);
            Centerline c = r.line;
            int target = switch (r.end) {
                case JUNCTION -> rs.get(r.endTarget).line.level[0];
                case LAKE -> hy.lakes.get(r.endTarget).holdsWater() ? hy.lakes.get(r.endTarget).level : -INF;
                case SEA, WATER, PIN -> r.endLevel;
                case SINK -> -INF;
            };
            for (int s = c.size - 1; s >= 0 && c.level[s] < target; s--) {
                int cap = s == 0 ? Math.min(c.ceiling[0], startCap(r)) : c.ceiling[s];
                if (cap < target) { conflicts.add(new Conflict(r.id, s, target, cap, r.end)); break; }
                c.level[s] = target;
            }
        }
    }

    /**
     * Drops side columns from channel footprints where keeping them would hurt: a column that would be cut more than
     * bankCutLimit above the water (a gorge wall where a wide channel brushes a cliff or plateau), and a column beside
     * a bank too low for a fixed level the reach must reach downstream (a pin, the sea, existing water). Centerline and
     * pin-section columns always stay. Returns how many columns were dropped; the caller rasterizes again.
     */
    private int narrow(WaterPlan plan, float[] dist, List<Conflict> conflicts) {
        int[] target = new int[net.reaches.size()];
        Arrays.fill(target, -INF);
        for (Conflict c : conflicts) if (c.end() != Reach.End.LAKE) target[c.reach()] = Math.max(target[c.reach()], c.terminalLevel());
        int dropped = 0;
        for (int i = 0; i < n; i++) {
            if (plan.kind[i] != WaterPlan.CHANNEL || narrowed[i] || dist[i] == Float.MAX_VALUE) continue;
            Centerline c = net.reaches.get(plan.feature[i]).line;
            int s = plan.sample[i];
            if (s < 0 || c.cell[s] == i || dist[i] < 0.75) continue;
            int level = c.level[s];
            boolean gorge = hy.height[i] - level > p.bankCutLimit();
            int need = target[plan.feature[i]];
            if (gorge || level < need && lowBankBeside(plan, i, need)) { narrowed[i] = true; dropped++; }
        }
        return dropped;
    }

    private boolean lowBankBeside(WaterPlan plan, int i, int level) {
        int cx = i % width, cz = i / width;
        for (int d = 0; d < 4; d++) {
            int j = neighbour(cx, cz, d);
            if (j >= 0 && !isWaterColumn(plan, j) && hy.bankHeight[j] < level) return true;
        }
        return false;
    }

    /** Rivers normally narrower than this, on ground at least this steep, run in pools and falls instead. */
    private static final double STREAM = 6, STEEP = 0.45;

    /**
     * Wears each reach's water surface down to a gentle slope, downstream first: single steps with calm water between
     * them, cut deeper the bigger the river, and unbroken across junctions. Steep streams gather their drop into falls
     * of 2 to 6 blocks with level pools between them ({@link #shallows} slopes the low ones), as mountain streams do. Only lowers levels (never above a
     * ceiling, monotone kept); pin inflows and the calm water below a lake keep theirs.
     */
    private void shapeDrops() {
        for (int t = net.topo.length - 1; t >= 0; t--) {
            Reach r = net.reaches.get(net.topo[t]);
            Centerline c = r.line;
            // The river goes on past a junction, so the slope does too.
            Centerline down = r.end == Reach.End.JUNCTION ? net.reaches.get(r.endTarget).line : null;
            int lock = r.start == Reach.Start.PIN_INFLOW ? (int) Math.ceil(2 * c.width[0]) + 4 : calm(r);
            int[] solved = c.level.clone();
            for (int k = c.size - (down == null ? 2 : 1); k >= lock; k--) {
                double usual = Hydraulics.width(p, c.q[k]);
                int a = Math.max(0, k - 8), b = Math.min(c.size - 1, k + 8), below = levelAt(c, down, k + 1);
                if (usual < STREAM && solved[a] - solved[b] >= STEEP * Math.max(4, b - a)) {
                    int fall = 2 + (int) (5 * ValueNoise.at(w.x(c.cell[k]), w.z(c.cell[k]), 5, 0x2F6B));
                    c.level[k] = solved[k] - below < fall ? below : solved[k];
                } else {
                    int next = levelAt(c, down, k + 10 + (int) (0.5 * usual)) + 1, cut = (int) Math.min(12, 3 + 0.7 * usual);
                    c.level[k] = Math.max(below, Math.max(solved[k] - cut, Math.min(solved[k], next)));
                }
            }
        }
    }

    private static int levelAt(Centerline c, Centerline down, int k) {
        if (k < c.size) return c.level[k];
        return down == null ? c.level[c.size - 1] : down.level[Math.min(down.size - 1, k - c.size)];
    }

    /**
     * A channel column's water level: that of its own sample or one a little further down, more so in the middle, so a
     * step curves across the river, leaning a little to one side, instead of running straight. Never higher than its sample's.
     */
    private int stepLevel(Centerline c, int s, int i, double u) {
        double bow = Math.min(2, 0.2 * c.width[s]) * (1 - u * u);
        double lean = (ValueNoise.at(w.x(i), w.z(i), 11, 0x6D13) - 0.5) * Math.min(3, 0.3 * c.width[s]);
        return c.level[Math.min(c.size - 1, s + (int) Math.max(0, Math.round(bow + lean)))];
    }

    /** An inlet that cannot reach its lake's level lowers the lake (L only ever decreases, so this terminates). */
    private int lowerLakes(List<Conflict> conflicts) {
        int lowered = 0;
        for (Conflict cf : conflicts) {
            if (cf.end != Reach.End.LAKE) continue;
            Lake lake = hy.lakes.get(net.reaches.get(cf.reach).endTarget);
            int floor = hy.height[lake.lowest];
            int next = Math.max(floor, cf.ceiling);
            if (next < lake.level) {
                lake.level = next;
                if (lake.level - floor < p.poolMinDepth()) { lake.kind = Lake.Kind.SINK; lake.level = floor; }
                else if (lake.kind == Lake.Kind.OPEN && lake.level - floor < p.lakeMinDepth()) lake.kind = Lake.Kind.POOL;
                lowered++;
            }
        }
        return lowered;
    }

    // ---------------------------------------------------------------- columns

    private void finish(WaterPlan plan, float[] dist) {
        shapeDrops();
        for (int i = 0; i < n; i++) {
            if (plan.kind[i] != WaterPlan.CHANNEL) continue;
            Centerline c = net.reaches.get(plan.feature[i]).line;
            int s = plan.sample[i];
            double half = Math.max(0.75, c.width[s] / 2.0);
            double u = dist[i] == Float.MAX_VALUE ? 0 : Math.copySign(clamp(1 + edge(i) / half, 0, 1), side[i]);
            int level = dist[i] == Float.MAX_VALUE ? c.level[s] : stepLevel(c, s, i, u);
            if (mouth[i]) level = net.reaches.get(plan.feature[i]).endLevel;
            Section x = Section.at(u, c.bend[s]);
            int colDepth = Math.max(1, (int) Math.round(c.depth[s] * x.depthMul()));
            plan.level[i] = (short) level;
            plan.bed[i] = (short) Math.min(hy.height[i], level - colDepth);
            plan.flowDir[i] = Current.angle(c.tx[s], c.tz[s]);
            plan.flowSpeed[i] = (byte) Math.min(255, Math.round(c.velocity[s] * x.speedMul() / p.vMax() * 255));
        }
        lowerRises(plan);
        keepBeside(plan, dist);
        for (Reach r : net.reaches) plungePools(plan, r);
        shallows(plan);
        bankCuts(plan);
        Current.solve(hy, plan);
    }

    /** A channel passing natural water that stands higher leaves ground between them: that water stays where it was. */
    private void keepBeside(WaterPlan plan, float[] dist) {
        for (int i = 0; i < n; i++) {
            if (plan.kind[i] != WaterPlan.CHANNEL || dist[i] == Float.MAX_VALUE || dist[i] < 0.75) continue;
            boolean beside = false, holds = true;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0) continue;
                beside |= hy.isExistingWater(j) && hy.waterLevel(j) > plan.level[i];
                holds &= !plan.isWater(j) || plan.level[j] <= hy.bankHeight[i];
            }
            if (beside && holds) { plan.kind[i] = WaterPlan.NONE; narrowed[i] = true; }
        }
    }

    /** Lowest drop that is a waterfall, landing in a pool; the water runs down lower ones over shallows. */
    private static final int PLUNGE_FALL = 4;
    /** Blocks a one-block drop runs over (vanilla water thins out over 7), and blocks per block of drop in higher ones. */
    private static final int RIFFLE = 6, CHUTE = 2;
    /** Furthest running water may be from the still water that feeds it; the carver looks no further (Carver.PATCH_MARGIN). */
    private static final int MAX_RUN = 10;

    /**
     * Turns every drop lower than a waterfall into a slope of running water. The end of the upper water gets a bed
     * right under its surface, in stairs for drops of 2 and 3, and no still water, so vanilla's own flowing water
     * slopes down over it. Its banks already hold the higher level. Long runs get a pool now and then.
     */
    private void shallows(WaterPlan plan) {
        short[] level = plan.level.clone();
        int[] dist = new int[n], low = new int[n];
        Arrays.fill(dist, INF);
        IntList queue = new IntList();
        for (int i = 0; i < n; i++) {
            if (!canRunShallow(plan, i)) continue;
            int lowest = level[i];
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d), water = j < 0 ? Integer.MIN_VALUE : waterLevel(plan, j);
                if (water != Integer.MIN_VALUE) lowest = Math.min(lowest, water);
            }
            if (lowest == level[i] || level[i] - lowest >= PLUNGE_FALL) continue;
            dist[i] = 0;
            low[i] = lowest;
            queue.add(i);
        }
        for (int head = 0; head < queue.size(); head++) {
            int i = queue.get(head), drop = level[i] - low[i];
            plan.level[i] = plan.bed[i] = (short) (drop == 1 ? low[i] : low[i] + dist[i] / CHUTE);
            if (dist[i] + 1 >= (drop == 1 ? RIFFLE : CHUTE * drop)) continue;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0 || dist[j] != INF || level[j] != level[i] || !canRunShallow(plan, j)) continue;
                dist[j] = dist[i] + 1;
                low[j] = low[i];
                queue.add(j);
            }
        }
        while (restPools(plan, level, queue)) { }
        fillDry(plan, queue);
    }

    /**
     * Running water loses one of its 8 steps per block and starts over where it falls, as in vanilla. Shallows it does
     * not reach would lie dry in the middle of the stream, so they hold still water as low as the water beside them.
     */
    private void fillDry(WaterPlan plan, IntList shallow) {
        int[] amount = new int[n];
        boolean[] lowered = new boolean[n];
        IntList queue = new IntList();
        for (int k = 0; k < shallow.size(); k++) {
            int i = shallow.get(k);
            if (plan.level[i] != plan.bed[i]) continue;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0 || plan.isWater(j) && plan.level[j] == plan.bed[j]) continue;
                int water = waterLevel(plan, j);
                if (water > plan.level[i]) amount[i] = Math.max(amount[i], water == plan.level[i] + 1 ? 7 : 8);
            }
            if (amount[i] > 0) queue.add(i);
        }
        for (int head = 0; head < queue.size(); head++) {
            int i = queue.get(head);
            if (amount[i] < 2) continue;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0 || !plan.isWater(j) || plan.level[j] != plan.bed[j] || plan.level[j] > plan.level[i]) continue;
                int reached = plan.level[j] == plan.level[i] ? amount[i] - 1 : 8;
                if (reached <= amount[j]) continue;
                amount[j] = reached;
                queue.add(j);
            }
        }
        for (int k = 0; k < shallow.size(); k++) {
            int i = shallow.get(k);
            if (plan.level[i] == plan.bed[i] && amount[i] == 0) { plan.bed[i]--; lowered[i] = true; queue.add(i); }
        }
        for (boolean again = true; again; ) {
            again = false;
            for (int k = 0; k < shallow.size(); k++) { // pools left standing over what was lowered, unless they feed a run
                int i = shallow.get(k);
                if (plan.level[i] != plan.bed[i] && !lowered[i] && besideLower(plan, i, plan.level[i]) && !feedsRun(plan, i)) {
                    lowered[i] = true;
                    queue.add(i);
                }
            }
            for (int head = 0; head < queue.size(); head++) {
                int i = queue.get(head);
                if (amount[i] > 0) continue;
                int lowest = plan.level[i], floor = -INF;
                for (int d = 0; d < 4; d++) {
                    int j = neighbour(i % width, i / width, d), water = j < 0 ? Integer.MIN_VALUE : waterLevel(plan, j);
                    if (water == Integer.MIN_VALUE) continue;
                    lowest = Math.min(lowest, water);
                    if (flowsTo(plan, i, j)) floor = Math.max(floor, water);
                }
                int level = Math.max(lowest, floor);
                if (level >= plan.level[i]) continue;
                plan.level[i] = (short) level;
                plan.bed[i] = (short) Math.min(plan.bed[i], level - 1);
                again = true;
            }
        }
    }

    private boolean canRunShallow(WaterPlan plan, int i) { return plan.kind[i] == WaterPlan.CHANNEL && allowed(i); }

    private boolean feedsRun(WaterPlan plan, int i) {
        for (int d = 0; d < 4; d++) {
            int j = neighbour(i % width, i / width, d);
            if (j >= 0 && plan.isWater(j) && plan.level[j] == plan.bed[j] && plan.level[j] < plan.level[i]) return true;
        }
        return false;
    }

    /** Whether still water lies lower beside a column: a pool there would stand over it as a lump. */
    private boolean besideLower(WaterPlan plan, int i, int level) {
        for (int d = 0; d < 4; d++) {
            int j = neighbour(i % width, i / width, d);
            if (j < 0 || plan.isWater(j) && plan.level[j] == plan.bed[j]) continue;
            int water = waterLevel(plan, j);
            if (water != Integer.MIN_VALUE && water < level) return true;
        }
        return false;
    }

    /** Gives shallows too far from still water their own back. Returns whether there were any. */
    private boolean restPools(WaterPlan plan, short[] level, IntList shallow) {
        int[] run = new int[n];
        Arrays.fill(run, INF);
        IntList queue = new IntList();
        for (int k = 0; k < shallow.size(); k++) {
            int i = shallow.get(k);
            if (plan.level[i] != plan.bed[i]) continue;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0 || plan.isWater(j) && plan.level[j] == plan.bed[j]) continue;
                int water = waterLevel(plan, j);
                if (water != Integer.MIN_VALUE && water > plan.level[i]) { run[i] = 1; queue.add(i); break; }
            }
        }
        for (int head = 0; head < queue.size(); head++) {
            int i = queue.get(head);
            for (int d = 0; d < 4; d++) {
                int j = neighbour(i % width, i / width, d);
                if (j < 0 || run[j] != INF || !plan.isWater(j) || plan.level[j] != plan.bed[j] || plan.level[j] > plan.level[i]) continue;
                run[j] = run[i] + 1;
                queue.add(j);
            }
        }
        boolean any = false;
        for (int k = 0; k < shallow.size(); k++) {
            int i = shallow.get(k);
            if (plan.level[i] != plan.bed[i] || run[i] <= MAX_RUN || run[i] > MAX_RUN + 2 || besideLower(plan, i, level[i])) continue;
            plan.level[i] = level[i];
            plan.bed[i] = (short) Math.min(hy.height[i], level[i] - 1);
            any = true;
        }
        return any;
    }

    /**
     * Rounds out a deep basin at the foot of each fall. The pool only takes ground that stands at least as high as its
     * water on every side (I3), and keeps a wall between itself and the water above.
     */
    private void plungePools(WaterPlan plan, Reach r) {
        Centerline c = r.line;
        IntList queue = new IntList();
        for (int k = 0; k + 2 < c.size; k++) {
            int fall = c.level[k] - c.level[k + 1], level = c.level[k + 1], foot = k + 2;
            if (fall < PLUNGE_FALL) continue;
            double radius = Math.min(6, 2 + 0.4 * fall + 0.3 * c.width[foot]), cx = c.x[foot], cz = c.z[foot];
            int x0 = Math.max(1, (int) (cx - radius - 1)), x1 = Math.min(width - 2, (int) (cx + radius + 1));
            int z0 = Math.max(1, (int) (cz - radius - 1)), z1 = Math.min(w.depth() - 2, (int) (cz + radius + 1));
            queue.clear();
            for (int z = z0; z <= z1; z++)
                for (int x = x0; x <= x1; x++) {
                    int i = z * width + x;
                    if (plan.kind[i] == WaterPlan.CHANNEL && plan.level[i] == level && poolDepth(i, cx, cz, radius, fall) > 0) queue.add(i);
                }
            for (int head = 0; head < queue.size(); head++) {
                int i = queue.get(head);
                plan.bed[i] = (short) Math.min(plan.bed[i], level - poolDepth(i, cx, cz, radius, fall));
                for (int d = 0; d < 4; d++) {
                    int j = neighbour(i % width, i / width, d);
                    if (j < 0 || plan.kind[j] != WaterPlan.NONE || !allowed(j) || narrowed[j] || hy.isExistingWater(j)) continue;
                    if (poolDepth(j, cx, cz, radius, fall) <= 0 || hy.height[j] < level || !encloses(plan, j, level)) continue;
                    plan.kind[j] = WaterPlan.CHANNEL;
                    plan.feature[j] = r.id;
                    plan.sample[j] = foot;
                    plan.level[j] = (short) level;
                    plan.bed[j] = (short) (level - 1);
                    plan.flowDir[j] = plan.flowDir[i];
                    plan.flowSpeed[j] = plan.flowSpeed[i];
                    queue.add(j);
                }
            }
        }
    }

    /** Depth of a plunge pool at a column: deepest at the foot of the fall, zero outside its ragged rim. */
    private int poolDepth(int i, double cx, double cz, double radius, int fall) {
        double d = Math.hypot(i % width + 0.5 - cx, i / width + 0.5 - cz) / (radius * (0.7 + 0.6 * ValueNoise.at(w.x(i), w.z(i), 3, 0x4C2F)));
        return d >= 1 ? 0 : Math.max(1, (int) Math.round(Math.min(5, 1.5 + 0.4 * fall) * (1 - d * d)));
    }

    /** Whether everything beside a column holds water at the level: ground as high, or water standing exactly there. */
    private boolean encloses(WaterPlan plan, int i, int level) {
        for (int d = 0; d < 4; d++) {
            int j = neighbour(i % width, i / width, d);
            if (j < 0) return false;
            int water = waterLevel(plan, j);
            if (water == Integer.MIN_VALUE ? hy.bankHeight[j] < level : water != level) return false;
        }
        return true;
    }

    /** A column never stands above one upstream of it (V5). Only lowers levels, so it ends. */
    private void lowerRises(WaterPlan plan) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < n; i++) if (plan.kind[i] == WaterPlan.CHANNEL && lowerDownstream(plan, i)) changed = true;
        }
    }

    /** Lowers channel neighbours downstream of {@code i} that stand above it: those are rises, never steps (V5). */
    private boolean lowerDownstream(WaterPlan plan, int i) {
        int cx = i % width, cz = i / width, level = plan.level[i];
        boolean changed = false;
        for (int d = 0; d < 4; d++) {
            int j = neighbour(cx, cz, d);
            if (j < 0 || plan.level[j] <= level || !flowsTo(plan, i, j)) continue;
            plan.level[j] = (short) level;
            plan.bed[j] = (short) Math.min(plan.bed[j], level - 1);
            changed = true;
        }
        return changed;
    }

    /** Channel cell {@code b} lies downstream of channel cell {@code a}: later on the same reach, or on the reach it joins. */
    private boolean flowsTo(WaterPlan plan, int a, int b) {
        if (plan.kind[a] != WaterPlan.CHANNEL || plan.kind[b] != WaterPlan.CHANNEL) return false;
        int ra = plan.feature[a], rb = plan.feature[b];
        if (ra == rb) return plan.sample[b] > plan.sample[a];
        Reach r = net.reaches.get(ra);
        return r.end == Reach.End.JUNCTION && r.endTarget == rb;
    }

    private int neighbour(int cx, int cz, int d) { return neighbourAt(cx + Dirs.DX[d], cz + Dirs.DZ[d]); }

    /** Water level of a column (ours, existing or the neighbour's pin water), or MIN_VALUE when dry. */
    private int waterLevel(WaterPlan plan, int j) {
        if (plan.isWater(j) && hy.in.owned()[j]) return plan.level[j];
        if (hy.isExistingWater(j)) return hy.waterLevel(j);
        if (foreign[j] != INF) return foreign[j];
        return Integer.MIN_VALUE;
    }

    private int neighbourAt(int x, int z) { return x < 0 || z < 0 || x >= width || z >= w.depth() ? -1 : z * width + x; }

    /** Furthest a bank is graded back from the water, and the blocks over which grading fades in from ground it may not cut. */
    private static final int BANK_REACH = 26, BORDER_FADE = 8;
    /** Ground this close to the water counts as bank even uncut, so caves in it are closed. */
    private static final int BANK_FIRM = 6;

    /** Ground that may be cut into a bank: any dry land of ours or, close to the border, of the next region. */
    private boolean bankable(int i, int[] outside) {
        return outside[i] < Seam.REACH && hy.footprint[i] < 0 && foreign[i] == INF && !hy.isExistingWater(i);
    }

    /** Steps to the nearest column whose ownership is {@code owned}. */
    private int[] stepsTo(boolean owned) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = hy.in.owned()[i] == owned ? 0 : INF;
        sweep(v, 1);
        return v;
    }

    /**
     * Grades the banks of all our water into the land: a flat shoulder at the water, a slope that steepens and then
     * rounds off into the natural ground, wider the higher the land stands. The shape comes from the smoothed land and
     * is smoothed again, so its blocks form long level ledges; how steep it is drifts along the river. Cuts only, and
     * never so low that neighbouring water would lose its bank (I3, I8). Banks run on over a region border as if it
     * were not there; {@link Seam} joins them with what the next region wants there.
     */
    private void bankCuts(WaterPlan plan) {
        int depth = w.depth();
        int[] source = nearestWater(plan);
        int[] outside = stepsTo(true), border = stepsTo(false);
        float[] relief = relief(plan, source, outside);
        int[] inside = insideDistance(outside);
        seam = new long[n];
        int[] support = support(plan);
        boolean[] sheet = stepSheets(plan);
        float[] land = new float[n];
        for (int i = 0; i < n; i++) land[i] = hy.height[i];
        float[] shape = land.clone();
        smooth(land, 3);
        smooth(land, 3);
        boolean[] graded = new boolean[n];
        for (int z = 0, i = 0; z < depth; z++)
            for (int x = 0; x < width; x++, i++) {
                int s = source[i];
                if (s < 0) continue;
                int base = waterTop(plan, s);
                if (s == i) { shape[i] = base; continue; }
                if (plan.kind[i] != WaterPlan.NONE || !bankable(i, outside)) continue;
                double wide = plan.kind[s] == WaterPlan.CHANNEL ? net.reaches.get(plan.feature[s]).line.width[plan.sample[s]] : 10;
                double spread = 0.5 + 1.1 * ValueNoise.at(w.x0() + x, w.z0() + z, 34, 0x71D5);
                double reach = Math.min(BANK_REACH, 4 + 0.6 * wide + spread * relief[i]) * Math.min(1, inside[i] / (double) BORDER_FADE);
                double d = Math.hypot(x - s % width, z - s / width), shelf = 1 + Math.min(2, wide / 8) + 5 * Math.max(0, ValueNoise.at(w.x0() + x, w.z0() + z, 20, 0x5A17) - 0.5);
                if (d >= reach) continue;
                double q = Math.clamp((d - shelf) / Math.max(1, reach - shelf), 0, 1);
                graded[i] = true;
                shape[i] = (float) (base + Math.max(0, land[i] - base) * q * q * (3 - 2 * q));
            }
        smooth(shape, 1);
        smooth(shape, 1);
        for (int i = 0; i < n; i++) {
            int s = source[i];
            if (s < 0 || plan.kind[i] != WaterPlan.NONE || !bankable(i, outside)) continue;
            int floor = Math.max(support[i], protect(plan, i, sheet));
            if (border[i] <= Seam.REACH) seam[i] = Seam.pack(hy.height[i], hy.height[i], floor);
            if (hy.height[i] <= waterTop(plan, s)) continue;
            boolean firm = Math.hypot(i % width - s % width, i / width - s / width) <= BANK_FIRM;
            if (!graded[i] && !firm) continue;
            int top = Math.max(Math.max(waterTop(plan, s), Math.round(shape[i])), floor);
            if (!graded[i] || hy.height[i] <= top) {
                if (!firm) continue;
                top = hy.height[i];
            }
            if (seam[i] != Seam.NONE) seam[i] = Seam.bank(hy.height[i], top, floor);
            if (!hy.in.owned()[i]) continue;
            plan.kind[i] = WaterPlan.BANK;
            plan.level[i] = (short) top;
        }
    }

    /** Box blur over a square of side 2r + 1. */
    private void smooth(float[] v, int r) {
        int depth = w.depth(), side = 2 * r + 1;
        float[] rows = new float[n];
        for (int z = 0; z < depth; z++) {
            double sum = 0;
            for (int k = -r; k <= r; k++) sum += v[z * width + Math.clamp(k, 0, width - 1)];
            for (int x = 0; x < width; x++) {
                rows[z * width + x] = (float) (sum / side);
                sum += v[z * width + Math.min(width - 1, x + r + 1)] - v[z * width + Math.max(0, x - r)];
            }
        }
        for (int x = 0; x < width; x++) {
            double sum = 0;
            for (int k = -r; k <= r; k++) sum += rows[Math.clamp(k, 0, depth - 1) * width + x];
            for (int z = 0; z < depth; z++) {
                v[z * width + x] = (float) (sum / side);
                sum += rows[Math.min(depth - 1, z + r + 1) * width + x] - rows[Math.max(0, z - r) * width + x];
            }
        }
    }

    /** Index of a nearby planned water column per dry column within bank reach, spread outward from the water; -1 elsewhere. */
    private int[] nearestWater(WaterPlan plan) {
        int[] source = new int[n];
        Arrays.fill(source, -1);
        IntList queue = new IntList();
        for (int i = 0; i < n; i++) if (plan.isWater(i)) { source[i] = i; queue.add(i); }
        for (int head = 0; head < queue.size(); head++) {
            int c = queue.get(head), s = source[c], cx = c % width, cz = c / width;
            for (int d = 0; d < 8; d++) {
                int j = neighbourAt(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
                if (j < 0 || source[j] >= 0 || isWaterColumn(plan, j)) continue;
                if (Math.hypot(j % width - s % width, j / width - s / width) > BANK_REACH) continue;
                source[j] = s;
                queue.add(j);
            }
        }
        return source;
    }

    /** Mean height of the ground above its nearest water, over dry columns within 5 blocks. */
    private float[] relief(WaterPlan plan, int[] source, int[] outside) {
        int r = 5, depth = w.depth(), stride = width + 1;
        double[] sum = new double[stride * (depth + 1)];
        int[] count = new int[stride * (depth + 1)];
        for (int z = 0, i = 0; z < depth; z++) {
            double row = 0;
            int rowCount = 0;
            for (int x = 0; x < width; x++, i++) {
                if (source[i] >= 0 && source[i] != i && outside[i] < Seam.REACH) {
                    row += Math.max(0, hy.height[i] - plan.level[source[i]]);
                    rowCount++;
                }
                sum[(z + 1) * stride + x + 1] = sum[z * stride + x + 1] + row;
                count[(z + 1) * stride + x + 1] = count[z * stride + x + 1] + rowCount;
            }
        }
        float[] out = new float[n];
        for (int z = 0, i = 0; z < depth; z++)
            for (int x = 0; x < width; x++, i++) {
                if (source[i] < 0 || source[i] == i) continue;
                int a = Math.max(0, z - r) * stride, b = Math.min(depth, z + r + 1) * stride;
                int c = Math.max(0, x - r), e = Math.min(width, x + r + 1);
                int k = count[b + e] - count[a + e] - count[b + c] + count[a + c];
                if (k > 0) out[i] = (float) ((sum[b + e] - sum[a + e] - sum[b + c] + sum[a + c]) / k);
            }
        return out;
    }

    /** Steps to the nearest column our bank cuts may not take, up to {@link #BORDER_FADE}; lakes and channels count as inside. */
    private int[] insideDistance(int[] outside) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = hy.footprint[i] >= 0 || bankable(i, outside) ? BORDER_FADE : 0;
        sweep(v, 1);
        return v;
    }

    /** Highest block of a planned water column, with the water running over a shallow. */
    private static int waterTop(WaterPlan plan, int i) { return plan.level[i] + (plan.level[i] == plan.bed[i] ? 1 : 0); }

    /** Lowest top a column needs to hold up nearby water: its level beside it, one less per block further away. */
    private int[] support(WaterPlan plan) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) {
            int level = waterLevel(plan, i);
            v[i] = level == Integer.MIN_VALUE ? INF : -(plan.isWater(i) ? waterTop(plan, i) + 1 : level + 1);
        }
        sweep(v, 1);
        for (int i = 0; i < n; i++) v[i] = -v[i];
        return v;
    }

    /** Two-pass distance sweep over the four faces: v = min(v, neighbour + step). */
    private void sweep(int[] v, int step) {
        for (int i = 0; i < n; i++) {
            if (i % width > 0) v[i] = Math.min(v[i], v[i - 1] + step);
            if (i >= width) v[i] = Math.min(v[i], v[i - width] + step);
        }
        for (int i = n - 1; i >= 0; i--) {
            if (i % width < width - 1) v[i] = Math.min(v[i], v[i + 1] + step);
            if (i < n - width) v[i] = Math.min(v[i], v[i + width] + step);
        }
    }

    private boolean bordersOtherRegion(int i) {
        int cx = i % width, cz = i / width;
        for (int d = 0; d < 4; d++) {
            int j = neighbour(cx, cz, d);
            if (j >= 0 && !hy.in.owned()[j]) return true;
        }
        return false;
    }

    /**
     * Our water cells that carry vanilla's flowing sheet one block above their surface: those within 7 face steps,
     * through water at the same level, of a cell with higher water beside it (a step, cascade or fall landing). The
     * sheet spreads onto any bank as high as the pool, so banks beside it must stay a block higher.
     */
    private boolean[] stepSheets(WaterPlan plan) {
        int[] dist = new int[n];
        Arrays.fill(dist, Integer.MAX_VALUE);
        IntList queue = new IntList();
        for (int i = 0; i < n; i++) {
            if (!plan.isWater(i)) continue;
            int cx = i % width, cz = i / width;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(cx, cz, d);
                if (j >= 0 && waterLevel(plan, j) > plan.level[i]) { dist[i] = 0; queue.add(i); break; }
            }
        }
        boolean[] sheet = new boolean[n];
        for (int head = 0; head < queue.size(); head++) {
            int c = queue.get(head), cx = c % width, cz = c / width;
            sheet[c] = true;
            if (dist[c] >= 7) continue;
            for (int d = 0; d < 4; d++) {
                int j = neighbour(cx, cz, d);
                if (j < 0 || dist[j] != Integer.MAX_VALUE || !plan.isWater(j) || plan.level[j] != plan.level[c]) continue;
                dist[j] = dist[c] + 1;
                queue.add(j);
            }
        }
        return sheet;
    }

    /** The lowest a bank may be cut: the highest water beside it, one more beside a step's flowing sheet. */
    private int protect(WaterPlan plan, int i, boolean[] sheet) {
        int cx = i % width, cz = i / width, m = Integer.MIN_VALUE;
        for (int d = 0; d < 4; d++) {
            int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
            if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
            int j = nz * width + nx;
            if (plan.isWater(j)) m = Math.max(m, Math.max(waterTop(plan, j), plan.level[j] + (sheet[j] ? 1 : 0)));
            else if (hy.isExistingWater(j)) m = Math.max(m, hy.waterLevel(j));
            else if (foreign[j] != INF) m = Math.max(m, foreign[j]);
        }
        return m;
    }

    // ---------------------------------------------------------------- util

    static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }

    static double smoothstep(double a, double b, double x) {
        double t = clamp((x - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
