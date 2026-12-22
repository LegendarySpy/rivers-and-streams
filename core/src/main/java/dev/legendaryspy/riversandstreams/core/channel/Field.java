package dev.legendaryspy.riversandstreams.core.channel;

import java.util.Arrays;

/**
 * The shape of all water as one distance field: per column, how far it is from the edge of the two nearest bodies of
 * water, negative inside. A body is a reach (its id) or a lake (~id). Bodies that meet are combined with a smooth
 * minimum, S = -K ln(e^(-a/K) + e^(-b/K)), so they melt into each other: slivers of land between them go under and
 * corners round off. Currents are {@link Current}'s.
 */
final class Field {
    /** Blocks around a body the field covers, and how softly bodies melt together: land up to 1.4 K wide goes under. */
    static final int REACH = 7;
    private static final double K = 2.2;
    static final int NONE = Integer.MIN_VALUE;
    /** The body of all water that was there before. */
    static final int NATURAL = NONE + 1;

    /** Two slots per column, nearest body first. {@code side} is the signed distance from the reach's axis. */
    final int[] body, sample;
    final float[] edge, side;

    Field(int n) {
        body = new int[2 * n];
        sample = new int[2 * n];
        edge = new float[2 * n];
        side = new float[2 * n];
        Arrays.fill(body, NONE);
        Arrays.fill(edge, Float.MAX_VALUE);
    }

    /** Offers a column one distance to a body; the nearest per body counts. */
    void add(int i, int b, float distance, int at, float across) {
        int first = 2 * i, slot = body[first] == b ? first : first + 1;
        if (distance >= edge[slot]) return;
        if (slot != first && distance < edge[first]) {
            body[slot] = body[first]; sample[slot] = sample[first]; edge[slot] = edge[first]; side[slot] = side[first];
            slot = first;
        }
        body[slot] = b; sample[slot] = at; edge[slot] = distance; side[slot] = across;
    }

    static double weight(double edge) { return Math.exp(-edge / K); }

    static float blend(float a, float b) { return (float) (-K * Math.log(weight(a) + weight(b))); }
}
