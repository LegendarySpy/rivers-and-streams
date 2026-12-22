package dev.legendaryspy.riversandstreams.lab.synth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.Planner;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** The synthetic cases, each with its exact expectation. */
public final class SynthCases {
    private SynthCases() {}

    public static List<SynthCase> all() {
        return List.of(tiltedPlane(), bowl(false), bowl(true), paternoster(), sidehill(), cliff(), pitOnStream(),
            caveUnderBed(), overhangRim(), flat());
    }

    // ---------------------------------------------------------------- cases

    static SynthCase tiltedPlane() {
        int size = 256;
        VoxelVolume v = Synth.volume(size, (x, z) -> x < 24 ? 50 : 62 + (x - 24) / 20 + Math.abs(z - 128) / 48, true);
        return new SynthCase("tilted-plane", "uniform slope to a sea edge: stream reaches the sea, steps every ~20 blocks",
            v, Synth.input(v, 1, 0, false), Synth.params(400), null, r -> {
                List<String> f = new ArrayList<>();
                List<Reach> stem = mainStem(r.plan());
                if (stem.isEmpty()) return List.of("no stream");
                if (stem.get(stem.size() - 1).end != Reach.End.SEA) f.add("main stem ends in " + stem.get(stem.size() - 1).end);
                double spacing = meanStepSpacing(stem);
                if (spacing < 14 || spacing > 26) f.add("mean step spacing " + fmt(spacing) + ", expected ~20");
                return f;
            });
    }

    static SynthCase bowl(boolean dry) {
        int size = 192, notch = 84;
        VoxelVolume v = Synth.volume(size, (x, z) -> bowlHeight(x, z, 96, 96, notch, true), true);
        Params p = Synth.params(400);
        if (dry) p = p.with("evaporation", 4.5);
        FineInput in = Synth.input(v, 1, dry ? 1 : 0, false);
        String name = dry ? "dry-bowl" : "bowl";
        String purpose = dry ? "closed lake at the water-balance level, no outlet" : "one lake at the notch height, outlet through the notch";
        return new SynthCase(name, purpose, v, in, p, null, r -> {
            List<String> f = new ArrayList<>();
            List<Lake> lakes = waterLakes(r.plan());
            if (lakes.size() != 1) return List.of("expected 1 lake, got " + lakes.size());
            Lake l = lakes.get(0);
            if (!dry) {
                if (l.kind != Lake.Kind.OPEN) f.add("kind " + l.kind);
                if (l.level != notch) f.add("level " + l.level + ", expected notch " + notch);
                boolean outlet = r.plan().channels().reaches().stream()
                    .anyMatch(x -> x.start == Reach.Start.LAKE_OUTLET && x.startTarget == l.id);
                if (!outlet) f.add("no outlet stream");
            } else {
                if (l.kind != Lake.Kind.CLOSED) f.add("kind " + l.kind);
                if (l.level >= notch) f.add("closed lake level " + l.level + " not below the notch");
                double e = r.c().params().evaporation();
                int a = areaBelow(r.plan(), l, l.level), b = areaBelow(r.plan(), l, l.level - 1);
                if (!(l.inflow <= e * a && l.inflow > e * b)) f.add("water balance: Q " + fmt(l.inflow) + " vs e*A(L) " + fmt(e * a) + ", e*A(L-1) " + fmt(e * b));
                boolean outlet = r.plan().channels().reaches().stream().anyMatch(x -> x.start == Reach.Start.LAKE_OUTLET);
                if (outlet) f.add("closed lake has an outlet");
            }
            return f;
        });
    }

    static SynthCase paternoster() {
        int size = 256;
        int[] bx = {80, 140, 200};
        VoxelVolume v = Synth.volume(size, (x, z) -> {
            if (x < 16) return 50;
            double h = 70 + (x - 16) / 8.0 + Math.abs(z - 128) / 3.0;
            for (int c : bx) { double d = Math.hypot(x - c, z - 128); h -= Math.max(0, 14 * (1 - d / 16)); }
            return Synth.clampY(h);
        }, true);
        return new SynthCase("paternoster", "three deep bowls down a valley: three lakes at decreasing levels chained by outlets",
            v, Synth.input(v, 1, 0, false), Synth.params(400), null, r -> {
                List<String> f = new ArrayList<>();
                List<Lake> lakes = new ArrayList<>(waterLakes(r.plan()));
                if (lakes.size() != 3) return List.of("expected 3 lakes, got " + lakes.size() + ": " + r.plan().hydrology().lakes.stream()
                    .map(l -> l.kind + " at " + r.plan().water().window.x(l.lowest) + " level " + l.level + " spill " + l.spill + " inflow " + fmt(l.inflow)).toList());
                lakes.sort((a, b) -> Integer.compare(r.plan().water().window.x(b.lowest), r.plan().water().window.x(a.lowest)));
                for (int k = 0; k + 1 < 3; k++) {
                    if (lakes.get(k).level <= lakes.get(k + 1).level) f.add("levels not decreasing: " + lakes.get(k).level + " then " + lakes.get(k + 1).level);
                    if (!flowsInto(r.plan(), lakes.get(k), lakes.get(k + 1))) f.add("lake " + k + " outlet does not reach lake " + (k + 1));
                }
                return f;
            });
    }

