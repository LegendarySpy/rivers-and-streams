package dev.legendaryspy.riversandstreams.lab.render;

import java.util.Locale;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/**
 * Cross section of a stream at one centerline sample, perpendicular to the flow, at true scale:
 * original ground H, the ground the carve leaves (bed under water, the cut top in bank columns), water W, the bed, and
 * the bank ring (dry columns beside planned water, outlined at the neighbour's W: the block that must be solid, I3).
 * Columns are drawn as blocks, so a block at y spans y to y + 1.
 */
public final class Sections {
    private Sections() {}

    public static String svg(String title, Centerline c, int s, Hydrology hy, WaterPlan plan, int bankMargin) {
        Window w = plan.window;
        int half = Math.max(16, (int) Math.ceil(c.width[s] / 2) + bankMargin + 10), cols = 2 * half + 1;
        double nx = -c.tz[s], nz = c.tx[s];
        int[] col = new int[cols];
        int lo = Integer.MAX_VALUE, peak = Integer.MIN_VALUE, water = Integer.MIN_VALUE;
        for (int k = 0; k < cols; k++) {
            int x = (int) Math.floor(c.x[s] + nx * (k - half)), z = (int) Math.floor(c.z[s] + nz * (k - half));
            col[k] = w.contains(x, z) ? w.index(x, z) : -1;
            if (col[k] < 0) continue;
            lo = Math.min(lo, carved(plan, hy, col[k]));
            peak = Math.max(peak, hy.height[col[k]]);
            if (plan.isWater(col[k])) water = Math.max(water, plan.level[col[k]]);
        }
        if (lo == Integer.MAX_VALUE) return "<svg xmlns='http://www.w3.org/2000/svg'/>";
        int ref = water != Integer.MIN_VALUE ? water : c.level[s];
        int y0 = lo - 3, y1 = Math.max(ref + 6, Math.min(peak + 3, ref + 40));
        int pad = 40, legend = 30;
        double px = Math.min(820.0 / cols, 520.0 / (y1 - y0));
        int wpx = (int) Math.ceil(2 * pad + cols * px), hpx = (int) Math.ceil(2 * pad + legend + (y1 - y0) * px);
        int base = hpx - pad - legend;

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "<svg xmlns='http://www.w3.org/2000/svg' width='%d' height='%d' font-family='Helvetica' font-size='12'>", wpx, hpx));
        sb.append("<rect width='100%' height='100%' fill='#fbfbfa'/>");
        sb.append(String.format(Locale.ROOT, "<text x='%d' y='20' fill='#222'>%s</text>", pad, esc(title)));
        sb.append(String.format(Locale.ROOT, "<clipPath id='plot'><rect x='%d' y='%d' width='%.1f' height='%.1f'/></clipPath>",
            pad, pad, cols * px, (y1 - y0) * px));
        for (int y = (int) Math.ceil(y0 / 5.0) * 5; y <= y1; y += 5) {
            double py = base - (y - y0) * px;
            sb.append(String.format(Locale.ROOT, "<line x1='%d' x2='%.1f' y1='%.1f' y2='%.1f' stroke='#e4e4e0'/><text x='4' y='%.1f' fill='#888'>%d</text>",
                pad, pad + cols * px, py, py, py + 4, y));
        }
        sb.append("<g clip-path='url(#plot)'>");
        // One path per fill: adjacent rectangles in separate elements leave antialiased seams between columns.
        StringBuilder cutFill = new StringBuilder(), groundFill = new StringBuilder(), waterFill = new StringBuilder();
        for (int k = 0; k < cols; k++) {
            int i = col[k];
            if (i < 0) continue;
            double xa = pad + k * px, xb = pad + (k + 1) * px;
            int h = hy.height[i], cut = carved(plan, hy, i);
            rect(cutFill, xa, xb, base, px, y0, cut + 1, h + 1);
            rect(groundFill, xa, xb, base, px, y0, y0, cut + 1);
            if (plan.isWater(i)) rect(waterFill, xa, xb, base, px, y0, plan.bed[i] + 1, plan.level[i] + 1);
        }
        sb.append("<path fill='#efe3c8' d='").append(cutFill).append("'/>");
        sb.append("<path fill='#d8c8a4' d='").append(groundFill).append("'/>");
        sb.append("<path fill='#9cc0f0' d='").append(waterFill).append("'/>");
        sb.append(steps(col, k -> hy.height[k], base, px, y0, pad, "#8a6d4a", 1.5));
        sb.append(steps(col, k -> plan.isWater(k) ? plan.bed[k] : Integer.MIN_VALUE, base, px, y0, pad, "#555", 1));
        sb.append(steps(col, k -> plan.isWater(k) ? plan.level[k] : Integer.MIN_VALUE, base, px, y0, pad, "#1f6fdf", 2));
        for (int k = 0; k < cols; k++) {
            int ring = ringLevel(plan, hy, col[k]);
            if (ring == Integer.MIN_VALUE) continue;
            double y = base - (ring + 1 - y0) * px;
            sb.append(String.format(Locale.ROOT, "<rect x='%.1f' y='%.1f' width='%.1f' height='%.1f' fill='none' stroke='#d08030' stroke-width='1.5'/>",
                pad + k * px + 0.75, y + 0.75, px - 1.5, px - 1.5));
        }
        double mid = pad + (half + 0.5) * px;
        sb.append(String.format(Locale.ROOT, "<line x1='%.1f' x2='%.1f' y1='%d' y2='%d' stroke='#888' stroke-dasharray='3,3'/>", mid, mid, pad, base));
        sb.append("</g>");
        int ly = hpx - 10;
        sb.append(String.format(Locale.ROOT, "<text x='%d' y='%d' fill='#8a6d4a'>ground H</text><text x='%d' y='%d' fill='#b09868'>cut</text>"
                + "<text x='%d' y='%d' fill='#555'>bed</text><text x='%d' y='%d' fill='#1f6fdf'>water W</text><text x='%d' y='%d' fill='#d08030'>bank ring</text>",
            pad, ly, pad + 80, ly, pad + 120, ly, pad + 160, ly, pad + 240, ly));
        sb.append(String.format(Locale.ROOT, "<text x='%.0f' y='%d' fill='#888' text-anchor='end'>%d blocks across</text>", wpx - pad * 1.0, ly, cols));
        return sb.append("</svg>").toString();
    }

    /** Top of the ground the carve leaves: the bed under water, the cut top in bank columns, H elsewhere. */
    private static int carved(WaterPlan p, Hydrology hy, int i) {
        if (p.isWater(i)) return p.bed[i];
        if (p.kind[i] == WaterPlan.BANK) return Math.min(hy.height[i], p.level[i]);
        return hy.height[i];
    }

    /** Highest W among planned water 4-neighbours of a dry owned column, or MIN_VALUE when it is not in a bank ring. */
    private static int ringLevel(WaterPlan p, Hydrology hy, int i) {
        if (i < 0 || p.isWater(i) || !hy.in.owned()[i]) return Integer.MIN_VALUE;
        Window w = p.window;
        int x = w.x(i), z = w.z(i), level = Integer.MIN_VALUE;
        for (int d = 0; d < 4; d++) {
            int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
            if (!w.contains(nx, nz)) continue;
            int j = w.index(nx, nz);
            if (p.isWater(j) && hy.in.owned()[j]) level = Math.max(level, p.level[j]);
        }
        return level;
    }

    /** Appends the block span [from, to) of one column as a closed subpath. */
    private static void rect(StringBuilder path, double xa, double xb, int base, double px, int y0, int from, int to) {
        if (to <= from) return;
        path.append(String.format(Locale.ROOT, "M%.2f %.2fH%.2fV%.2fH%.2fz", xa, base - (to - y0) * px, xb, base - (from - y0) * px, xa));
    }

    /** Stepped outline of a per-column top (block y drawn at y + 1); MIN_VALUE breaks the line. */
    private static String steps(int[] col, java.util.function.IntUnaryOperator top, int base, double px, int y0, int pad, String color, double width) {
        StringBuilder sb = new StringBuilder();
        boolean open = false;
        for (int k = 0; k < col.length; k++) {
            int v = col[k] < 0 ? Integer.MIN_VALUE : top.applyAsInt(col[k]);
            if (v == Integer.MIN_VALUE) { if (open) { sb.append("'/>"); open = false; } continue; }
            if (!open) { sb.append(String.format(Locale.ROOT, "<polyline fill='none' stroke='%s' stroke-width='%.1f' points='", color, width)); open = true; }
            double py = base - (v + 1 - y0) * px;
            sb.append(String.format(Locale.ROOT, "%.1f,%.1f %.1f,%.1f ", pad + k * px, py, pad + (k + 1) * px, py));
        }
        if (open) sb.append("'/>");
        return sb.toString();
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }
}
