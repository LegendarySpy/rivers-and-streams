package dev.legendaryspy.riversandstreams.fabric;

import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.tags.BiomeTags;
import net.minecraft.core.Holder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FrostedIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.core.grid.ValueNoise;
import net.minecraft.world.level.levelgen.Heightmap;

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

    /** Set on a chunk once ice from before 0.1.2 has been cleared off its streams, so ice placed later stays. */
    private static final AttachmentType<Boolean> CLEARED = AttachmentRegistry.createPersistent(RiversAndStreams.id("ice_cleared"), Codec.BOOL);
    private static long lastCleared;

    static void register() {} // loads the class, registering the attachment

    /**
     * One column's weather, without the solid ice other mods put on moving water: they freeze it without asking the
     * biome. Only ice this weather made is undone, so ice that players place stays.
     */
    public static void weather(ServerLevel level, BlockPos pos, Runnable weather) {
        clearOnce(level, pos);
        BlockPos open = top(level, pos, false), shaded = top(level, pos, true);
        boolean openWater = level.getBlockState(open).is(Blocks.WATER), shadedWater = level.getBlockState(shaded).is(Blocks.WATER);
        weather.run();
        if (openWater) melt(level, open);
        if (shadedWater) melt(level, shaded);
    }

    private static void melt(ServerLevel level, BlockPos pos) {
        if (level.getBlockState(pos).is(Blocks.ICE) && speed(level, pos) >= STANDING) level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
    }

    /** Clears a chunk's streams of the ice older versions let other mods leave, one chunk a tick. Rivers and seas are left be. */
    private static void clearOnce(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkAt(pos);
        if (lastCleared == level.getGameTime() || !chunk.hasAttached(Flows.LAYER) || chunk.hasAttached(CLEARED)) return;
        lastCleared = level.getGameTime();
        for (FlowLayer.Entry e : chunk.getAttached(Flows.LAYER).entries()) {
            BlockPos at = chunk.getPos().getBlockAt(e.x(), Math.min(e.level(), e.maxY()), e.z());
            if (e.speed() < STANDING || !level.getBlockState(at).is(Blocks.ICE)) continue;
            Holder<Biome> biome = level.getBiome(at);
            if (!biome.is(BiomeTags.IS_RIVER) && !biome.is(BiomeTags.IS_OCEAN)) level.setBlockAndUpdate(at, Blocks.WATER.defaultBlockState());
        }
        chunk.setAttached(CLEARED, true);
    }

    private static BlockPos top(ServerLevel level, BlockPos pos, boolean underLeaves) {
        return level.getHeightmapPos(underLeaves ? Heightmap.Types.MOTION_BLOCKING_NO_LEAVES : Heightmap.Types.MOTION_BLOCKING, pos).below();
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
