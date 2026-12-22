package dev.legendaryspy.riversandstreams.terrain.fluid;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;
import dev.legendaryspy.riversandstreams.core.fluid.Box;
import dev.legendaryspy.riversandstreams.core.fluid.SimResult;
import dev.legendaryspy.riversandstreams.core.fluid.WaterSim;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Runs random block volumes through vanilla's own water code and through {@link WaterSim} and requires the same
 * blocks after every batch of ticks, not only at the end, and the same fixed-point verdict.
 */
class VanillaWaterDifferentialTest {
    private static final int MAX_BATCHES = 400;

    @Test void randomVolumesMatchVanillaBatchByBatch() {
        WaterSim sim = new WaterSim();
        int compared = 0;
        for (int seed = 0; seed < 1000; seed++) {
            VoxelVolume start = random(seed);
            VanillaWater vanilla = new VanillaWater(start);
            vanilla.scheduleAllWater();
            boolean stableStart = true;
            for (int batch = 1; batch <= MAX_BATCHES && vanilla.hasPendingTicks(); batch++) {
                vanilla.runBatch();
                VoxelVolume ours = start.copy();
                SimResult r = sim.simulate(ours, Box.of(ours), batch);
                VoxelVolume theirs = vanilla.blocks();
                assertArrayEquals(theirs.raw(), ours.raw(), "seed " + seed + " after batch " + batch);
                assertEquals(!vanilla.hasPendingTicks(), r.converged(), "seed " + seed + " convergence at batch " + batch);
                if (batch == 1) stableStart = r.changed() == 0;
                compared++;
            }
            assertTrue(!vanilla.hasPendingTicks(), "seed " + seed + " did not settle");
            // One batch ticks every water cell once against the start state only if nothing changed on the way.
            assertEquals(stableStart, sim.countUnstable(start, Box.of(start)) == 0, "seed " + seed + " fixed-point verdict");
            assertEquals(0, sim.countUnstable(vanilla.blocks(), Box.of(start)), "seed " + seed + " vanilla's end state");
        }
        assertTrue(compared > 5000, "compared " + compared + " batches");
    }

    private static VoxelVolume random(int seed) {
        Random r = new Random(seed);
        int sx = 4 + r.nextInt(8), sz = 4 + r.nextInt(8), sy = 3 + r.nextInt(5);
        double solid = 0.15 + 0.5 * r.nextDouble(), water = 0.02 + 0.2 * r.nextDouble();
        VoxelVolume v = new VoxelVolume(0, 0, sx, sz, 0, sy, Block.solid(Material.STONE));
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    double p = r.nextDouble();
                    byte b;
                    // Lower layers are denser so pools and ledges form.
                    if (p < solid + 0.3 * (1.0 - (double) y / sy)) b = Block.solid(Material.STONE);
                    else if ((p = r.nextDouble()) < water) b = Block.SOURCE;
                    else if (p < water * 1.5) b = Block.flowing(1 + r.nextInt(8), false);
                    // A snow layer (our plant) pops off on its own unless it rests on a sturdy block.
                    else if (p < water * 1.5 + 0.03) b = v.get(x, y - 1, z) == Block.solid(Material.STONE) ? Block.PLANT : Block.AIR;
                    else if (p < water * 1.5 + 0.05) b = Block.WOODY;
                    else if (p < water * 1.5 + 0.06) b = Block.solid(Material.POWDER_SNOW);
                    else b = Block.AIR;
                    v.set(x, y, z, b == Block.flowing(8, false) ? WaterSim.FALLING : b);
                }
        return v;
    }
}
