package dev.legendaryspy.riversandstreams.core.channel;

import dev.legendaryspy.riversandstreams.core.Params;

/**
 * Hydraulic geometry, scaled for Minecraft: a stream starts {@code wMin} wide at the source discharge q0
 * and widens with the square root of discharge (Leopold and Maddock's b = 0.5), so headwaters are 2 blocks, main
 * stems 5 to 11 and the largest rivers 20 to 32. Depth is a fixed fraction of width (about 1:3.5, deep enough to
 * swim and boat in), shared by channels and pins.
 */
public final class Hydraulics {
    private Hydraulics() {}

    public static double width(Params p, double q) {
        return Math.clamp(p.wMin() + p.aW() * (Math.sqrt(Math.max(q, 0)) - Math.sqrt(p.q0())), p.wMin(), p.wMax());
    }

    public static int depth(Params p, double q) {
        return (int) Math.round(Math.clamp(p.aD() * width(p, q), p.dMin(), p.dMax()));
    }

    /** Half width r of a straight cross section: columns -r..r cover the channel width. */
    public static int halfWidth(Params p, double q) { return (int) Math.floor((width(p, q) - 1) / 2); }
}
