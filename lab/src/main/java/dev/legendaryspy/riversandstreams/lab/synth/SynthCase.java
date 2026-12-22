package dev.legendaryspy.riversandstreams.lab.synth;

import java.util.List;
import java.util.function.Function;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * A synthetic terrain with an exactly known right answer.
 *
 * @param damage optional change to the voxels after planning (caves and pockets the density summary cannot see)
 * @param expect the case's own assertions; returns failure messages, empty when the case passes
 */
public record SynthCase(String name, String purpose, VoxelVolume volume, FineInput input, Params params,
                        Damage damage, Function<SynthResult, List<String>> expect) {
    @FunctionalInterface
    public interface Damage { void apply(VoxelVolume v, dev.legendaryspy.riversandstreams.core.plan.FinePlan plan); }
}
