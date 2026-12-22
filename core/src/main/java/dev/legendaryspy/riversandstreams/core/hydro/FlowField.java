package dev.legendaryspy.riversandstreams.core.hydro;

import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * D8 flow directions on the filled surface and a topological order for discharge accumulation
 * (step 5).
 *
 * <p>A cell drains to its steepest strictly-lower neighbour on F (distance weighted), preferring neighbours that are
 * not thin caps; diagonal steps need one of the two face neighbours lower than the cell. Inside a filled pit (F above
 * H) a cell follows its flood parent, so all of a pit's water leaves through the cell the flood entered it by, where
 * the lake decision sees the whole inflow; so does flat ground the flood reached from a pit. On any other terrain
 * flat (F equal to H, no lower neighbour) flow follows Barnes, Lehman and Mulla's flat resolution (2014): toward the
 * flat's lower edge and away from its higher edge, which bends paths into the middle of the flat instead of running
 * them straight along the flood's search order.
 */
public final class FlowField {
    public final Window window;
    /** Downstream direction 0..7 or {@link Dirs#NONE} for outlets. */
    public final byte[] down;
    /** Downstream first: outlets lead, and every cell comes after the cell it drains to. */
    public final int[] order;

    private FlowField(Window w, byte[] down, int[] order) { this.window = w; this.down = down; this.order = order; }

