package dev.legendaryspy.riversandstreams.core.carve;

import java.util.BitSet;
import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;

/**
 * Rock behind the water's edge. Terrain can be hollow beside planned water (a noise cave open under an overhang), where
 * the one-block seal alone would stand as a thin wall with a drop behind it. For each dry column near water this gives
 * the heights the carver fills with rock, a ledge that slopes away from the water. The carver fills only air that
 * already has ground above it, so the land surface never rises (I8). Depends only on the plan.
 */
final class Buttress {
    static final int REACH = 5;
    /** How far the ledge's top drops below the water level, by distance from the water. */
    private static final int[] DROP = {0, 0, 0, 1, 3, 6};
    private static final int SPAN = 16 + 2 * REACH;

    /**
     * Heights to fill per column of the chunk, index z * 16 + x, counted from {@link #BASE}. A set, because a column at a
     * waterfall is near water at its top and its foot, and the air between stays open.
     */
    private final BitSet[] fill = new BitSet[256];
    private static final int BASE = -2048;

    private Buttress() {}

    static Buttress of(PlanLookup plans, int x0, int z0) {
        long[] plan = new long[SPAN * SPAN];
        for (int z = 0; z < SPAN; z++)
            for (int x = 0; x < SPAN; x++) plan[z * SPAN + x] = plans.column(x0 - REACH + x, z0 - REACH + z);
        Buttress b = new Buttress();
        for (int z = 0; z < SPAN; z++)
            for (int x = 0; x < SPAN; x++) {
                long c = plan[z * SPAN + x];
                if (!Column.isWater(c)) continue;
                boolean edge = x > 0 && !Column.isWater(plan[z * SPAN + x - 1]) || x < SPAN - 1 && !Column.isWater(plan[z * SPAN + x + 1])
                    || z > 0 && !Column.isWater(plan[(z - 1) * SPAN + x]) || z < SPAN - 1 && !Column.isWater(plan[(z + 1) * SPAN + x]);
                if (edge) b.add(plan, x, z, Column.level(c), Column.bed(c), x0, z0);
            }
        return b;
    }

    private void add(long[] plan, int wx, int wz, int level, int bed, int x0, int z0) {
        for (int z = Math.max(wz - REACH, REACH); z <= Math.min(wz + REACH, REACH + 15); z++)
            for (int x = Math.max(wx - REACH, REACH); x <= Math.min(wx + REACH, REACH + 15); x++) {
                if (Column.isWater(plan[z * SPAN + x])) continue;
                int cx = x - REACH, cz = z - REACH;
                double d = Math.hypot(x - wx, z - wz) + 1.5 * (ValueNoise.at(x0 + cx, z0 + cz, 3.0, 0x6B1D) - 0.5);
                int r = Math.max(1, (int) Math.round(d));
                if (r > REACH) continue;
                int top = level - DROP[r], bottom = bed + 1 - Math.max(0, 3 - r);
                if (top < bottom) continue;
                int i = cz * 16 + cx;
                if (fill[i] == null) fill[i] = new BitSet();
                fill[i].set(bottom - BASE, top - BASE + 1);
            }
    }

    private BitSet at(int x, int z) { return fill[(z & 15) * 16 + (x & 15)]; }
    boolean fills(int x, int y, int z) { return at(x, z) != null && at(x, z).get(y - BASE); }
    /** The lowest and highest height filled; lo is above hi where there is none. */
    int lo(int x, int z) { return at(x, z) == null ? Integer.MAX_VALUE : at(x, z).nextSetBit(0) + BASE; }
    int hi(int x, int z) { return at(x, z) == null ? Integer.MIN_VALUE : at(x, z).length() - 1 + BASE; }
}
