package dev.legendaryspy.riversandstreams.lab.synth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import dev.legendaryspy.riversandstreams.core.Planner;
import dev.legendaryspy.riversandstreams.core.carve.Carver;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.check.Invariants.Violation;
import dev.legendaryspy.riversandstreams.core.decor.Decorator;
import dev.legendaryspy.riversandstreams.core.fluid.Box;
import dev.legendaryspy.riversandstreams.core.fluid.WaterSim;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Plans, carves and decorates (in two chunk orders) and checks one synthetic case. */
public final class SynthRunner {
    private SynthRunner() {}

    public static SynthResult run(SynthCase c) {
        FinePlan plan = Planner.plan(c.input(), c.params(), 1234L);
        VoxelVolume before = c.volume().copy();
        if (c.damage() != null) c.damage().apply(before, plan);
        Set<Long> seals = new HashSet<>(), decorated = new HashSet<>();
        Decorator.Stats[] decor = new Decorator.Stats[1];
        long t0 = System.nanoTime();
        VoxelVolume after = before.copy();
        Carver.Stats stats = carveAll(after, plan, seals, false, decorated, decor);
        double carveMs = (System.nanoTime() - t0) / 1e6;
        VoxelVolume shuffled = before.copy();
        carveAll(shuffled, plan, new HashSet<>(), true, new HashSet<>(), new Decorator.Stats[1]);
        boolean same = Arrays.equals(after.raw(), shuffled.raw());

        List<Violation> v = new ArrayList<>();
        v.addAll(Invariants.v4Banks(plan));
        v.addAll(Invariants.v5Monotone(plan));
        v.addAll(Invariants.v10Ends(plan));
        v.addAll(Invariants.v7Leaks(after, before, after.x0, after.z0, after.x0 + after.sizeX, after.z0 + after.sizeZ));
        Set<Long> placed = new HashSet<>(seals);
        placed.addAll(decorated);
        v.addAll(Invariants.v8BuiltUp(after, before, placed));
        long t1 = System.nanoTime();
        Box inner = new Box(after.x0 + 1, after.minY + 1, after.z0 + 1, after.x0 + after.sizeX - 1, after.maxY() - 1, after.z0 + after.sizeZ - 1);
        int unstable = unsettled(new WaterSim(plan.lookup()).unstable(after, inner), after);
        double simMs = (System.nanoTime() - t1) / 1e6;
        return new SynthResult(c, plan, before, after, seals, v, unstable, same, stats, carveMs, simMs, decor[0]);
    }

    /** Carves each chunk and decorates it right away, as the game's feature steps do. */
    private static Carver.Stats carveAll(VoxelVolume v, FinePlan plan, Set<Long> seals, boolean shuffle, Set<Long> decorated,
                                         Decorator.Stats[] decor) {
        Carver carver = new Carver(v, plan.lookup());
        Decorator decorator = dev.legendaryspy.riversandstreams.lab.world.LabDecor.decorator(v, plan.lookup(), 1234L);
        decor[0] = Decorator.Stats.NONE;
        int cx = v.sizeX / 16, cz = v.sizeZ / 16;
        List<int[]> chunks = new ArrayList<>();
        for (int z = 0; z < cz; z++) for (int x = 0; x < cx; x++) chunks.add(new int[]{(v.x0 >> 4) + x, (v.z0 >> 4) + z});
        if (shuffle) java.util.Collections.shuffle(chunks, new Random(7));
        int water = 0, cleared = 0, sealed = 0, banks = 0, patches = 0, changed = 0;
        boolean conv = true;
        for (int[] ch : chunks) {
            Carver.Stats s = carver.carveChunk(ch[0], ch[1], (x, y, z) -> seals.add(Invariants.key(x, y, z)));
            water += s.water(); cleared += s.cleared(); sealed += s.seals(); banks += s.bankCuts();
            patches += s.patches(); changed += s.simChanged(); conv &= s.converged();
            decor[0] = decor[0].plus(dev.legendaryspy.riversandstreams.lab.world.LabDecor.chunk(decorator, v, ch[0], ch[1], decorated));
        }
        return new Carver.Stats(water, cleared, sealed, banks, patches, changed, conv);
    }

    /** Cells the next water tick would change, apart from the sheet a stream spreads over the natural water it pours onto. */
    private static int unsettled(int[] cells, VoxelVolume after) {
        int n = 0;
        for (int k = 0; k < cells.length; k += 3)
            if (after.get(cells[k], cells[k + 1], cells[k + 2]) != Block.AIR || !Block.isSource(after.get(cells[k], cells[k + 1] - 1, cells[k + 2]))) n++;
        return n;
    }
}
