package dev.legendaryspy.riversandstreams.core.flow;

import java.util.ArrayList;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.BlockView;

/**
 * Builds a chunk's {@link FlowLayer} right after the carver wrote it, in the same feature call. Direction and
 * speed come from the plan; the y range comes from the carved blocks, so it covers exactly the water the carver left
 * in the column: the planned sources above the bed plus any flowing or falling water the step simulation added on top.
 * The bed is always solid after carving, so water below it (a cave lake, an aquifer) is never part of the range.
 * Falling water keeps vanilla's own downward flow: the hook skips falling states, the range still
 * covers them so the layer describes all of the column's mod water.
 */
public final class FlowBuilder {
    private FlowBuilder() {}

    /** How deep the current of a natural river reaches. */
    private static final int NATURAL_DEPTH = 12;

    public static FlowLayer build(PlanLookup plans, BlockView view, int chunkX, int chunkZ) {
        int x0 = chunkX << 4, z0 = chunkZ << 4, top = view.maxY() - 1;
        List<FlowLayer.Entry> entries = new ArrayList<>();
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz;
                long col = plans.column(x, z);
                if (Column.kind(col) == WaterPlan.CURRENT) { addNatural(entries, view, x, z, col); continue; }
                if (!Column.isWater(col)) continue;
                int lo = Math.max(view.minY(), Column.bed(col) + 1), level = Math.min(top, Column.top(col));
                while (lo <= level && !Block.isWater(view.get(x, lo, z))) lo++;
                if (lo > level) continue;
                int hi = lo;
                while (hi < top && Block.isWater(view.get(x, hi + 1, z))) hi++;
                entries.add(new FlowLayer.Entry(lz << 4 | lx, lo, hi, Column.level(col), Column.dir(col), Column.speed(col)));
            }
        return FlowLayer.of(entries);
    }

    /** The currents of the rivers a chunk already has, for one generated without the mod: {@code columns} are its plans, row by row. */
    public static FlowLayer natural(long[] columns, BlockView view, int chunkX, int chunkZ) {
        List<FlowLayer.Entry> entries = new ArrayList<>();
        for (int c = 0; c < 256; c++)
            if (Column.kind(columns[c]) == WaterPlan.CURRENT) addNatural(entries, view, (chunkX << 4) + (c & 15), (chunkZ << 4) + (c >> 4), columns[c]);
        return FlowLayer.of(entries);
    }

    private static void addNatural(List<FlowLayer.Entry> entries, BlockView view, int x, int z, long col) {
        int hi = Math.min(view.maxY() - 1, Column.level(col)), lo = hi + 1;
        while (lo > view.minY() && hi - lo < NATURAL_DEPTH && Block.isWater(view.get(x, lo - 1, z))) lo--;
        if (lo <= hi) entries.add(new FlowLayer.Entry((z & 15) << 4 | x & 15, lo, hi, hi, Column.dir(col), Column.speed(col)));
    }
}