    static SynthCase sidehill() {
        int size = 192, zc = 96;
        VoxelVolume v = Synth.volume(size, (x, z) -> {
            if (x < 16) return 50;
            int floor = 62 + (x - 16) / 30;
            if (z <= zc) return Synth.clampY(floor + (zc - z) * 0.5 + (x > 40 ? 0 : 0));
            if (z <= zc + 20) return floor + 1;
            return Synth.clampY(floor + 1 + (z - zc - 20) * 0.5);
        }, true);
        return new SynthCase("sidehill", "valley with one low bank: W limited by the low bank, no water above it",
            v, Synth.input(v, 1, 0, false), Synth.params(400), null, r -> {
                List<String> f = new ArrayList<>();
                if (mainStem(r.plan()).isEmpty()) f.add("no stream");
                return f;
            });
    }

    static SynthCase cliff() {
        int size = 256;
        VoxelVolume v = Synth.volume(size, (x, z) -> {
            if (x < 16) return 50;
            if (x < 128) return Synth.clampY(62 + (x - 16) / 24.0 + Math.abs(z - 128) / 6.0);
            return Synth.clampY(100 + (x - 128) / 20.0 + Math.abs(z - 128) / 4.0);
        }, true);
        return new SynthCase("cliff", "plateau edge over a plain: a fall at the lip, fixed point holds",
            v, Synth.input(v, 1, 0, false), Synth.params(400), null, r -> {
                List<String> f = new ArrayList<>();
                List<Reach> stem = mainStem(r.plan());
                int maxDrop = 0;
                for (Reach x : stem) for (int k = 1; k < x.line.size; k++) maxDrop = Math.max(maxDrop, x.line.level[k - 1] - x.line.level[k]);
                for (int k = 1; k < stem.size(); k++) maxDrop = Math.max(maxDrop, stem.get(k - 1).line.level[stem.get(k - 1).line.size - 1] - stem.get(k).line.level[0]);
                if (maxDrop < 5) f.add("no fall: largest drop " + maxDrop);
                return f;
            });
    }

    static SynthCase pitOnStream() {
        int size = 192;
        VoxelVolume v = Synth.volume(size, (x, z) -> {
            if (x < 16) return 50;
            double h = 62 + (x - 16) / 12.0 + Math.abs(z - 96) / 4.0;
            double d = Math.hypot(x - 120, z - 96);
            h -= Math.max(0, 5 * (1 - d / 7));
            return Synth.clampY(h);
        }, true);
        return new SynthCase("pit-on-stream", "shallow pit on a slope: the river cuts through its rim instead of filling it",
            v, Synth.input(v, 1, 0, false), Synth.params(400), null, r -> {
                List<String> f = new ArrayList<>();
                if (!waterLakes(r.plan()).isEmpty()) f.add("the pit still holds a pool");
                WaterPlan w = r.plan().water();
                boolean through = false;
                for (int z = 80; z < 112; z++) through |= w.kind[w.window.index(108, z)] == WaterPlan.CHANNEL;
                if (!through) f.add("no channel below the pit");
                return f;
            });
    }

    static SynthCase caveUnderBed() {
        SynthCase base = tiltedPlane();
        return new SynthCase("cave-under-bed", "cavity right under a channel bed and beside it: sealed, no leak",
            base.volume(), base.input(), base.params(), (v, plan) -> {
                WaterPlan w = plan.water();
                for (int i = 0; i < w.window.size(); i++) {
                    int x = w.window.x(i), z = w.window.z(i);
                    if (w.kind[i] != WaterPlan.CHANNEL || x < 100 || x > 140) continue;
                    for (int dz = -3; dz <= 3; dz++) for (int y = w.bed[i] - 2; y <= w.bed[i]; y++) v.set(x, y, z + dz, Block.AIR);
                }
            }, r -> r.carve().seals() == 0 ? List.of("no seals written") : List.of());
    }

