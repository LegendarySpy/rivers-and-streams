package dev.legendaryspy.riversandstreams.lab;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.region.RegionPlan;
import dev.legendaryspy.riversandstreams.lab.render.Seals;

/**
 * Per-region numbers for metrics.json and the console summary: the invariants a plan can answer,
 * quality numbers, timings. Everything is counted over the region's owned columns, so adjacent regions never count
 * the same stream, lake or seal twice.
 *
 * <p>The terrain source exposes no biome, so "by biome" is by climate class from the planner's own climate inputs:
 * dry where the evaporation factor is at least 0.5 (hot and arid, where closed lakes belong), wet where wetness is in
 * the upper 40% of its range, moderate otherwise.
 */
final class RegionMetrics {
    private RegionMetrics() {}

    private static final String[] CLIMATES = {"wet", "moderate", "dry"};

    /** Totals for the console line. */
    record Summary(int owned, int lakes, int closed, int pools, double streamKm) {}

    static Summary summary(RegionPlan r) {
        Hydrology hy = r.fine().hydrology();
        boolean[] own = hy.in.owned();
        int owned = 0, lakes = 0, closed = 0, pools = 0, samples = 0;
        for (boolean o : own) if (o) owned++;
        for (Lake l : hy.lakes) {
            if (!l.holdsWater() || !own[l.lowest]) continue;
            if (l.kind == Lake.Kind.POOL) pools++;
            else { lakes++; if (l.kind == Lake.Kind.CLOSED) closed++; }
        }
        for (Reach rc : r.fine().channels().reaches())
            for (int s = 0; s < rc.line.size; s++) if (ownedAt(r.fine(), rc.line, s) >= 0) samples++;
        return new Summary(owned, lakes, closed, pools, samples / 1000.0);
    }

    static String line(RegionPlan r, Summary m) {
        var t = r.timings();
        var f = r.fine();
        return String.format(Locale.ROOT,
            "region %d,%d  %.2f km2  total %.0f ms (terrain %.0f, climate %.0f, coarse %.0f, pins %.0f, fine %.0f: flood %.0f network %.0f channels %.0f)%n"
                + "  reaches %d  stream %.1f km  lakes %d (closed %d)  pools %d  pins %d  orphans %d  conflicts %d",
            RegionGrid.lx(r.id()), RegionGrid.lz(r.id()), m.owned() / 1e6, t.total(), t.terrain(), t.climate(), t.coarse(), t.pins(), t.fine(),
            f.timings().flood(), f.timings().network(), f.timings().channels(),
            f.channels().reaches().size(), m.streamKm(), m.lakes(), m.closed(), m.pools(), r.pins().size(), r.orphanPins(),
            f.channels().conflicts().size());
    }

    /**
     * @param seals    the seal forecast
     * @param planBytes size of plan.bin
     */
    static String json(RegionPlan r, Params p, Summary m, Seals.Forecast seals, int planBytes) {
        FinePlan f = r.fine();
        Hydrology hy = f.hydrology();
        WaterPlan wp = f.water();
        Window w = wp.window;
        boolean[] own = hy.in.owned();
        double km2 = m.owned() / 1e6;

        // Climate class areas and stream length per class; thin caps under the stream.
        int[] climateOf = new int[w.size()];
        double[] area = new double[CLIMATES.length], streamBlocks = new double[CLIMATES.length];
        for (int i = 0; i < w.size(); i++) {
            climateOf[i] = climate(hy, p, i);
            if (own[i]) area[climateOf[i]]++;
        }
        int samples = 0, thin = 0;
        for (Reach rc : f.channels().reaches())
            for (int s = 0; s < rc.line.size; s++) {
                int i = ownedAt(f, rc.line, s);
                if (i < 0) continue;
                samples++;
                streamBlocks[climateOf[i]]++;
                if (hy.thinCap[i]) thin++;
            }
        double streamKm = samples / 1000.0;
        Map<String, Object> byClimate = new LinkedHashMap<>();
        for (int k = 0; k < CLIMATES.length; k++) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("areaShare", area[k] / Math.max(1, m.owned()));
            c.put("streamKmPerKm2", area[k] > 0 ? streamBlocks[k] / 1000.0 / (area[k] / 1e6) : 0.0);
            byClimate.put(CLIMATES[k], c);
        }

