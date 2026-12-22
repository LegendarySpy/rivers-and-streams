package dev.legendaryspy.riversandstreams.core.hydro;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/** Pits of a flooded surface: 4-connected components of routable cells whose fill stands above the routed height. */
final class Depressions {
    final int count;
    /** Pit id per cell, or -1. */
    final int[] id;
    /** Per pit: the cell with the lowest real ground, and the cell all of its water leaves through. */
    final int[] lowest, exit;
    /** Position of each cell in the flood's pop order. */
    final int[] pop;

    private Depressions(int count, int[] id, int[] lowest, int[] exit, int[] pop) {
        this.count = count; this.id = id; this.lowest = lowest; this.exit = exit; this.pop = pop;
    }

    static Depressions of(Window w, short[] ground, short[] routed, Flood flood, boolean[] routable) {
        int n = w.size(), width = w.width();
        int[] pop = new int[n];
        for (int k = 0; k < n; k++) pop[flood.order[k]] = k;
        int[] id = new int[n];
        Arrays.fill(id, -1);
        IntList lowests = new IntList(), exits = new IntList(), stack = new IntList();
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (id[i] >= 0 || !routable[i] || flood.fill[i] <= routed[i]) continue;
            int me = count++, lowest = i, exit = i;
            id[i] = me;
            stack.add(i);
            while (!stack.isEmpty()) {
                int c = stack.removeLast();
                if (ground[c] < ground[lowest] || ground[c] == ground[lowest] && c < lowest) lowest = c;
                if (pop[c] < pop[exit]) exit = c;
                int cx = c % width, cz = c / width;
                for (int d = 0; d < 4; d++) {
                    int nx = cx + Dirs.DX[d], nz = cz + Dirs.DZ[d];
                    if (nx < 0 || nz < 0 || nx >= width || nz >= w.depth()) continue;
                    int j = nz * width + nx;
                    if (id[j] < 0 && routable[j] && flood.fill[j] > routed[j]) { id[j] = me; stack.add(j); }
                }
            }
            lowests.add(lowest);
            exits.add(exit);
        }
        return new Depressions(count, id, lowests.toArray(), exits.toArray(), pop);
    }
}
