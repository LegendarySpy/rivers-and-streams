package dev.legendaryspy.riversandstreams.core.plan;

import dev.legendaryspy.riversandstreams.core.channel.ChannelBuilder;
import dev.legendaryspy.riversandstreams.core.channel.Network;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;

/** The fine plan of one window (a region plus halo, or a synthetic case), with what produced it and phase timings. */
public record FinePlan(Hydrology hydrology, Network network, ChannelBuilder.Result channels, Timings timings) {
    public WaterPlan water() { return channels.plan(); }

    /** Milliseconds per phase. */
    public record Timings(double flood, double lakes, double network, double channels) {
        public double total() { return flood + lakes + network + channels; }
    }

    /** What this plan asks of the ground near its region's border, on both sides (see {@link Seam}). */
    public PlanLookup seam() {
        WaterPlan p = water();
        long[] seam = channels.seam();
        return (x, z) -> p.window.contains(x, z) ? seam[p.window.index(x, z)] : Seam.NONE;
    }

    /** Column lookup over this plan's owned columns; everything else reads as NONE. */
    public PlanLookup lookup() {
        WaterPlan p = water();
        boolean[] owned = hydrology.in.owned();
        return (x, z) -> {
            if (!p.window.contains(x, z)) return Column.NONE;
            int i = p.window.index(x, z);
            return owned[i] ? Column.of(p, i) : Column.NONE;
        };
    }
}
