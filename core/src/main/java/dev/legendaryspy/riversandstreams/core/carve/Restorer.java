package dev.legendaryspy.riversandstreams.core.carve;

import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.BlockView;
import dev.legendaryspy.riversandstreams.core.world.Material;

/**
 * Puts planned water back where later world generation laid ground over it. Data packs lay whole surfaces after the
 * carver has run (Overhauled Overworld repaints badlands in red sand, rivers included). Touches only planned water
 * columns and the blocks that hold their water, and leaves trees and plants alone.
 */
public final class Restorer {
    private static final int HEADROOM = 8;
    /** How far a chunk's ground patches reach into the next one. */
    private static final int BORDER = 8;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private Restorer() {}

    /** Places to leave as they are, such as the inside of a building; asked at the water's surface. */
    @FunctionalInterface
    public interface Skip { boolean at(int x, int y, int z); }

    /**
     * Restores the chunk and the border of its finished neighbours, which this chunk's ground layers reach into.
     * {@code skip} must hold for neighbours that are not finished. Returns the number of blocks changed.
     */
    public static int restoreChunk(BlockView world, PlanLookup plans, int chunkX, int chunkZ, Skip skip) {
        int changed = 0, x0 = chunkX << 4, z0 = chunkZ << 4;
        for (int z = z0 - BORDER; z < z0 + 16 + BORDER; z++)
            for (int x = x0 - BORDER; x < x0 + 16 + BORDER; x++) {
                boolean finished = x >> 4 != chunkX || z >> 4 != chunkZ;
                long c = plans.column(x, z);
                if (!Column.isWater(c)) { changed += hold(world, plans, x, z, skip); continue; }
                int level = Column.level(c), bed = Column.bed(c);
                if (skip.at(x, level, z)) continue;
                if (!Block.holdsWater(world.get(x, bed, z))) { world.set(x, bed, z, Block.solid(Material.STONE)); changed++; }
                for (int y = bed + 1; y <= level; y++) {
                    byte b = world.get(x, y, z);
                    if (Block.isSolid(b) && !(finished && isFinish(b)) || b == Block.AIR) { world.set(x, y, z, Block.SOURCE); changed++; }
                }
                if (Column.kind(c) != WaterPlan.CHANNEL) continue;
                for (int y = level + 1; y <= Math.min(level + HEADROOM, world.maxY() - 1); y++) {
                    byte b = world.get(x, y, z);
                    if (Block.isSolid(b) && !(finished && isFinish(b))) { world.set(x, y, z, Block.AIR); changed++; }
                }
            }
        return changed;
    }

    /** What a finished chunk may hold in and over its water: ice, and the rocks {@code Decorator} sets there. */
    private static boolean isFinish(byte b) {
        int m = Block.material(b);
        return m == Material.ICE || m == Material.SNOW || m == Material.STONE
            || m == Material.COBBLESTONE || m == Material.MOSSY_COBBLESTONE;
    }

    /** Closes a dry column's open blocks beside planned water. */
    private static int hold(BlockView world, PlanLookup plans, int x, int z, Skip skip) {
        int changed = 0;
        for (int d = 0; d < 4; d++) {
            long n = plans.column(x + DX[d], z + DZ[d]);
            if (!Column.isWater(n) || skip.at(x, Column.level(n), z)) continue;
            for (int y = Column.bed(n) + 1; y <= Column.top(n); y++) {
                byte b = world.get(x, y, z);
                if (Block.holdsWater(b) || Block.isWater(b)) continue;
                world.set(x, y, z, Block.solid(y > Column.level(n) - 3 ? Material.DIRT : Material.STONE));
                changed++;
            }
        }
        return changed;
    }
}
