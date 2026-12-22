package dev.legendaryspy.riversandstreams.lab.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import dev.legendaryspy.riversandstreams.core.carve.Carver;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.check.Invariants.Violation;
import dev.legendaryspy.riversandstreams.core.decor.Decorator;
import dev.legendaryspy.riversandstreams.core.fluid.Box;
import dev.legendaryspy.riversandstreams.core.fluid.WaterSim;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Carves and decorates a chunk-aligned box of real blocks with the plan, in two chunk orders (each chunk decorated
 * right after it is carved, as in the game), and checks V6, V7, V8 and chunk-order independence (V3, I7) on the inner
 * part, where every neighbour chunk was carved too.
 */
public final class CarveBox {
    /**
     * @param unstable cells a vanilla water tick would change after carving that it would not change before (vanilla's
     *                 own unsettled water, such as aquifer water open to a cave, is not ours to fix)
     * @param preexisting unstable cells already present before carving
     */
    public record Result(VoxelVolume before, VoxelVolume after, Set<Long> seals, Carver.Stats stats, List<Violation> violations,
                         List<Violation> unstable, int preexisting, boolean orderIndependent, double carveMs, double simMs,
                         Decorator.Stats decor, double decorMsPerChunk) {}

    private CarveBox() {}

    public static Result run(World world, PlanLookup plans, int chunkX0, int chunkZ0, int chunks, long shuffleSeed) {
        VoxelVolume before = world.voxels(chunkX0, chunkZ0, chunks, chunks);
        Set<Long> seals = new HashSet<>();
        DecorRun decor = new DecorRun(shuffleSeed);
        long t0 = System.nanoTime();
        VoxelVolume after = before.copy();
        Carver.Stats stats = carve(after, plans, chunkX0, chunkZ0, chunks, seals, null, decor);
        double carveMs = (System.nanoTime() - t0 - decor.ns) / 1e6;
        VoxelVolume other = before.copy();
        carve(other, plans, chunkX0, chunkZ0, chunks, new HashSet<>(), new Random(shuffleSeed), new DecorRun(shuffleSeed));
        boolean same = Arrays.equals(after.raw(), other.raw());
        if (!same) firstDifference(before, after, other);

        int ix0 = (chunkX0 + 1) * 16, iz0 = (chunkZ0 + 1) * 16, ix1 = (chunkX0 + chunks - 1) * 16, iz1 = (chunkZ0 + chunks - 1) * 16;
        List<Violation> v = new ArrayList<>(Invariants.v7Leaks(after, before, ix0, iz0, ix1, iz1));
        Set<Long> placed = new HashSet<>(seals);
        placed.addAll(decor.placed);
        for (Violation b : Invariants.v8BuiltUp(after, before, placed))
            if (b.x() >= ix0 && b.x() < ix1 && b.z() >= iz0 && b.z() < iz1) v.add(b);
        long t1 = System.nanoTime();
        Box inner = new Box(ix0, after.minY + 1, iz0, ix1, after.maxY() - 1, iz1);
        WaterSim sim = new WaterSim(plans);
        Set<Long> pre = new HashSet<>();
        int[] b = sim.unstable(before, inner);
        for (int k = 0; k < b.length; k += 3) pre.add(Invariants.key(b[k], b[k + 1], b[k + 2]));
        int[] a = sim.unstable(after, inner);
        List<Violation> unstable = new ArrayList<>();
        for (int k = 0; k < a.length; k += 3) {
            int x = a[k], y = a[k + 1], z = a[k + 2];
            if (pre.contains(Invariants.key(x, y, z))) continue;
            unstable.add(new Violation("V6", x, y, z, describe(after, before, x, y, z)));
        }
        double simMs = (System.nanoTime() - t1) / 1e6;
        return new Result(before, after, seals, stats, v, unstable, pre.size(), same, carveMs, simMs, decor.stats,
            decor.ns / 1e6 / (chunks * chunks));
    }

    /** Names the first block that depends on the order chunks were carved in. */
    private static void firstDifference(VoxelVolume before, VoxelVolume a, VoxelVolume b) {
        int i = Arrays.mismatch(a.raw(), b.raw());
        int x = a.x0 + i % a.sizeX, z = a.z0 + i / a.sizeX % a.sizeZ, y = a.minY + i / (a.sizeX * a.sizeZ);
        System.out.println("    - V3 at " + x + "," + y + "," + z + ": in order " + describe(a, before, x, y, z) + ", shuffled " + describe(b, before, x, y, z));
    }

    /** The cell, what it was, and its six neighbours, for reading a V6 report. */
    private static String describe(VoxelVolume after, VoxelVolume before, int x, int y, int z) {
        StringBuilder sb = new StringBuilder(dev.legendaryspy.riversandstreams.core.world.Block.name(after.get(x, y, z)) + " (was "
            + dev.legendaryspy.riversandstreams.core.world.Block.name(before.get(x, y, z)) + ") n:");
        int[][] d = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, 1, 0}};
        String[] names = {"E", "W", "S", "N", "D", "U"};
        for (int k = 0; k < 6; k++) sb.append(' ').append(names[k]).append('=').append(dev.legendaryspy.riversandstreams.core.world.Block.name(after.get(x + d[k][0], y + d[k][1], z + d[k][2])));
        return sb.toString();
    }

    /** Decoration totals for one carve run: what was placed, its solid blocks (exempt from V8) and its time. */
    private static final class DecorRun {
        final long seed;
        final Set<Long> placed = new HashSet<>();
        Decorator.Stats stats = Decorator.Stats.NONE;
        long ns;

        DecorRun(long seed) { this.seed = seed; }
    }

    /** Carves each chunk and decorates it right away, as the game's feature steps do. */
    private static Carver.Stats carve(VoxelVolume v, PlanLookup plans, int cx0, int cz0, int n, Set<Long> seals, Random shuffle,
                                      DecorRun decor) {
        Carver carver = new Carver(v, plans);
        Decorator decorator = LabDecor.decorator(v, plans, decor.seed);
        List<int[]> order = new ArrayList<>();
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) order.add(new int[]{cx0 + x, cz0 + z});
        if (shuffle != null) Collections.shuffle(order, shuffle);
        int water = 0, cleared = 0, sealed = 0, banks = 0, patches = 0, changed = 0;
        boolean conv = true;
        Set<Long> done = new HashSet<>();
        for (int[] c : order) {
            Carver.Stats s = carver.carveChunk(c[0], c[1], (x, y, z) -> seals.add(Invariants.key(x, y, z)));
            done.add((long) c[0] << 32 | c[1] & 0xFFFFFFFFL);
            carver.carveEdges(c[0], c[1], (x, z) -> x >= cx0 && z >= cz0 && x < cx0 + n && z < cz0 + n && !done.contains((long) x << 32 | z & 0xFFFFFFFFL),
                (x, y, z) -> seals.add(Invariants.key(x, y, z)));
            water += s.water(); cleared += s.cleared(); sealed += s.seals(); banks += s.bankCuts();
            patches += s.patches(); changed += s.simChanged(); conv &= s.converged();
            long d0 = System.nanoTime();
            decor.stats = decor.stats.plus(LabDecor.chunk(decorator, v, c[0], c[1], decor.placed));
            decor.ns += System.nanoTime() - d0;
        }
        return new Carver.Stats(water, cleared, sealed, banks, patches, changed, conv);
    }
}
