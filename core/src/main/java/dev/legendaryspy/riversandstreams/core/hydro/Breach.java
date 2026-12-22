package dev.legendaryspy.riversandstreams.core.hydro;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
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
        IntList line = new IntList();
        for (int d : order) {
            int low = pits.lowest[d], floor = h[low];
            boolean basin = flood.fill[low] - floor > MAX_DEPTH
                || area[d] >= LAKE_AREA && volume[d] >= LAKE_MEAN_DEPTH * area[d];
            kept[d] = basin || !cut(w, h, out, flood, seed, routable, pits, kept, d, low, floor, line);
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
        for (int k = 0; k < line.size(); k++) out[line.get(k)] = (short) Math.min(out[line.get(k)], floor);
        return true;
    }
}
