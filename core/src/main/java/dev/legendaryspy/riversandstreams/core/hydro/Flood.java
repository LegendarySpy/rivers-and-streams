package dev.legendaryspy.riversandstreams.core.hydro;

import dev.legendaryspy.riversandstreams.core.grid.BucketQueue;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * Priority-Flood depression filling (Barnes, Lehman, Mulla 2014) on integer heights with 4-connectivity.
 *
 * <p>4-connectivity because Minecraft water only spreads through the four horizontal faces, so the filled level of a
 * pit is exactly the level at which its water would spill. Integer levels
 * and a bucket queue make the fill exact and O(n); FIFO order inside a level resolves flats breadth-first, so the
 * parent pointers give every filled flat a defined drainage direction with no epsilon.
 */
public final class Flood {
    public static final int NOT_SEED = Integer.MIN_VALUE;

    public final Window window;
    /** Filled surface: F >= H, F = spill level inside pits. */
    public final short[] fill;
    /** Direction (0..3, see {@link Dirs}) from each cell to the cell that flooded it; {@link Dirs#NONE} for seeds. */
    public final byte[] parent;
    /** Cells in pop order: non-decreasing F, and every cell after the cell it drains to. */
    public final int[] order;
    /** Cells added as seeds because no outlet could reach them: dry sinks at the bottom of closed basins. */
    public final boolean[] sink;

    private Flood(Window w, short[] fill, byte[] parent, int[] order, boolean[] sink) {
        this.window = w; this.fill = fill; this.parent = parent; this.order = order; this.sink = sink;
    }

    public static Flood run(Window w, short[] heights, int[] seed, int minLevel, int maxLevel) {
        return run(w, heights, seed, minLevel, maxLevel, null, null);
    }

    /**
     * @param heights H per cell
     * @param seed    seed level per cell, or {@link #NOT_SEED}; seeds are outlets
     * @param guarded optional: a guarded cell may only be flooded (drain to) a guarded cell or a {@code gate} cell,
     *                so water from guarded cells leaves through gates only. Guarded cells no outlet can reach this
     *                way get a dry sink at their lowest cell.
     */
    public static Flood run(Window w, short[] heights, int[] seed, int minLevel, int maxLevel, boolean[] guarded,
                            boolean[] gate) {
        int n = w.size(), width = w.width(), depth = w.depth();
        short[] fill = new short[n];
        byte[] parent = new byte[n];
        int[] order = new int[n];
        boolean[] seen = new boolean[n];
        BucketQueue q = new BucketQueue(minLevel, maxLevel, n);
        for (int i = 0; i < n; i++) {
            if (seed[i] != NOT_SEED) {
                fill[i] = (short) seed[i];
                parent[i] = Dirs.NONE;
                seen[i] = true;
                q.push(i, seed[i]);
            }
        }
        boolean[] sink = new boolean[n];
        // Pit cells (below the current level) go to a plain FIFO drained before the priority queue (Barnes 2014,
        // "improved" variant), so a pit fills completely from the first rim cell that reaches it. A rim cell opens
        // its pit neighbours one at a time, each only if the previous pit's drain did not reach it, so every pit has
        // a single first cell (its exit) and all of the pit's water reaches the rim through it.
        int[] pit = new int[n];
        int[] opening = new int[4], openingDir = new int[4];
        int pitHead = 0, pitTail = 0, openHead = 0, openCount = 0, openLevel = 0;
        int popped = 0;
        while (true) {
            while (pitHead < pitTail || openHead < openCount || !q.isEmpty()) {
                if (pitHead == pitTail && openHead < openCount) {
                    int k = openHead++, j = opening[k];
                    if (seen[j]) continue;
                    seen[j] = true;
                    parent[j] = (byte) Dirs.opposite(openingDir[k]);
                    fill[j] = (short) openLevel;
                    pitHead = 0; pitTail = 0;
                    pit[pitTail++] = j;
                    continue;
                }
                boolean fromPit = pitHead < pitTail;
                int c = fromPit ? pit[pitHead++] : q.pop();
                order[popped++] = c;
                int level = fill[c], cx = c % width, cz = c / width;
                boolean open = guarded == null || guarded[c] || gate[c];
                if (!fromPit) { openHead = openCount = 0; openLevel = level; }
                for (int d = 0; d < 4; d++) {
                    int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                    if (nx < 0 || nz < 0 || nx >= width || nz >= depth) continue;
                    int j = nz * width + nx;
                    if (seen[j] || !open && guarded[j]) continue;
                    if (heights[j] < level && !fromPit) { openingDir[openCount] = d; opening[openCount++] = j; continue; }
                    seen[j] = true;
                    parent[j] = (byte) Dirs.opposite(d);
                    if (heights[j] < level) { fill[j] = (short) level; pit[pitTail++] = j; }
                    else { fill[j] = heights[j]; q.push(j, heights[j]); }
                }
            }
            if (popped == n) break;
            // Unreached cells: seed the lowest as a sink and continue. Pop order stays a valid topological order
            // because nothing popped earlier can drain into the new component.
            int low = -1;
            for (int i = 0; i < n; i++)
                if (!seen[i] && (low < 0 || heights[i] < heights[low])) low = i;
            if (guarded == null) throw new IllegalStateException("flood has no seed reaching every cell: " + popped + "/" + n);
            sink[low] = true;
            seen[low] = true;
            fill[low] = heights[low];
            parent[low] = Dirs.NONE;
            q.reset(heights[low]);
            q.push(low, heights[low]);
        }
        return new Flood(w, fill, parent, order, sink);
    }
}