        // Lakes: size histogram over power-of-two area bins (key = bin's lower bound in columns), kind by climate.
        Map<Integer, Integer> sizes = new TreeMap<>();
        Map<String, Object> lakesByClimate = new LinkedHashMap<>();
        int[][] openClosed = new int[CLIMATES.length][2];
        for (Lake l : hy.lakes) {
            if (!l.holdsWater() || !own[l.lowest] || l.kind == Lake.Kind.POOL) continue;
            sizes.merge(Integer.highestOneBit(Math.max(1, l.area())), 1, Integer::sum);
            openClosed[climateOf[l.lowest]][l.kind == Lake.Kind.CLOSED ? 1 : 0]++;
        }
        for (int k = 0; k < CLIMATES.length; k++) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("open", openClosed[k][0]);
            c.put("closed", openClosed[k][1]);
            lakesByClimate.put(CLIMATES[k], c);
        }
        Map<String, Object> histogram = new LinkedHashMap<>();
        sizes.forEach((bin, n) -> histogram.put(Integer.toString(bin), n));

        int[] drops = drops(f);
        int border = border(w, own);
        double[] cut = cutDepth(f);
        double perKm = Math.max(streamKm, 1e-9);

        Map<String, Object> inv = new LinkedHashMap<>();
        inv.put("V4", Invariants.v4Banks(f).size());
        inv.put("V5", Invariants.v5Monotone(f).size());
        inv.put("V10", Invariants.v10Ends(f).size());
        inv.put("orphanPins", r.orphanPins());

        Map<String, Object> q = new LinkedHashMap<>();
        q.put("streamKmPerKm2", streamKm / km2);
        q.put("byClimate", byClimate);
        q.put("lakesPerKm2", m.lakes() / km2);
        q.put("lakeAreaHistogram", histogram);
        q.put("lakesByClimate", lakesByClimate);
        q.put("stepsPerKm", drops[0] / perKm);
        q.put("cascadesPerKm", drops[1] / perKm);
        q.put("fallsPerKm", drops[2] / perKm);
        q.put("predictedSeals", seals.total());
        q.put("predictedSealsPerKm", seals.total() / perKm);
        q.put("predictedChannelSealsPerKm", seals.channel() / perKm);
        q.put("borderKm", border / 1000.0);
        q.put("orphanPinsPer100Km", border > 0 ? r.orphanPins() / (border / 1e5) : 0.0);
        q.put("cutDepthMean", cut[0]);
        q.put("cutDepthMax", (int) cut[1]);
        q.put("cutColumns", (int) cut[2]);
        q.put("thinCapStreamShare", samples > 0 ? thin / (double) samples : 0.0);

        var t = r.timings();
        var ft = f.timings();
        Map<String, Object> ms = new LinkedHashMap<>();
        ms.put("terrain", t.terrain());
        ms.put("climate", t.climate());
        ms.put("coarse", t.coarse());
        ms.put("pins", t.pins());
        ms.put("fine", t.fine());
        ms.put("flood", ft.flood()); // includes lakes: Planner times them as part of the hydrology pass
        ms.put("network", ft.network());
        ms.put("channels", ft.channels());
        ms.put("total", t.total());

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("region", List.of(RegionGrid.lx(r.id()), RegionGrid.lz(r.id())));
        root.put("window", List.of(w.x0(), w.z0(), w.width(), w.depth()));
        root.put("ownedColumns", m.owned());
        int channelCols = 0;
        for (int i = 0; i < w.size(); i++) if (own[i] && wp.kind[i] == WaterPlan.CHANNEL) channelCols++;
        root.put("channelColumns", channelCols);
        root.put("reaches", f.channels().reaches().size());
        root.put("streamKm", streamKm);
        root.put("lakes", m.lakes());
        root.put("closedLakes", m.closed());
        root.put("pools", m.pools());
        root.put("pins", r.pins().size());
        root.put("orphanPins", r.orphanPins());
        root.put("conflicts", f.channels().conflicts().size());
        root.put("planBytes", planBytes);
        root.put("invariants", inv);
        root.put("quality", q);
        root.put("ms", ms);
        return Json.write(root) + "\n";
    }

    /** Owned window column under centerline sample s, or -1. */
    private static int ownedAt(FinePlan f, Centerline c, int s) {
        Window w = f.water().window;
        int x = (int) Math.floor(c.x[s]), z = (int) Math.floor(c.z[s]);
        if (!w.contains(x, z)) return -1;
        int i = w.index(x, z);
        return f.hydrology().in.owned()[i] ? i : -1;
    }

    private static int climate(Hydrology hy, Params p, int i) {
        if (hy.in.dryness()[i] >= 0.5f) return 2;
        double wet = (hy.in.wetness()[i] - p.wetDry()) / (1 - p.wetDry());
        return wet >= 0.6 ? 0 : 1;
    }

    /**
     * Steps, cascades and falls over every reach, {steps, cascades, falls}. ChannelBuilder marks none explicitly: a
     * step is wherever W drops between consecutive samples. Drops 1 or 2 samples apart form one group (a
     * cascade is steps 1 to 2 blocks apart); a group dropping 1 block is a step, 2 to 4 a cascade, 5 or more a fall.
     * The drop from a lake outlet's L into the reach and from the reach's end onto its junction, lake, sea, existing
     * water or pin level count too, so hanging valleys and falls between lakes show up.
     */
    private static int[] drops(FinePlan f) {
        int[] out = new int[3];
        List<Reach> reaches = f.channels().reaches();
        for (Reach r : reaches) {
            Centerline c = r.line;
            int n = c.size;
            int[] lv = new int[n + 2];
            int len = 0;
            if (r.start == Reach.Start.LAKE_OUTLET && f.hydrology().lakes.get(r.startTarget).holdsWater())
                lv[len++] = f.hydrology().lakes.get(r.startTarget).level;
            for (int s = 0; s < n; s++) lv[len++] = c.level[s];
            Integer end = switch (r.end) {
                case JUNCTION -> reaches.get(r.endTarget).line.level[0];
                case LAKE -> f.hydrology().lakes.get(r.endTarget).holdsWater() ? f.hydrology().lakes.get(r.endTarget).level : null;
                case SEA, WATER, PIN -> r.endLevel;
                case SINK -> null;
            };
            if (end != null) lv[len++] = end;
            int group = 0, last = Integer.MIN_VALUE / 2;
            for (int k = 1; k < len; k++) {
                int d = lv[k - 1] - lv[k];
                if (d <= 0) continue;
                if (k - last > 2 && group > 0) { out[kind(group)]++; group = 0; }
                group += d;
                last = k;
            }
            if (group > 0) out[kind(group)]++;
        }
        return out;
    }

    private static int kind(int drop) { return drop >= 5 ? 2 : drop >= 2 ? 1 : 0; }

    /** Border length in blocks: owned columns' sides facing a column of another region. */
    private static int border(Window w, boolean[] own) {
        int edges = 0;
        for (int i = 0; i < w.size(); i++) {
            if (!own[i]) continue;
            int x = w.x(i), z = w.z(i);
            for (int d = 0; d < 4; d++) {
                int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
                if (!w.contains(nx, nz) || !own[w.index(nx, nz)]) edges++;
            }
        }
        return edges;
    }

    /**
     * Cut depth above water, H - W, over owned channel columns whose ground is above W and owned bank-cut columns,
     * {mean, max, columns}. A bank column takes the W of the nearest channel water (8-connected through bank columns,
     * the higher W on ties), the same source level ChannelBuilder slopes the bank from.
     */
    private static double[] cutDepth(FinePlan f) {
        Hydrology hy = f.hydrology();
        WaterPlan p = f.water();
        Window w = p.window;
        boolean[] own = hy.in.owned();
        int n = w.size();
        int[] src = new int[n], dist = new int[n], queue = new int[n];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++)
            if (p.kind[i] == WaterPlan.CHANNEL) { dist[i] = 0; src[i] = p.level[i]; queue[tail++] = i; }
        while (head < tail) {
            int c = queue[head++], x = w.x(c), z = w.z(c);
            for (int d = 0; d < 8; d++) {
                int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
                if (!w.contains(nx, nz)) continue;
                int j = w.index(nx, nz);
                if (p.kind[j] != WaterPlan.BANK) continue;
                if (dist[j] == Integer.MAX_VALUE) { dist[j] = dist[c] + 1; src[j] = src[c]; queue[tail++] = j; }
                else if (dist[j] == dist[c] + 1) src[j] = Math.max(src[j], src[c]);
            }
        }
        double sum = 0;
        int max = 0, count = 0;
        for (int i = 0; i < n; i++) {
            if (!own[i] || dist[i] == Integer.MAX_VALUE) continue;
            int depth = hy.height[i] - src[i];
            if (depth <= 0) continue;
            sum += depth;
            max = Math.max(max, depth);
            count++;
        }
        return new double[]{count > 0 ? sum / count : 0, max, count};
    }

    /** Minimal JSON writer for maps, lists and numbers: metrics.json is the only JSON the lab writes. */
    private static final class Json {
        /** One top-level key per line, nested values inline. */
        static String write(Object v) {
            StringBuilder sb = new StringBuilder();
            write(sb, v, true);
            return sb.toString();
        }

        private static void write(StringBuilder sb, Object v, boolean top) {
            switch (v) {
                case Map<?, ?> m -> {
                    sb.append('{');
                    boolean first = true;
                    for (var e : m.entrySet()) {
                        if (!first) sb.append(',');
                        if (top) sb.append("\n  ");
                        first = false;
                        sb.append('"').append(e.getKey()).append("\":");
                        write(sb, e.getValue(), false);
                    }
                    sb.append(top ? "\n}" : "}");
                }
                case List<?> l -> {
                    sb.append('[');
                    for (int k = 0; k < l.size(); k++) { if (k > 0) sb.append(','); write(sb, l.get(k), false); }
                    sb.append(']');
                }
                case Double d -> sb.append(String.format(Locale.ROOT, "%.3f", d));
                default -> sb.append(v);
            }
        }
    }
}
