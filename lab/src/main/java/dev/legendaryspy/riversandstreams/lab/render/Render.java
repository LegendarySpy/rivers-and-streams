package dev.legendaryspy.riversandstreams.lab.render;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.lab.synth.SynthResult;

/** Output bundles for lab commands. */
public final class Render {
    private Render() {}

    public static void planMaps(FinePlan fp, Path dir) throws IOException {
        Files.createDirectories(dir);
        int scale = Png.scaleFor(fp.water().window.width());
        Maps.hillshade(fp.water().window, fp.hydrology().height, fp.hydrology().in.seaLevel()).write(dir.resolve("map-hillshade.png"), scale);
        Maps.streams(fp.hydrology(), fp.water()).write(dir.resolve("map-streams.png"), scale);
        Maps.pits(fp.hydrology()).write(dir.resolve("map-pits.png"), scale);
        Maps.discharge(fp.hydrology()).write(dir.resolve("map-discharge.png"), scale);
        Maps.lakes(fp.hydrology(), fp.water()).write(dir.resolve("map-lakes.png"), scale);
        Maps.flow(fp.hydrology(), fp.water(), Math.max(6, fp.water().window.width() / 96)).write(dir.resolve("map-flow.png"), scale);
    }

    /** profile-k.svg for each stream, k in the order given (longest first from {@link Stems#longest}). */
    public static void profiles(FinePlan fp, List<List<Reach>> stems, Path dir) throws IOException {
        for (int k = 0; k < stems.size(); k++) {
            List<Reach> chain = stems.get(k);
            Reach last = chain.get(chain.size() - 1);
            String title = "stream " + k + ": " + chain.size() + " reaches, ends in " + last.end;
            Files.writeString(dir.resolve("profile-" + k + ".svg"), Profiles.svg(title, chain, fp.hydrology(), fp.water()));
        }
    }

    /** xsec-k-n.svg: {@code perStream} cross sections of each stream, evenly spaced along its arc length. */
    public static void sections(FinePlan fp, List<List<Reach>> stems, int perStream, int bankMargin, Path dir) throws IOException {
        for (int k = 0; k < stems.size(); k++) {
            int total = stems.get(k).stream().mapToInt(r -> r.line.size).sum();
            for (int n = 0; n < perStream; n++) {
                int at = (int) ((n + 1L) * total / (perStream + 1)), s = at;
                for (Reach r : stems.get(k)) {
                    if (s >= r.line.size) { s -= r.line.size; continue; }
                    Centerline c = r.line;
                    String title = String.format(Locale.ROOT, "stream %d at %d of %d blocks: (%d, %d)  W %d  width %.1f  Q %.0f",
                        k, at, total, (int) Math.floor(c.x[s]), (int) Math.floor(c.z[s]), c.level[s], c.width[s], c.q[s]);
                    Files.writeString(dir.resolve("xsec-" + k + "-" + n + ".svg"),
                        Sections.svg(title, c, s, fp.hydrology(), fp.water(), bankMargin));
                    break;
                }
            }
        }
    }

    public static void synth(SynthResult r, Path dir) throws IOException {
        planMaps(r.plan(), dir);
        profiles(r.plan(), Stems.longest(r.plan(), 2), dir);
        // Slices across the main stream at a few points.
        WaterPlan p = r.plan().water();
        List<List<Reach>> stems = Stems.longest(r.plan(), 1);
        int y0 = 40, y1 = 130, scale = 4;
        if (!stems.isEmpty()) {
            List<Reach> chain = stems.get(0);
            int total = chain.stream().mapToInt(x -> x.line.size).sum(), k = 0, n = 0;
            for (Reach rc : chain)
                for (int s = 0; s < rc.line.size; s++, k++) {
                    if (k != total / 4 && k != total / 2 && k != 3 * total / 4) continue;
                    int x = (int) Math.floor(rc.line.x[s]), z = (int) Math.floor(rc.line.z[s]);
                    boolean alongX = Math.abs(rc.line.tz[s]) > Math.abs(rc.line.tx[s]);
                    Slices.slice(r.after(), alongX, alongX ? z : x, y0, y1, r.seals()).write(dir.resolve("slice-" + (n++) + ".png"), scale);
                }
        }
        int mid = p.window.z0() + p.window.depth() / 2;
        Slices.slice(r.after(), true, mid, y0, y1, r.seals()).write(dir.resolve("slice-axis.png"), 3);
    }
}
