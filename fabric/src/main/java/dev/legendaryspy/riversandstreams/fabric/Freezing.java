package dev.legendaryspy.riversandstreams.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FrostedIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;

/** How moving water freezes: standing water as in vanilla, slow water in a thin broken rim along its banks, a stream never. */
public final class Freezing {
    private Freezing() {}

    /** Planned speed below which water stands, as lakes do. */
    private static final int STANDING = 8;

    /** Whether water vanilla would freeze may. */
    public static boolean allows(LevelReader level, BlockPos pos) {
        int speed = speed(level, pos);
        if (speed < STANDING) return true;
        if (speed >= Flows.BRISK) return false;
        double broken = ValueNoise.at(pos.getX(), pos.getZ(), 2.5, 0x1CE5);
        return broken < 0.75 && shoreWithin(level, pos, broken < 0.4 ? 2 : 1);
    }

    /** The ice for a place: thin and cracked where the water under it moves. */
    public static BlockState ice(LevelReader level, BlockPos pos) {
        if (speed(level, pos) < STANDING) return Blocks.ICE.defaultBlockState();
        return Blocks.FROSTED_ICE.defaultBlockState().setValue(FrostedIceBlock.AGE, Math.floorMod(pos.getX() * 31 + pos.getZ() * 17, 3));
    }

    private static int speed(LevelReader level, BlockPos pos) {
        FlowLayer layer = level.getChunk(pos).getAttached(Flows.LAYER);
        FlowLayer.Entry e = layer == null ? null : layer.flowAt(pos.getX(), pos.getY(), pos.getZ());
        return e == null ? 0 : e.speed();
    }

    private static boolean shoreWithin(LevelReader level, BlockPos pos, int reach) {
        for (int k = 1; k <= reach; k++)
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockState at = level.getBlockState(pos.relative(d, k));
                if (at.getFluidState().isEmpty() && !at.is(Blocks.FROSTED_ICE) && !at.is(Blocks.ICE) && !at.isAir()) return true;
            }
        return false;
    }
}
