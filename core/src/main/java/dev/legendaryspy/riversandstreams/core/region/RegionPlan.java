package dev.legendaryspy.riversandstreams.core.region;

import java.util.List;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.Pin;

/**
 * The plan of one region: its fine plan over the region window, its pins, and phase timings in milliseconds.
 *
 * @param bounds region bounds in coarse cells {cx0, cz0, cx1, cz1}, max exclusive
 */
public record RegionPlan(long id, int[] bounds, FinePlan fine, List<Pin> pins, Timings timings) {
    public record Timings(double terrain, double climate, double coarse, double pins, double fine) {
        public double total() { return terrain + climate + coarse + pins + fine; }
    }

    /** Outlet pins that no stream of this region reaches: the downstream side starts them as springs (V3 metric). */
    public int orphanPins() {
        int orphans = 0;
        for (int k = 0; k < pins.size(); k++) {
            if (pins.get(k).upstreamRegion() != id) continue;
            final int pin = k;
            if (fine.channels().reaches().stream().noneMatch(r -> r.end == dev.legendaryspy.riversandstreams.core.channel.Reach.End.PIN && r.endTarget == pin))
                orphans++;
        }
        return orphans;
    }
}
