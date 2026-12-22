package dev.legendaryspy.riversandstreams.lab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.check.Invariants.Violation;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.region.RegionPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.lab.world.CarveBox;
import dev.legendaryspy.riversandstreams.lab.world.World;

/**
 * lab check: plans a block of regions and reports V3 (order and thread independence of plans, pins agreed
 * by both sides, chunk-order independence at carved seams), V4, V5, V10 on the plans, and V6, V7, V8 on carved
 * boxes of real blocks around every pin and around sampled stream columns.
 */
final class CheckCommand {
    private CheckCommand() {}

    /** A fixture: a named region of a seed (lab/fixtures.txt). */
    record Fixture(String name, long seed, String region) {}

    static List<Fixture> fixtures(Path file) throws java.io.IOException {
        List<Fixture> out = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\\s+");
            out.add(new Fixture(f[0], Long.parseLong(f[1]), f[2]));
        }
        return out;
    }

    static int run(Lab.Options o) throws Exception {
        if (o.has("seed")) return runOne(o, o.getLong("seed", 42), o.get("region", "0,0"), o.get("source", "mc") + "-" + o.get("seed", "")).pass() ? 0 : 1;
        int failed = 0;
        List<Fixture> all = fixtures(Path.of(o.get("fixtures", "lab/fixtures.txt")));
        if (o.get("source", "mc").equals("mc"))
            for (long seed : all.stream().map(Fixture::seed).distinct().toList()) if (!v1(seed, o.getInt("v1-tiles", 8))) failed++;
        for (Fixture f : all) {
            System.out.println("== " + f.name());
            if (!runOne(o, f.seed(), f.region(), f.name()).pass()) failed++;
        }
        System.out.println(failed == 0 ? "check: all fixtures passed" : "check: " + failed + " fixtures failed");
        return failed == 0 ? 0 : 1;
    }

    /** V1 (terrain-mc): planner heights, water and cap summary against vanilla's own noise chunks and real blocks. */
    static boolean v1(long seed, int tiles) {
        long t0 = System.nanoTime();
        var r = dev.legendaryspy.riversandstreams.terrain.TerrainChecks.v1(seed, tiles);
        System.out.printf(Locale.ROOT, "V1 seed %d: %d columns, mismatches height %d water %d cap %d blocks %d (surface extensions %d)  %.1f s  %s%n",
            seed, r.columns(), r.heightMismatches(), r.waterMismatches(), r.capMismatches(), r.blockMismatches(),
            r.surfaceExtensionColumns(), (System.nanoTime() - t0) / 1e9, r.pass() ? "PASS" : "FAIL");
        return r.pass();
    }

    /** @param pins pins on borders inside the checked block, each listed by both of its regions when it passes */
    record Outcome(boolean pass, int pins) {}

    static Outcome runOne(Lab.Options o, long seed, String regionArg, String label) throws Exception {
        String sourceName = o.get("source", "mc");
        World world = Sources.world(sourceName, seed);
        Params p = Sources.params();
        int span = o.getInt("span", 2);
        int boxesPerRegion = o.getInt("boxes", 6);
        Path out = o.out("lab-out/check").resolve(label);
        Files.createDirectories(out);
        Progress progress = new Progress(out.resolve("progress.txt"));

        List<Long> regions = new ArrayList<>();
        String[] at = regionArg.split(",");
        int lx0 = Integer.parseInt(at[0].trim()), lz0 = Integer.parseInt(at[1].trim());
        for (int dz = 0; dz < span; dz++) for (int dx = 0; dx < span; dx++) regions.add(RegionGrid.id(lx0 + dx, lz0 + dz));

        // V3 (plans): sequential in one order vs 8 threads in the reverse order, fresh planners.
        long t0 = System.nanoTime();
        RegionPlanner a = new RegionPlanner(world.terrain(), p, seed, 64);
        Map<Long, RegionPlan> plans = new HashMap<>();
        for (int k = 0; k < regions.size(); k++) {
            plans.put(regions.get(k), a.plan(regions.get(k)));
            progress.step("plan", k + 1, regions.size(), t0);
        }
        double planMs = (System.nanoTime() - t0) / 1e6;
        RegionPlanner b = new RegionPlanner(world.terrain(), p, seed, 64);
        int planMismatch = 0;
        try (ExecutorService ex = Executors.newFixedThreadPool(8)) {
            List<Future<RegionPlan>> fs = new ArrayList<>();
            for (int k = regions.size() - 1; k >= 0; k--) { long id = regions.get(k); fs.add(ex.submit(() -> b.plan(id))); }
            for (Future<RegionPlan> f : fs) {
                RegionPlan r = f.get();
                if (hash(r) != hash(plans.get(r.id()))) planMismatch++;
            }
        }

        // V3 (pins): both sides of every border list the same pins.
        int pinMismatch = 0, pins = 0, orphans = 0;
        for (long r : regions) {
            RegionPlan pr = plans.get(r);
            orphans += pr.orphanPins();
            for (Pin pin : pr.pins()) {
                long other = pin.upstreamRegion() == r ? pin.downstreamRegion() : pin.upstreamRegion();
                if (!plans.containsKey(other)) continue;
                pins++;
                if (!plans.get(other).pins().contains(pin)) pinMismatch++;
            }
        }

        // V4, V5, V10 on plans.
        Map<String, Integer> counts = new java.util.TreeMap<>();
        List<Violation> samples = new ArrayList<>();
        for (long r : regions) {
            var fp = plans.get(r).fine();
            tally(counts, samples, "V4", Invariants.v4Banks(fp));
            tally(counts, samples, "V5", Invariants.v5Monotone(fp));
            tally(counts, samples, "V10", Invariants.v10Ends(fp));
        }

        // Carved boxes around pins and sampled stream columns: V6, V7, V8, chunk-order independence.
        List<int[]> boxes = new ArrayList<>();
        Random rnd = new Random(seed);
        for (long r : regions) {
            RegionPlan pr = plans.get(r);
            for (Pin pin : pr.pins()) if (pin.upstreamRegion() == r && regions.contains(pin.downstreamRegion())) boxes.add(new int[]{pin.ax(), pin.az()});
            WaterPlan wp = pr.fine().water();
            boolean[] own = pr.fine().hydrology().in.owned();
            List<Integer> water = new ArrayList<>();
            for (int i = 0; i < own.length; i++) if (own[i] && wp.kind[i] != WaterPlan.NONE && wp.kind[i] != WaterPlan.BANK) water.add(i);
            for (int k = 0; k < boxesPerRegion && !water.isEmpty(); k++) {
                int i = water.get(rnd.nextInt(water.size()));
                boxes.add(new int[]{wp.window.x(i), wp.window.z(i)});
            }
        }
        int unstable = 0, preUnstable = 0, orderDiff = 0, seals = 0, waterBlocks = 0;
        double carveMs = 0, simMs = 0, decorMs = 0;
        dev.legendaryspy.riversandstreams.core.decor.Decorator.Stats decor = dev.legendaryspy.riversandstreams.core.decor.Decorator.Stats.NONE;
        long t1 = System.nanoTime();
        for (int k = 0; k < boxes.size(); k++) {
            int[] c = boxes.get(k);
            CarveBox.Result res = CarveBox.run(world, a, (c[0] >> 4) - 3, (c[1] >> 4) - 3, 6, seed + k);
            unstable += res.unstable().size();
            preUnstable += res.preexisting();
            tally(counts, samples, "V6", res.unstable());
            if (!res.orderIndependent()) orderDiff++;
            seals += res.stats().seals();
            waterBlocks += res.stats().water();
            carveMs += res.carveMs();
            simMs += res.simMs();
            decorMs += res.decorMsPerChunk();
            decor = decor.plus(res.decor());
            List<Violation> v7 = new ArrayList<>(), v8 = new ArrayList<>();
            for (Violation v : res.violations()) (v.test().equals("V7") ? v7 : v8).add(v);
            tally(counts, samples, "V7", v7);
            if (o.has("explain") && !v7.isEmpty()) {
                Violation v = v7.get(0);
                Probe.print(a.plan(a.grid().regionAtBlock(v.x(), v.z())).fine(), res.after(), v.x() + "," + v.z() + "," + v.y());
            }
            tally(counts, samples, "V8", v8);
            progress.step("carve", k + 1, boxes.size(), t1);
        }

        boolean pass = planMismatch == 0 && pinMismatch == 0 && orderDiff == 0
            && counts.values().stream().allMatch(x -> x == 0);
        String report = String.format(Locale.ROOT,
            "check %s seed %d: %d regions planned in %.0f ms (%.0f ms each)%n"
                + "  V3 plans 1 vs 8 threads, reversed order: %d mismatches%n"
                + "  V3 pins agreed by both sides: %d of %d (orphans %d)%n"
                + "  V3 chunk order at %d carved boxes: %d differ%n"
                + "  V4 %d  V5 %d  V10 %d  V7 %d  V8 %d  V6 unstable %d (vanilla's own unsettled water, ignored: %d)%n"
                + "  carving %.1f ms per box (%d water blocks, %d seals), sim check %.0f ms per box%n"
                + "  decor %.3f ms per chunk: %s%n"
                + "  %s",
            sourceName, seed, regions.size(), planMs, planMs / regions.size(), planMismatch, pins - pinMismatch, pins, orphans,
            boxes.size(), orderDiff, counts.getOrDefault("V4", 0), counts.getOrDefault("V5", 0), counts.getOrDefault("V10", 0),
            counts.getOrDefault("V7", 0), counts.getOrDefault("V8", 0), unstable, preUnstable, carveMs / Math.max(1, boxes.size()),
            waterBlocks, seals, simMs / Math.max(1, boxes.size()), decorMs / Math.max(1, boxes.size()), decor, pass ? "PASS" : "FAIL");
        System.out.println(report);
        samples.stream().limit(12).forEach(v -> System.out.println("    - " + v));
        if (o.has("v4hist")) {
            Map<String, Integer> h = new java.util.TreeMap<>();
            for (long r : regions)
                for (Violation v : Invariants.v4Banks(plans.get(r).fine())) h.merge(v.detail().replaceAll(".*\\(", "("), 1, Integer::sum);
            System.out.println("  V4 by neighbour and water kind: " + h);
        }
        Files.writeString(out.resolve("report.txt"), report + "\n");
        return new Outcome(pass, pins);
    }

    private static void tally(Map<String, Integer> counts, List<Violation> samples, String test, List<Violation> v) {
        counts.merge(test, v.size(), Integer::sum);
        samples.addAll(v.subList(0, Math.min(3, v.size())));
    }

    /** Hash of every owned column of a region plan. */
    static long hash(RegionPlan r) {
        WaterPlan wp = r.fine().water();
        boolean[] own = r.fine().hydrology().in.owned();
        long h = 1125899906842597L;
        for (int i = 0; i < own.length; i++) if (own[i]) h = 31 * h + Column.of(wp, i) * 0x9E3779B97F4A7C15L + i;
        return h;
    }
}
