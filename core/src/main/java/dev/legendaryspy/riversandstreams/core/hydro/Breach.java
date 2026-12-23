package dev.legendaryspy.riversandstreams.core.hydro;

import java.util.Arrays;
import java.util.PriorityQueue;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * Lets rivers run through shallow pits instead of flooding each one to its brim. Rivers cut down through low rims over
 * time, so only basins that are deep, or broad and not shallow, still hold a lake. For every other pit this lowers the
 * routing height along a line from its lowest point out over the rim until the ground is as low again (depression
 * breaching, Lindsay 2016), which drains it. Only routing sees these heights: channels are still levelled against the
 * real ground and cut through the rim there (I3).
 */
final class Breach {
    /** Pits deeper than this stay basins: cutting out of them would leave a trench. */
    private static final int MAX_DEPTH = 8;
    /** Broad basins that stay lakes although a river could cut out of them: columns and mean depth. */
    private static final int LAKE_AREA = 2500;
    private static final double LAKE_MEAN_DEPTH = 3.5;
    /** Deepest cut into the outlet of a broad lake. */
    private static final int MAX_SILL_CUT = 6;
    /** Longest cut, in columns, from a pit's lowest point to ground as low outside it. */
    private static final int MAX_LENGTH = 220;

    /** Cuts shorter than this stay on the flood's own way out; the river's width hides their shape. */
    private static final int MIN_REROUTE = 8;
    /** How far beside the flood's way out a cut may look for an easier one. */
    private static final int REACH = 24;
    /** Cost of a column of cut: per block dug, and at most for the noise that makes it wander on even ground. */
    private static final double DIG = 1, WANDER = 2;

    private Breach() {}

    /** Heights to route on: {@code h}, lowered along the breach lines. */
    static short[] route(Window w, short[] h, Flood flood, int[] seed, boolean[] routable) {
        Depressions pits = Depressions.of(w, h, h, flood, routable);
        short[] out = h.clone();
        boolean[] kept = new boolean[pits.count];
        Integer[] order = new Integer[pits.count];
        Arrays.setAll(order, d -> d);
        // Downstream first, so a pit draining into another sees whether that one was drained.
        Arrays.sort(order, (a, b) -> Integer.compare(pits.pop[pits.exit[a]], pits.pop[pits.exit[b]]));
        int[] area = new int[pits.count];
        long[] volume = new long[pits.count];
        for (int i = 0; i < h.length; i++) {
            int d = pits.id[i];
            if (d < 0) continue;
            area[d]++;
            volume[d] += flood.fill[i] - h[i];
        }
        // Basins count as kept from the start: a cut may meet one further upstream.
        for (int d = 0; d < pits.count; d++)
            kept[d] = flood.fill[pits.lowest[d]] - h[pits.lowest[d]] > MAX_DEPTH
                || area[d] >= LAKE_AREA && volume[d] >= LAKE_MEAN_DEPTH * area[d];
        IntList line = new IntList();
        for (int d : order) {
            int low = pits.lowest[d], floor = h[low];
            kept[d] = kept[d] || !cut(w, h, out, flood, seed, routable, pits, kept, d, low, floor, line);
            // A broad lake's river has worn its outlet down part of the way, so the lake fills only the deeper ground.
            if (kept[d] && area[d] >= LAKE_AREA) {
                int sill = flood.fill[low] - Math.min(MAX_SILL_CUT, (flood.fill[low] - floor) / 2);
                if (sill < flood.fill[low]) cut(w, h, out, flood, seed, routable, pits, kept, d, low, sill, line);
            }
        }
        return out;
    }

    /** Follows the drainage out of pit {@code d} to ground no higher than its floor and lowers the way there. */
    private static boolean cut(Window w, short[] h, short[] out, Flood flood, int[] seed, boolean[] routable, Depressions pits,
                               boolean[] kept, int d, int low, int floor, IntList line) {
        line.clear();
        int c = low;
        while (true) {
            line.add(c);
            if (line.size() > MAX_LENGTH) return false;
            int dir = flood.parent[c];
            if (dir == Dirs.NONE) return false;
            c += Dirs.DZ[dir] * w.width() + Dirs.DX[dir];
            if (seed[c] != Flood.NOT_SEED) { if (seed[c] > floor) return false; break; }
            if (!routable[c]) return false;
            int o = pits.id[c];
            if (o == d) continue;
            if (o >= 0 && kept[o]) { if (flood.fill[c] > floor) return false; break; }
            if (out[c] <= floor) break;
            if (h[c] - floor > MAX_DEPTH + 4) return false;
        }
        // The flood walks in four directions and takes the first way it finds, which can be ruler-straight along a
        // hillside. It proves there is a way out; the cut takes the one that digs least between the same two ends.
        if (line.size() >= MIN_REROUTE) reroute(w, h, routable, pits, kept, d, floor, line);
        for (int k = 0; k < line.size(); k++) out[line.get(k)] = (short) Math.min(out[line.get(k)], floor);
        return true;
    }

