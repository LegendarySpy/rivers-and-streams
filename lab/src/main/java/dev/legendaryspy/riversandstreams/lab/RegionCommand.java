package dev.legendaryspy.riversandstreams.lab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.PlanCodec;
import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.region.Regions;
import dev.legendaryspy.riversandstreams.core.region.RegionPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.lab.render.Png;
import dev.legendaryspy.riversandstreams.lab.render.Render;
import dev.legendaryspy.riversandstreams.lab.render.Seals;
import dev.legendaryspy.riversandstreams.lab.render.Seams;
import dev.legendaryspy.riversandstreams.lab.render.Stems;

/** lab region: plan one region of a seed, write maps, stream profiles and cross sections, metrics and plan.bin. */
final class RegionCommand {
    private RegionCommand() {}

    static int run(Lab.Options o) throws Exception {
        long seed = o.getLong("seed", 42);
        RegionPlanner planner = Sources.planner(o.get("source", "mc"), seed);
        Params p = planner.params();
        long id = regionArg(o, planner.grid());
        Path out = o.out("lab-out/region").resolve(o.get("source", "mc") + "-" + seed + "-" + RegionGrid.lx(id) + "_" + RegionGrid.lz(id));
        Files.createDirectories(out);

        if (o.has("probe")) {
            String[] xz = o.get("probe", "").split(",");
            id = planner.grid().regionAtBlock(Integer.parseInt(xz[0].trim()), Integer.parseInt(xz[1].trim()));
        }
        RegionPlan r = planner.compute(id);
        if (o.has("probe")) Probe.print(r.fine(), null, o.get("probe", ""));
        FinePlan f = r.fine();
        RegionMetrics.Summary m = RegionMetrics.summary(r);
        System.out.println(RegionMetrics.line(r, m));
        System.out.println("  network " + f.network().stats);
        for (Reach rc : f.channels().reaches())
            System.out.printf(Locale.ROOT, "  reach %d %s->%s len %d q %.0f..%.0f%n", rc.id, rc.start, rc.end, rc.line.size,
                rc.line.size > 0 ? rc.line.q[0] : 0, rc.line.size > 0 ? rc.line.q[rc.line.size - 1] : 0);
        Render.planMaps(f, out);
        List<List<Reach>> stems = Stems.longest(f, 4);
        Render.profiles(f, stems, out);
        Render.sections(f, stems, 3, p.bankMargin(), out);
        Seams.map(r, planner.grid()).write(out.resolve("map-seams.png"), 1);
        Seals.Forecast seals = Seals.predict(f);
        Seals.map(f, seals).write(out.resolve("map-seals.png"), Png.scaleFor(f.water().window.width()));
        byte[] plan = PlanCodec.encode(f.water().window, f.lookup(), PlanCodec.configHash(p));
        Files.write(out.resolve("plan.bin"), plan);
        Files.writeString(out.resolve("metrics.json"), RegionMetrics.json(r, p, m, seals, plan.length));
        System.out.println("wrote " + out);
        return 0;
    }

    static long regionArg(Lab.Options o, Regions g) {
        if (o.has("at")) {
            String[] a = o.get("at", "0,0").split(",");
            return g.regionAtBlock(Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim()));
        }
        String[] a = o.get("region", "0,0").split(",");
        return RegionGrid.id(Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim()));
    }
}