    /**
     * @param guarded cells that may drain only to guarded or {@code gate} cells (see {@link Flood#run}); may be null
     */
    public static FlowField compute(Flood flood, short[] h, boolean[] thinCap, boolean[] outlet, boolean[] guarded, boolean[] gate) {
        Window w = flood.window;
        int width = w.width(), n = w.size();
        short[] f = flood.fill;
        Steps steps = new Steps(w, f, guarded, gate);
        byte[] down = new byte[n];
        boolean[] flat = new boolean[n], drains = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (outlet[i]) { down[i] = Dirs.NONE; drains[i] = true; continue; }
            int cx = i % width, cz = i / width;
            int best = -1, bestCap = -1;
            double bestSlope = 0, bestCapSlope = 0;
            for (int d = 0; d < 8; d++) {
                int j = steps.target(i, cx, cz, d);
                if (j < 0 || f[j] >= f[i]) continue;
                double slope = (f[i] - f[j]) / Dirs.LEN[d];
                if (thinCap[j]) { if (slope > bestCapSlope) { bestCapSlope = slope; bestCap = d; } }
                else if (slope > bestSlope) { bestSlope = slope; best = d; }
            }
            down[i] = (byte) (best >= 0 ? best : bestCap >= 0 ? bestCap : flood.parent[i]);
            drains[i] = best >= 0 || bestCap >= 0;
            flat[i] = !drains[i] && f[i] == h[i];
        }
        // Flat ground the flood reached from a pit (its parent chain enters a pit before any drop) belongs to the
        // pit: the pit's ground is lower, so water there runs in and leaves through the pit's spill like the rest.
        boolean[] pitward = new boolean[n];
        for (int i : flood.order) {
            if (drains[i] || flood.parent[i] == Dirs.NONE) continue;
            int p = i + Dirs.DZ[flood.parent[i]] * width + Dirs.DX[flood.parent[i]];
            if (f[i] > h[i] || pitward[p]) pitward[i] = true;
            if (flat[i] && pitward[p]) flat[i] = false;
        }
        resolveFlats(steps, flood, flat, drains, down);
        return new FlowField(w, down, topologicalOrder(w, down, outlet));
    }

    public int downstream(int i) {
        int d = down[i];
        if (d < 0) return -1;
        return i + Dirs.DZ[d] * window.width() + Dirs.DX[d];
    }

    /**
     * Barnes' two gradients over every flat: {@code towards}, the step count to a cell with a way down, and
     * {@code away}, the step count from the flat's higher edge. A flat cell drains to the neighbour that most lowers
     * {@code 2 * towards - away}; the factor 2 makes the towards term dominate, so the breadth-first predecessor
     * always qualifies, towards never rises along a flat path, and every path reaches a way down.
     *
     * <p>Only cells with a drop and outlets seed towards. Cells that follow their flood parent instead (pits, and flats
     * the search missed) are entered only from a flat cell whose towards exceeds that of the flat cell where the
     * parent path comes back out: towards then falls strictly across every such detour and never rises elsewhere, so
     * no path can return to where it started.
     */
    private static void resolveFlats(Steps steps, Flood flood, boolean[] flat, boolean[] drains, byte[] down) {
        short[] f = flood.fill;
        int width = steps.width, n = f.length;
        int[] towards = new int[n], away = new int[n];
        IntList queue = new IntList();

        for (int c = 0; c < n; c++) {
            if (!drains[c]) continue;
            int cx = c % width, cz = c / width;
            for (int d = 0; d < 8; d++) {
                int i = steps.inBounds(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
                if (i < 0 || !flat[i] || towards[i] != 0 || f[i] != f[c] || steps.target(i, i % width, i / width, Dirs.opposite(d)) != c) continue;
                towards[i] = 1;
                queue.add(i);
            }
        }
        spread(steps, f, flat, towards, queue, true);

        for (int i = 0; i < n; i++) {
            if (!flat[i]) continue;
            int cx = i % width, cz = i / width;
            for (int d = 0; d < 8; d++) {
                int j = steps.inBounds(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
                if (j >= 0 && f[j] > f[i]) { away[i] = 1; queue.add(i); break; }
            }
        }
        spread(steps, f, flat, away, queue, false);

        // Where each parent-routed cell's path rejoins the flats: that cell's towards (0 at a drop or an outlet).
        int[] exitTowards = new int[n];
        boolean[] byParent = new boolean[n];
        for (int i : flood.order) {
            if (drains[i] || flat[i] && towards[i] > 0) continue;
            byParent[i] = true;
            if (flood.parent[i] == Dirs.NONE) continue;
            int p = i + Dirs.DZ[flood.parent[i]] * width + Dirs.DX[flood.parent[i]];
            exitTowards[i] = byParent[p] ? exitTowards[p] : towards[p];
        }

        for (int i = 0; i < n; i++) {
            if (!flat[i] || towards[i] == 0) continue;
            int cx = i % width, cz = i / width, key = 2 * towards[i] - away[i], best = -1;
            double bestSlope = 0;
            for (int d = 0; d < 8; d++) {
                int j = steps.target(i, cx, cz, d);
                if (j < 0 || f[j] != f[i]) continue;
                long kj;
                if (drains[j]) kj = -2L * n;                                          // a way down: take it
                else if (byParent[j]) { if (exitTowards[j] >= towards[i]) continue; kj = -n; } // lower ground
                else kj = 2L * towards[j] - away[j];
                double slope = (key - kj) / Dirs.LEN[d];
                if (slope > bestSlope) { bestSlope = slope; best = d; }
            }
            if (best >= 0) down[i] = (byte) best;
        }
    }

    /**
     * Breadth-first growth of {@code dist} through flat cells of equal F from the cells in {@code queue}. With
     * {@code upstream} set, a cell is added only if it may step to the cell it was reached from.
     */
    private static void spread(Steps steps, short[] f, boolean[] flat, int[] dist, IntList queue, boolean upstream) {
        int width = steps.width;
        for (int head = 0; head < queue.size(); head++) {
            int c = queue.get(head), cx = c % width, cz = c / width;
            for (int d = 0; d < 8; d++) {
                int k = steps.inBounds(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
                if (k < 0 || !flat[k] || dist[k] != 0 || f[k] != f[c]) continue;
                if (upstream && steps.target(k, k % width, k / width, Dirs.opposite(d)) != c) continue;
                dist[k] = dist[c] + 1;
                queue.add(k);
            }
        }
        queue.clear();
    }

    /**
     * Kahn's algorithm from the ridges down, reversed. Outlets go first regardless of what drains into them, so a
     * caller may still redirect a cell into an outlet (the network does at outlet pins) without breaking the order.
     */
    private static int[] topologicalOrder(Window w, byte[] down, boolean[] outlet) {
        int n = down.length, width = w.width();
        int[] indegree = new int[n];
        for (int i = 0; i < n; i++) if (down[i] != Dirs.NONE) indegree[i + Dirs.DZ[down[i]] * width + Dirs.DX[down[i]]]++;
        int[] stack = new int[n], order = new int[n];
        int top = 0, tail = n;
        for (int i = 0; i < n; i++) if (indegree[i] == 0 && !outlet[i]) stack[top++] = i;
        while (top > 0) {
            int i = stack[--top];
            order[--tail] = i;
            if (down[i] == Dirs.NONE) continue;
            int j = i + Dirs.DZ[down[i]] * width + Dirs.DX[down[i]];
            if (--indegree[j] == 0 && !outlet[j]) stack[top++] = j;
        }
        int head = 0;
        for (int i = 0; i < n; i++) if (outlet[i]) order[head++] = i;
        if (head != tail) throw new IllegalStateException("flow graph has a cycle: " + (tail - head) + " cells unordered");
        return order;
    }

    /** Which neighbour steps are allowed: inside the window, respecting the guard, and no diagonal slips. */
    private static final class Steps {
        final int width, depth;
        final short[] f;
        final boolean[] guarded, gate;

        Steps(Window w, short[] f, boolean[] guarded, boolean[] gate) {
            this.width = w.width(); this.depth = w.depth(); this.f = f; this.guarded = guarded; this.gate = gate;
        }

        int inBounds(int x, int z) { return x < 0 || z < 0 || x >= width || z >= depth ? -1 : z * width + x; }

        /**
         * The neighbour in direction d if water may move there, else -1. A diagonal step needs a face neighbour no
         * higher than the cell, strictly lower for a drop (water spreads through faces only); otherwise it would
         * slip between two rim cells past the spill level the 4-connected flood found.
         */
        int target(int i, int cx, int cz, int d) {
            int j = inBounds(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
            if (j < 0 || guarded != null && guarded[i] && !guarded[j] && !gate[j]) return -1;
            if (d >= 4) {
                int face = Math.min(f[i + Dirs.DX[d]], f[i + Dirs.DZ[d] * width]);
                if (f[j] < f[i] ? face >= f[i] : face > f[i]) return -1;
            }
            return j;
        }
    }
}
