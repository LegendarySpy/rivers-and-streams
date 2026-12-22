package dev.legendaryspy.riversandstreams.core.carve;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;

/**
 * Keeps vanilla caves and ravines out of a corridor around planned water. A ravine that opens right beside a river
 * leaves only the one-block seal between them, a thin stone wall with a drop behind it; a cave under the bed leaves
 * patched holes. Carvers may still cut below the corridor and away from it.
 */
public final class CaveGuard {
    private CaveGuard() {}

    /** Horizontal reach of the corridor beyond any planned water column. */
    public static final int RADIUS = 9;
    /** How far below a column's bed the corridor reaches. */
    public static final int BELOW_BED = 8;

    /**
     * For each column of the chunk starting at (x0, z0), index z * 16 + x, the lowest y carvers may not cut (they may
     * cut below it); Integer.MAX_VALUE where no planned water is near. Null when nothing in the chunk is guarded.
     */
    public static int[] floors(PlanLookup plans, int x0, int z0) {
        int span = 16 + 2 * RADIUS;
        int[] lo = new int[span * span];
        boolean any = false;
        for (int dz = 0; dz < span; dz++)
            for (int dx = 0; dx < span; dx++) {
                long c = plans.column(x0 - RADIUS + dx, z0 - RADIUS + dz);
                int v = Integer.MAX_VALUE;
                if (Column.isWater(c)) v = Column.bed(c) - BELOW_BED;
                if (v != Integer.MAX_VALUE) any = true;
                lo[dz * span + dx] = v;
            }
        if (!any) return null;
        // Square minimum filter, rows then columns.
        int[] rows = new int[span * 16];
        for (int dz = 0; dz < span; dz++)
            for (int x = 0; x < 16; x++) {
                int m = Integer.MAX_VALUE;
                for (int k = 0; k <= 2 * RADIUS; k++) m = Math.min(m, lo[dz * span + x + k]);
                rows[dz * 16 + x] = m;
            }
        int[] out = new int[256];
        Arrays.fill(out, Integer.MAX_VALUE);
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int m = Integer.MAX_VALUE;
                for (int k = 0; k <= 2 * RADIUS; k++) m = Math.min(m, rows[(z + k) * 16 + x]);
                out[z * 16 + x] = m;
            }
        return out;
    }
}
