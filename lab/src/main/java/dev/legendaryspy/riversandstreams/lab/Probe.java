package dev.legendaryspy.riversandstreams.lab;

import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;
import dev.legendaryspy.riversandstreams.lab.synth.SynthResult;

/** Debug view of the plan and blocks around a column: --probe x,z[,y]. */
final class Probe {
    private Probe() {}

    static void print(SynthResult r, String at) { print(r.plan(), r.after(), at); }

    /** Plan cells, the reach through the column, and (when given) block slices. */
    static void print(FinePlan plan, VoxelVolume after, String at) {
        String[] p = at.split(",");
        int px = Integer.parseInt(p[0].trim()), pz = Integer.parseInt(p[1].trim());
        int py = p.length > 2 ? Integer.parseInt(p[2].trim()) : Integer.MIN_VALUE;
        WaterPlan w = plan.water();
        String[] kinds = {"-", "CH", "LK", "PL", "BK"};
        System.out.println("plan around " + px + "," + pz + "  (kind level/bed H, reach:sample)");
        for (int z = pz - 2; z <= pz + 2; z++) {
            StringBuilder sb = new StringBuilder();
            for (int x = px - 3; x <= px + 3; x++) {
                if (!w.window.contains(x, z)) { sb.append("      ----      "); continue; }
                int i = w.window.index(x, z);
                sb.append(String.format("%2s %3d/%3d H%3d %3d:%-3d|", kinds[w.kind[i]], w.level[i], w.bed[i],
                    plan.hydrology().height[i], w.feature[i], w.sample[i]));
            }
            System.out.println(sb);
        }
        var hy = plan.hydrology();
        System.out.println("hydrology  (F H dep lake routable)");
        for (int z = pz - 2; z <= pz + 2; z++) {
            StringBuilder sb = new StringBuilder();
            for (int x = px - 3; x <= px + 3; x++) {
                if (!w.window.contains(x, z)) continue;
                int i = w.window.index(x, z);
                int d = hy.depression[i];
                sb.append(String.format("F%3d H%3d d%5d L%3d %s|", hy.flood.fill[i], hy.height[i], d,
                    d >= 0 ? hy.lakeOfDepression[d] : -1, hy.routable[i] ? "r" : hy.in.owned()[i] ? "m" : "x"));
            }
            System.out.println(sb);
        }
        int ci = w.window.index(px, pz);
        if (w.feature[ci] >= 0 && w.kind[ci] == WaterPlan.CHANNEL) {
            var reach = plan.channels().reaches().get(w.feature[ci]);
            var c = reach.line;
            System.out.println("reach " + reach.id + " start " + reach.start + " end " + reach.end + " samples " + c.size + " upstream " + reach.upstream.size());
            for (int k = 0; k < c.size; k += Math.max(1, c.size / 24))
                System.out.printf("  s%-4d (%.1f,%.1f) ceil %d level %d w %.1f q %.0f%n", k, c.x[k], c.z[k], c.ceiling[k], c.level[k], c.width[k], c.q[k]);
        }
        if (after == null) return;
        int y0 = py == Integer.MIN_VALUE ? w.level[w.window.index(px, pz)] - 3 : py - 3;
        for (int z = pz - 1; z <= pz + 2; z++) {
            System.out.println("z=" + z + "  x=" + (px - 3) + ".." + (px + 3));
            for (int y = y0 + 6; y >= y0 + 1; y--) {
                StringBuilder sb = new StringBuilder(String.format("y%4d ", y));
                for (int x = px - 3; x <= px + 3; x++) sb.append(String.format("%-14s", Block.name(after.get(x, y, z)).replace("water_", "w")));
                System.out.println(sb);
            }
        }
    }
}
