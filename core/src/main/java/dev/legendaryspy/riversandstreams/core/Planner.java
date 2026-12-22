package dev.legendaryspy.riversandstreams.core;

import dev.legendaryspy.riversandstreams.core.channel.ChannelBuilder;
import dev.legendaryspy.riversandstreams.core.channel.Network;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;

/** Fine planning of one window: hydrology, lakes, network, channels. Pure function of its input. */
public final class Planner {
    private Planner() {}

    public static FinePlan plan(FineInput in, Params p, long seed) {
        long t0 = System.nanoTime();
        return plan(Hydrology.route(in, p), p, seed, t0);
    }

    /** Plans again over land that is already routed. */
    public static FinePlan plan(Hydrology.Routing routing, Params p, long seed) { return plan(routing, p, seed, System.nanoTime()); }

    private static FinePlan plan(Hydrology.Routing routing, Params p, long seed, long t0) {
        Hydrology hy = Hydrology.run(routing, p);
        long t1 = System.nanoTime();
        Network net = Network.build(hy, p);
        long t2 = System.nanoTime();
        ChannelBuilder.Result ch = ChannelBuilder.build(hy, net, p, seed);
        long t3 = System.nanoTime();
        return new FinePlan(hy, net, ch, new FinePlan.Timings((t1 - t0) / 1e6, 0, (t2 - t1) / 1e6, (t3 - t2) / 1e6));
    }
}
