package dev.legendaryspy.riversandstreams.core.decor;

/** The habitat at a block. Must be pure: the same position always gives the same habitat. */
@FunctionalInterface
public interface HabitatLookup {
    Habitat at(int x, int y, int z);
}
