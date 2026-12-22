package dev.legendaryspy.riversandstreams.lab.render;

import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * Seal forecast: the seal blocks the carver will write, predicted from the plan and the
 * terrain cap summary, because carving a whole region is too slow for a region run.
 *
 * <p>The carver tests these blocks of a column and seals the ones that cannot hold water (Carver.base): in a water
 * column, the bed block and any block below the bed beside a neighbour's planned water; in a dry or bank column, any
 * block beside a neighbour's planned water, between that neighbour's bed and W. The summary says which of those
 * blocks are open: everything above the column's ground H, except existing terrain water, which is never sealed; and,
 * in a column flagged with a gap below its cap, everything below the cap (the cap is the solid run from H down, so
 * the first block under a thinner-than-16 cap is open for certain, deeper ones are assumed open across the short
 * tested span). Only this region's owned water and owned columns are counted, so each seal belongs to one region.
 *
 * <p>The summary comes from the density function before vanilla's carvers, so caves and ravines are invisible here:
 * {@code lab check} measures seals on real carved blocks, caves included, and is the ground truth.
 */
public final class Seals {
    private Seals() {}

    /**
     * @param blocks  predicted seal blocks per window column
     * @param channel blocks sealed for channel water (a channel's bed, or beside a channel's water)
     * @param lake    the rest: blocks sealed for lake and pool water only
     */
    public record Forecast(int[] blocks, long channel, long lake) {
        public long total() { return channel + lake; }
    }

    public static Forecast predict(FinePlan fp) {
        Hydrology hy = fp.hydrology();
        WaterPlan p = fp.water();
        Window w = p.window;
        TerrainTile t = hy.in.terrain();
        boolean[] own = hy.in.owned();
        int[] out = new int[w.size()];
        int[] lo = new int[4], hi = new int[4];
        boolean[] fromChannel = new boolean[4];
        long channel = 0, lake = 0;
        for (int i = 0; i < w.size(); i++) {
            if (!own[i]) continue;
            boolean water = p.isWater(i);
            // Tested spans beside the neighbours' water, (lo, hi], cut to what the carver tests in this column.
            int spans = 0, x = w.x(i), z = w.z(i);
            for (int d = 0; d < 4; d++) {
                int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
                if (!w.contains(nx, nz)) continue;
                int j = w.index(nx, nz);
                if (!own[j] || !p.isWater(j)) continue;
                int top = water ? p.bed[i] - 1 : p.kind[i] == WaterPlan.BANK ? p.level[i] : p.level[j];
                lo[spans] = p.bed[j];
                hi[spans] = Math.min(p.level[j], top);
                fromChannel[spans] = p.kind[j] == WaterPlan.CHANNEL;
                if (hi[spans] > lo[spans]) spans++;
            }
            if (water && open(hy, t, i, p.bed[i])) {
                out[i]++;
                if (p.kind[i] == WaterPlan.CHANNEL) channel++; else lake++;
            }
            int ylo = Integer.MAX_VALUE, yhi = Integer.MIN_VALUE;
            for (int k = 0; k < spans; k++) { ylo = Math.min(ylo, lo[k] + 1); yhi = Math.max(yhi, hi[k]); }
            for (int y = ylo; y <= yhi; y++) {
                boolean tested = false, byChannel = false;
                for (int k = 0; k < spans; k++)
                    if (y > lo[k] && y <= hi[k]) { tested = true; byChannel |= fromChannel[k]; }
                if (!tested || !open(hy, t, i, y)) continue;
                out[i]++;
                if (byChannel) channel++; else lake++;
            }
        }
        return new Forecast(out, channel, lake);
    }

    /** Whether the terrain summary says block (i, y) is open (would be sealed if the carver tests it). */
    private static boolean open(Hydrology hy, TerrainTile t, int i, int y) {
        int h = hy.height[i];
        if (y > h) return !hy.isExistingWater(i) || y > hy.waterLevel(i);
        return t.gapBelowCap(i) && y <= h - t.capThickness(i);
    }

    /** Streams map over muted land, seal density per chunk (red tint) and every predicted seal column (dark red). */
    public static Png map(FinePlan fp, Forecast forecast) {
        int[] seals = forecast.blocks();
        Png img = Maps.streams(fp.hydrology(), fp.water());
        Window w = fp.water().window;
        WaterPlan p = fp.water();
        for (int i = 0; i < img.rgb.length; i++)
            if (!p.isWater(i) && !fp.hydrology().isExistingWater(i)) img.rgb[i] = Png.mix(img.rgb[i], 0xffffff, 0.55);
        int cx0 = Math.floorDiv(w.x0(), 16), cz0 = Math.floorDiv(w.z0(), 16);
        int cw = Math.floorDiv(w.x1() - 1, 16) - cx0 + 1, cd = Math.floorDiv(w.z1() - 1, 16) - cz0 + 1;
        int[] perChunk = new int[cw * cd];
        for (int i = 0; i < seals.length; i++)
            perChunk[(Math.floorDiv(w.z(i), 16) - cz0) * cw + Math.floorDiv(w.x(i), 16) - cx0] += seals[i];
        for (int i = 0; i < seals.length; i++) {
            int c = perChunk[(Math.floorDiv(w.z(i), 16) - cz0) * cw + Math.floorDiv(w.x(i), 16) - cx0];
            if (c > 0) img.rgb[i] = Png.mix(img.rgb[i], 0xff6a4a, 0.25 + 0.5 * Math.min(1, c / 64.0));
            if (seals[i] > 0) img.rgb[i] = 0x9a1010;
        }
        return img;
    }
}
