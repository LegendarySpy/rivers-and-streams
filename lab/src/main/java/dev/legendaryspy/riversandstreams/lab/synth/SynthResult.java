package dev.legendaryspy.riversandstreams.lab.synth;

import java.util.List;
import java.util.Set;
import dev.legendaryspy.riversandstreams.core.carve.Carver;
import dev.legendaryspy.riversandstreams.core.check.Invariants.Violation;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Everything a synthetic run produced, for assertions and pictures. */
public record SynthResult(SynthCase c, FinePlan plan, VoxelVolume before, VoxelVolume after, Set<Long> seals,
                          List<Violation> violations, int unstable, boolean orderIndependent, Carver.Stats carve,
                          double carveMs, double simMs, dev.legendaryspy.riversandstreams.core.decor.Decorator.Stats decor) {}