    /** Replaces {@code line} by the cheapest way between its ends that stays out of other basins. */
    private static void reroute(Window w, short[] h, boolean[] routable, Depressions pits, boolean[] kept, int d, int floor, IntList line) {
        int width = w.width(), start = line.get(0), end = line.get(line.size() - 1);
        int x0 = width, z0 = w.depth(), x1 = 0, z1 = 0;
        for (int k = 0; k < line.size(); k++) {
            int x = line.get(k) % width, z = line.get(k) / width;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        }
        int reach = Math.min(REACH, line.size());
        x0 = Math.max(0, x0 - reach); z0 = Math.max(0, z0 - reach);
        x1 = Math.min(width - 1, x1 + reach); z1 = Math.min(w.depth() - 1, z1 + reach);
        int bw = x1 - x0 + 1, size = bw * (z1 - z0 + 1);
        boolean[] open = new boolean[size], done = new boolean[size];
        for (int k = 0; k < size; k++) {
            int c = (z0 + k / bw) * width + x0 + k % bw;
            open[k] = routable[c] && h[c] - floor <= MAX_DEPTH + 4 && !nearBasin(w, pits, kept, d, c);
        }
        for (int k = 0; k < line.size(); k++) open[(line.get(k) / width - z0) * bw + line.get(k) % width - x0] = true;
        int from = (start / width - z0) * bw + start % width - x0, to = (end / width - z0) * bw + end % width - x0;
        int[] cost = new int[size], back = new int[size];
        Arrays.fill(cost, Integer.MAX_VALUE);
        cost[from] = 0;
        back[from] = -1;
        // Cost in the high half and the column in the low half, so equal costs always resolve the same way.
        PriorityQueue<Long> queue = new PriorityQueue<>();
        queue.add((long) from);
        while (!queue.isEmpty()) {
            int k = (int) (long) queue.poll();
            if (done[k]) continue;
            if (k == to) break;
            done[k] = true;
            int kx = k % bw, kz = k / bw;
            for (int dir = 0; dir < 8; dir++) {
                int nx = kx + Dirs.DX[dir], nz = kz + Dirs.DZ[dir];
                if (nx < 0 || nx >= bw || nz < 0 || nz > z1 - z0) continue;
                int j = nz * bw + nx;
                // Water needs a face to pass, so a diagonal step also takes a column beside it.
                if (!open[j] || done[j] || dir >= 4 && !open[kz * bw + nx] && !open[nz * bw + kx]) continue;
                int c = (z0 + nz) * width + x0 + nx;
                double each = 1 + DIG * Math.max(0, h[c] - floor) + WANDER * ValueNoise.at(w.x(c), w.z(c), 14, 0x0B1D);
                int next = cost[k] + (int) Math.round(16 * Dirs.LEN[dir] * each);
                if (next >= cost[j]) continue;
                cost[j] = next;
                back[j] = k;
                queue.add((long) next << 32 | j);
            }
        }
        if (cost[to] == Integer.MAX_VALUE) return;
        line.clear();
        for (int k = to; k >= 0; k = back[k]) {
            line.add((z0 + k / bw) * width + x0 + k % bw);
            int b = back[k];
            if (b < 0 || b % bw == k % bw || b / bw == k / bw) continue;
            int one = (k / bw) * bw + b % bw, two = (b / bw) * bw + k % bw;
            int c1 = (z0 + one / bw) * width + x0 + one % bw, c2 = (z0 + two / bw) * width + x0 + two % bw;
            line.add(!open[two] || open[one] && h[c1] <= h[c2] ? c1 : c2);
        }
    }

    /** Whether column {@code c} is in or beside another pit that holds a lake, which a cut there would drain. */
    private static boolean nearBasin(Window w, Depressions pits, boolean[] kept, int d, int c) {
        int cx = c % w.width(), cz = c / w.width();
        for (int k = -1; k < 4; k++) {
            int x = k < 0 ? cx : cx + Dirs.DX[k], z = k < 0 ? cz : cz + Dirs.DZ[k];
            if (x < 0 || z < 0 || x >= w.width() || z >= w.depth()) continue;
            int o = pits.id[z * w.width() + x];
            if (o >= 0 && o != d && kept[o]) return true;
        }
        return false;
    }
}
