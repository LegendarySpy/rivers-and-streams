package dev.legendaryspy.riversandstreams.lab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import dev.legendaryspy.riversandstreams.lab.render.Render;
import dev.legendaryspy.riversandstreams.lab.synth.SynthCase;
import dev.legendaryspy.riversandstreams.lab.synth.SynthCases;
import dev.legendaryspy.riversandstreams.lab.synth.SynthResult;
import dev.legendaryspy.riversandstreams.lab.synth.SynthRunner;

/** lab synth: run every synthetic case with its exact assertions and the invariant checks. */
final class SynthCommand {
    private SynthCommand() {}

    static int run(Lab.Options o) throws Exception {
        Path out = o.out("lab-out/synth");
        Files.createDirectories(out);
        String only = o.get("case", null);
        int failed = 0;
        StringBuilder json = new StringBuilder("[\n");
        for (SynthCase c : SynthCases.all()) {
            if (only != null && !c.name().equals(only)) continue;
            long t0 = System.nanoTime();
            SynthResult r = SynthRunner.run(c);
            double ms = (System.nanoTime() - t0) / 1e6;
            List<String> fails = new java.util.ArrayList<>(c.expect().apply(r));
            r.violations().stream().limit(5).forEach(v -> fails.add(v.toString()));
            if (r.violations().size() > 5) fails.add("... " + r.violations().size() + " invariant violations");
            if (r.unstable() != 0) {
                var a = r.after();
                int[] at = new dev.legendaryspy.riversandstreams.core.fluid.WaterSim().unstable(a, new dev.legendaryspy.riversandstreams.core.fluid.Box(a.x0 + 1, a.minY + 1,
                    a.z0 + 1, a.x0 + a.sizeX - 1, a.maxY() - 1, a.z0 + a.sizeZ - 1));
                StringBuilder where = new StringBuilder();
                for (int k = 0; k < Math.min(3, at.length / 3); k++)
                    where.append(String.format(Locale.ROOT, " %d,%d,%d %s", at[3 * k], at[3 * k + 1], at[3 * k + 2],
                        dev.legendaryspy.riversandstreams.core.world.Block.name(a.get(at[3 * k], at[3 * k + 1], at[3 * k + 2]))));
                fails.add("V6: " + r.unstable() + " unstable water cells, first:" + where);
            }
            if (!r.carve().converged()) fails.add("carver: a step patch did not reach steady state");
            if (!r.orderIndependent()) fails.add("V3: chunk order changes the result");
            boolean ok = fails.isEmpty();
            if (!ok) failed++;
            System.out.printf(Locale.ROOT, "%-15s %s  %6.0f ms  plan %5.1f  carve %5.1f  sim %5.1f  reaches %3d  lakes %d  seals %d  %s%n",
                c.name(), ok ? "PASS" : "FAIL", ms, r.plan().timings().total(), r.carveMs(), r.simMs(),
                r.plan().channels().reaches().size(), r.plan().hydrology().lakes.size(), r.carve().seals(), c.purpose());
            System.out.println("    decor " + r.decor());
            for (String f : fails) System.out.println("    - " + f);
            if (o.has("probe")) Probe.print(r, o.get("probe", ""));
            Render.synth(r, out.resolve(c.name()));
            json.append(String.format(Locale.ROOT, "  {\"case\":\"%s\",\"pass\":%b,\"ms\":%.1f,\"violations\":%d,\"unstable\":%d,\"failures\":%d},%n",
                c.name(), ok, ms, r.violations().size(), r.unstable(), fails.size()));
        }
        if (only == null || only.equals("border")) {
            // Border: the region machinery on an analytic valley; lab check's V3 and invariant tests decide.
            long t0 = System.nanoTime();
            Lab.Options co = new Lab.Options(java.util.Map.of("source", "valley", "boxes", "2", "span", "2", "out", out.toString()));
            CheckCommand.Outcome r = CheckCommand.runOne(co, 7, "0,0", "border");
            double ms = (System.nanoTime() - t0) / 1e6;
            boolean ok = r.pass() && r.pins() > 0;
            if (!ok) failed++;
            System.out.printf(Locale.ROOT, "%-15s %s  %6.0f ms  pins %d  a valley crossing region borders: pins found by both sides, identical blocks in either chunk order%n",
                "border", ok ? "PASS" : "FAIL", ms, r.pins());
            if (r.pins() == 0) System.out.println("    - no pin on any border inside the checked block");
            json.append(String.format(Locale.ROOT, "  {\"case\":\"border\",\"pass\":%b,\"ms\":%.1f,\"pins\":%d},%n", ok, ms, r.pins()));
        }
        if (json.length() > 2) json.setLength(json.length() - 2);
        Files.writeString(out.resolve("metrics.json"), json + "\n]\n");
        System.out.println(failed == 0 ? "synth: all passed" : "synth: " + failed + " failed");
        return failed == 0 ? 0 : 1;
    }
}
