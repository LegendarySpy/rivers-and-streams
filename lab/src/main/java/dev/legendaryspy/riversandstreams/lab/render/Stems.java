package dev.legendaryspy.riversandstreams.lab.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;

/** Picks whole streams (head to end) out of the reach graph for profiles. */
public final class Stems {
    private Stems() {}

    /** The {@code count} longest head-to-end chains following the largest upstream branch at each junction. */
    public static List<List<Reach>> longest(FinePlan fp, int count) {
        List<Reach> rs = fp.channels().reaches();
        List<List<Reach>> out = new ArrayList<>();
        for (Reach end : rs) {
            if (end.end == Reach.End.JUNCTION) continue;
            List<Reach> chain = new ArrayList<>();
            Reach c = end;
            while (c != null) {
                chain.add(0, c);
                Reach up = null;
                for (int k = 0; k < c.upstream.size(); k++) {
                    Reach u = rs.get(c.upstream.get(k));
                    if (up == null || length(u, rs) > length(up, rs)) up = u;
                }
                c = up;
            }
            out.add(chain);
        }
        out.sort(Comparator.comparingInt((List<Reach> ch) -> ch.stream().mapToInt(x -> x.line.size).sum()).reversed());
        return out.subList(0, Math.min(count, out.size()));
    }

    private static int length(Reach r, List<Reach> rs) {
        int best = 0;
        for (int k = 0; k < r.upstream.size(); k++) best = Math.max(best, length(rs.get(r.upstream.get(k)), rs));
        return r.line.size + best;
    }
}
