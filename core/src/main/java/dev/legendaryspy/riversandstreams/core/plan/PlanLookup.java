package dev.legendaryspy.riversandstreams.core.plan;

/**
 * Plan access by world column, across region borders. Returns a packed column entry (see {@link Column}).
 * Implementations must be pure: the same column always yields the same entry.
 */
@FunctionalInterface
public interface PlanLookup {
    long column(int x, int z);
}
