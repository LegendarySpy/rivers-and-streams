package dev.legendaryspy.riversandstreams.core.fluid;

import dev.legendaryspy.riversandstreams.core.world.Block;

/**
 * What one vanilla water tick does at a position: the block left at the position itself and the water written to
 * each neighbour it spreads into ({@link Block#AIR} means no spread that way).
 */
public record WaterTick(byte self, byte down, byte north, byte south, byte west, byte east) {
    public boolean spreads() { return (down | north | south | west | east) != 0; }
}
