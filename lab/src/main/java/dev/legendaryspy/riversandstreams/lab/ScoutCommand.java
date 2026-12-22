package dev.legendaryspy.riversandstreams.lab;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;

/**
 * lab scout: summarizes every region in a square of lattice cells from coarse heights and climate, and prints the
 * best match for each fixture kind. Cheap: one coarse sample per 32 x 32 blocks.
 */
final class ScoutCommand {
    private ScoutCommand() {}

    record Summary(long id, double land, double meanH, double relief, double temp, double veg, double belowSeaLand) {}

    static int run(Lab.Options o) throws Exception {
        long seed = o.getLong("seed", 42);
        int radius = o.getInt("radius", 6);
        TerrainSource src = Sources.world(o.get("source", "mc"), seed).terrain();
        Params p = Params.defaults();
        RegionGrid grid = new RegionGrid(seed, p);
        int per = p.regionSpacing() / p.coarseCell();
        int cells = (2 * radius + 1) * per;
        int c0 = -radius * per;
        short[] h = new short[cells * cells];
        float[] temp = new float[cells * cells], veg = new float[cells * cells];
        int tiles = cells / 64;
        IntStream.range(0, tiles * tiles).parallel().forEach(t -> {
            int tx = t % tiles, tz = t / tiles;
            short[] th = src.coarseHeights(c0 + tx * 64, c0 + tz * 64, 64, 64, p.coarseCell());
            ClimateGrid c = src.climate(((c0 + tx * 64) * 32 + 16) >> 2, ((c0 + tz * 64) * 32 + 16) >> 2, 64, 64, 8);
            for (int z = 0; z < 64; z++)
                for (int x = 0; x < 64; x++) {
                    int o2 = (tz * 64 + z) * cells + tx * 64 + x;
                    h[o2] = th[z * 64 + x];
                    temp[o2] = c.temperature()[z * 64 + x];
                    veg[o2] = c.vegetation()[z * 64 + x];
                }
        });
        java.util.Map<Long, double[]> acc = new java.util.HashMap<>();
        for (int z = 0; z < cells; z++)
            for (int x = 0; x < cells; x++) {
                int i = z * cells + x;
                long id = grid.regionOf(c0 + x, c0 + z);
                double[] a = acc.computeIfAbsent(id, k -> new double[8]);
                boolean land = h[i] >= src.seaLevel() - 8; // coarse heights read about 8 blocks low
                a[0]++; if (land) { a[1]++; a[2] += h[i]; a[3] += h[i] * (double) h[i]; a[4] += temp[i]; a[5] += veg[i]; }
                a[6] = Math.max(a[6], h[i]);
            }
        List<Summary> all = new ArrayList<>();
        for (var e : acc.entrySet()) {
            double[] a = e.getValue();
            if (a[0] < 600) continue; // cut off by the scan square
            double n = Math.max(1, a[1]), mean = a[2] / n;
            all.add(new Summary(e.getKey(), a[1] / a[0], mean, Math.sqrt(Math.max(0, a[3] / n - mean * mean)), a[4] / n, a[5] / n, 0));
        }
        // A coastal plain with rivers: about half land, temperate (below the warm band) and not arid.
        pick(all, "coastal", s -> s.land > 0.4 && s.land < 0.7 && s.temp < 0.2 && s.temp > -0.45 && s.veg > -0.1,
            s -> -Math.abs(s.land - 0.55) + 0.5 * s.veg);
        pick(all, "mountain-basins", s -> s.land > 0.9, s -> s.relief + s.meanH / 10);
        pick(all, "desert", s -> s.land > 0.85, s -> s.temp - Math.max(0, s.veg));
        pick(all, "jungle-swamp", s -> s.land > 0.75, s -> s.veg + 0.5 * s.temp);
        pick(all, "frozen-peaks", s -> s.land > 0.85, s -> -s.temp + s.meanH / 200);
        pick(all, "lowland", s -> s.land > 0.9, s -> -s.relief - Math.abs(s.meanH - 75) / 10);
        System.out.printf(Locale.ROOT, "%d regions scanned, mean land %.2f%n", all.size(), all.stream().mapToDouble(Summary::land).average().orElse(0));
        return 0;
    }

    private static void pick(List<Summary> all, String name, java.util.function.Predicate<Summary> ok,
                             java.util.function.ToDoubleFunction<Summary> score) {
        all.stream().filter(ok).max(Comparator.comparingDouble(score)).ifPresentOrElse(s -> System.out.printf(Locale.ROOT,
            "%-16s region %d,%d  land %.2f  meanH %.0f  relief %.1f  temp %.2f  veg %.2f%n", name, RegionGrid.lx(s.id), RegionGrid.lz(s.id),
            s.land, s.meanH, s.relief, s.temp, s.veg), () -> System.out.println(name + " none"));
    }
}
