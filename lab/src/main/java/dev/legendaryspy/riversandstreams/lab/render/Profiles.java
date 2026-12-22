package dev.legendaryspy.riversandstreams.lab.render;

import java.util.List;
import java.util.Locale;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/**
 * Long profile of a stream: ground H, filled F, water W and bed along arc
 * length, with junctions, lakes and falls marked.
 */
public final class Profiles {
    private Profiles() {}

    public static String svg(String title, List<Reach> chain, Hydrology hy, WaterPlan plan) {
        int total = 0;
        for (Reach r : chain) total += r.line.size;
        if (total == 0) return "<svg xmlns='http://www.w3.org/2000/svg'/>";
        float[] ground = new float[total], fill = new float[total], water = new float[total], bed = new float[total];
        boolean[] junction = new boolean[total];
        int k = 0;
        for (Reach r : chain) {
            Centerline c = r.line;
            for (int s = 0; s < c.size; s++, k++) {
                int col = colAt(plan, c.x[s], c.z[s]);
                ground[k] = col >= 0 ? hy.height[col] : Float.NaN;
                fill[k] = col >= 0 ? hy.flood.fill[col] : Float.NaN;
                water[k] = c.level[s];
                bed[k] = col >= 0 && plan.isWater(col) ? plan.bed[col] : c.level[s] - c.depth[s];
                if (s == 0 && r.start == Reach.Start.JUNCTION) junction[k] = true;
            }
        }
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int i = 0; i < total; i++) for (float v : new float[]{ground[i], water[i], bed[i]}) if (!Float.isNaN(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        lo -= 2; hi += 4;
        int wpx = 1200, hpx = 420, pad = 40;
        double sx = (wpx - 2 * pad) / (double) Math.max(1, total - 1), sy = (hpx - 2 * pad) / (double) Math.max(1, hi - lo);
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "<svg xmlns='http://www.w3.org/2000/svg' width='%d' height='%d' font-family='Helvetica' font-size='12'>", wpx, hpx));
        sb.append("<rect width='100%' height='100%' fill='#fbfbfa'/>");
        sb.append(String.format(Locale.ROOT, "<text x='%d' y='20' fill='#222'>%s</text>", pad, esc(title)));
        for (int y = (int) Math.ceil(lo / 10) * 10; y <= hi; y += 10) {
            double py = hpx - pad - (y - lo) * sy;
            sb.append(String.format(Locale.ROOT, "<line x1='%d' x2='%d' y1='%.1f' y2='%.1f' stroke='#e4e4e0'/><text x='4' y='%.1f' fill='#888'>%d</text>", pad, wpx - pad, py, py, py + 4, y));
        }
        sb.append(poly(ground, lo, sx, sy, hpx, pad, "#8a6d4a", 1.5));
        sb.append(poly(fill, lo, sx, sy, hpx, pad, "#c8b48a", 1));
        sb.append(poly(bed, lo, sx, sy, hpx, pad, "#555", 1));
        sb.append(poly(water, lo, sx, sy, hpx, pad, "#1f6fdf", 2));
        for (int i = 0; i < total; i++) if (junction[i]) {
            double px = pad + i * sx;
            sb.append(String.format(Locale.ROOT, "<line x1='%.1f' x2='%.1f' y1='%d' y2='%d' stroke='#d08030' stroke-dasharray='3,3'/>", px, px, pad, hpx - pad));
        }
        int ly = hpx - 10;
        sb.append(String.format(Locale.ROOT, "<text x='%d' y='%d' fill='#8a6d4a'>ground H</text><text x='%d' y='%d' fill='#c8b48a'>filled F</text><text x='%d' y='%d' fill='#555'>bed</text><text x='%d' y='%d' fill='#1f6fdf'>water W</text><text x='%d' y='%d' fill='#d08030'>junction</text>",
            pad, ly, pad + 80, ly, pad + 160, ly, pad + 210, ly, pad + 290, ly));
        sb.append(String.format(Locale.ROOT, "<text x='%d' y='%d' fill='#888' text-anchor='end'>%d blocks</text>", wpx - pad, ly, total));
        return sb.append("</svg>").toString();
    }

    private static String poly(float[] v, float lo, double sx, double sy, int hpx, int pad, String color, double width) {
        StringBuilder sb = new StringBuilder();
        boolean open = false;
        for (int i = 0; i < v.length; i++) {
            if (Float.isNaN(v[i])) { if (open) { sb.append("'/>"); open = false; } continue; }
            if (!open) { sb.append(String.format(Locale.ROOT, "<polyline fill='none' stroke='%s' stroke-width='%.1f' points='", color, width)); open = true; }
            sb.append(String.format(Locale.ROOT, "%.1f,%.1f ", pad + i * sx, hpx - pad - (v[i] - lo) * sy));
        }
        if (open) sb.append("'/>");
        return sb.toString();
    }

    private static int colAt(WaterPlan p, float x, float z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        return p.window.contains(bx, bz) ? p.window.index(bx, bz) : -1;
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }
}