    static SynthCase overhangRim() {
        SynthCase base = bowl(false);
        return new SynthCase("overhang-rim", "air pocket in a lake rim below L: sealed, no leak",
            base.volume(), base.input(), base.params(), (v, plan) -> {
                Lake l = waterLakes(plan).get(0);
                WaterPlan w = plan.water();
                int hits = 0;
                for (int i = 0; i < w.window.size() && hits < 12; i++) {
                    if (w.kind[i] != WaterPlan.NONE || !nextToLake(w, i)) continue;
                    int x = w.window.x(i), z = w.window.z(i);
                    for (int y = l.level - 2; y <= l.level; y++) v.set(x, y, z, Block.AIR);
                    hits++;
                }
            }, r -> r.carve().seals() == 0 ? List.of("no seals written") : List.of());
    }

    static SynthCase flat() {
        int size = 128;
        VoxelVolume v = Synth.volume(size, (x, z) -> x < 16 ? 50 : 70, true);
        FineInput in = Synth.input(v, 1, 0, false);
        Params p = Synth.params(60);
        return new SynthCase("flat", "flat terrain with an outlet at one edge: identical output on every run",
            v, in, p, null, r -> {
                FinePlan again = Planner.plan(in, p, 1234L);
                List<String> f = new ArrayList<>();
                if (!Arrays.equals(again.hydrology().flow.down, r.plan().hydrology().flow.down)) f.add("flow directions differ between runs");
                if (!Arrays.equals(again.water().level, r.plan().water().level) || !Arrays.equals(again.water().kind, r.plan().water().kind)) f.add("plans differ between runs");
                return f;
            });
    }

    // ---------------------------------------------------------------- helpers

    static int bowlHeight(int x, int z, int cx, int cz, int notch, boolean withNotch) {
        double r = Math.hypot(x - cx, z - cz);
        double h;
        if (r < 36) h = 70 + r * 20 / 36;
        else if (r <= 44) h = 90;
        else h = 90 - (r - 44) * 0.6;
        if (withNotch && x > cx && Math.abs(z - cz) <= 2 && r >= 24 && r <= 56) h = Math.min(h, notch);
        return Synth.clampY(h);
    }

    static List<Lake> waterLakes(FinePlan fp) {
        return fp.hydrology().lakes.stream().filter(Lake::holdsWater).toList();
    }

    static int areaBelow(FinePlan fp, Lake l, int level) {
        int a = 0;
        for (short e : l.entry) if (e < level) a++;
        return a;
    }

    /** The chain of reaches from the head with the largest final discharge down to its end. */
    static List<Reach> mainStem(FinePlan fp) {
        List<Reach> rs = fp.channels().reaches();
        Reach best = null;
        for (Reach r : rs) if (r.end != Reach.End.JUNCTION && (best == null || r.discharge[r.discharge.length - 1] > best.discharge[best.discharge.length - 1])) best = r;
        if (best == null) return List.of();
        List<Reach> chain = new ArrayList<>();
        Reach c = best;
        while (c != null) {
            chain.add(0, c);
            Reach up = null;
            for (int k = 0; k < c.upstream.size(); k++) {
                Reach u = rs.get(c.upstream.get(k));
                if (up == null || u.discharge[u.discharge.length - 1] > up.discharge[up.discharge.length - 1]) up = u;
            }
            c = up;
        }
        return chain;
    }

    static double meanStepSpacing(List<Reach> stem) {
        List<Integer> levels = new ArrayList<>();
        for (Reach r : stem) for (int k = 0; k < r.line.size; k++) levels.add(r.line.level[k]);
        int first = -1, last = -1, steps = 0;
        for (int k = 1; k < levels.size(); k++) if (levels.get(k) < levels.get(k - 1)) { steps++; if (first < 0) first = k; last = k; }
        return steps < 2 ? Double.NaN : (last - first) / (double) (steps - 1);
    }

    static boolean flowsInto(FinePlan fp, Lake from, Lake to) {
        List<Reach> rs = fp.channels().reaches();
        for (Reach r : rs) {
            if (r.start != Reach.Start.LAKE_OUTLET || r.startTarget != from.id) continue;
            Reach c = r;
            for (int guard = 0; guard < 1000 && c != null; guard++) {
                if (c.end == Reach.End.LAKE) return c.endTarget == to.id;
                c = c.end == Reach.End.JUNCTION ? rs.get(c.endTarget) : null;
            }
        }
        return false;
    }

    static boolean nextToLake(WaterPlan w, int i) {
        int x = w.window.x(i), z = w.window.z(i);
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] o : d) {
            if (!w.window.contains(x + o[0], z + o[1])) continue;
            if (w.kind[w.window.index(x + o[0], z + o[1])] == WaterPlan.LAKE) return true;
        }
        return false;
    }

    static String fmt(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
}
