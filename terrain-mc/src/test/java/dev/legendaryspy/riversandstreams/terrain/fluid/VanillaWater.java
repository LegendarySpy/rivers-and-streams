package dev.legendaryspy.riversandstreams.terrain.fluid;

import java.lang.reflect.Field;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import dev.legendaryspy.riversandstreams.core.fluid.WaterSim;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;
import dev.legendaryspy.riversandstreams.terrain.Headless;

/**
 * Vanilla's own water code running on a small block volume with no server: the real {@code FlowingFluid},
 * {@code LiquidBlock}, neighbour updater and {@code LevelTicks} scheduler, over a level whose block storage is a
 * plain array. Only the chunk and the drop/particle side of block changes are replaced.
 */
final class VanillaWater {
    private static final int DELAY = 5;

    private final Fake level;
    private final VoxelVolume shape;

    VanillaWater(VoxelVolume start) {
        Headless.bootMillis();
        shape = start;
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            level = (Fake) ((sun.misc.Unsafe) f.get(null)).allocateInstance(Fake.class);
            Field updater = Level.class.getDeclaredField("neighborUpdater");
            updater.setAccessible(true);
            updater.set(level, new CollectingNeighborUpdater(level, 1_000_000));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        level.init(start);
    }

    /** Schedules a tick for every water cell in y, z, x order, the start state of {@link WaterSim#simulate}. */
    void scheduleAllWater() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < shape.sizeY; y++)
            for (int z = 0; z < shape.sizeZ; z++)
                for (int x = 0; x < shape.sizeX; x++)
                    if (!level.getFluidState(pos.set(x, y, z)).isEmpty()) level.scheduleTick(pos.immutable(), Fluids.WATER, DELAY);
    }

    boolean hasPendingTicks() { return level.ticks.count() > 0; }

    /** Advances one water tick delay, running the batch of ticks that falls due. */
    void runBatch() {
        for (int t = 0; t < DELAY; t++) {
            level.time++;
            level.ticks.tick(level.time, 65536, (pos, fluid) -> {
                // ServerLevel.tickFluid
                BlockState state = level.getBlockState(pos);
                FluidState fluidState = state.getFluidState();
                if (fluidState.is(fluid)) fluidState.tick(level, pos, state);
            });
        }
    }

    VoxelVolume blocks() {
        VoxelVolume v = shape.copy();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < v.sizeY; y++)
            for (int z = 0; z < v.sizeZ; z++)
                for (int x = 0; x < v.sizeX; x++) v.set(x, y, z, toCore(level.getBlockState(pos.set(x, y, z))));
        return v;
    }

    static BlockState toVanilla(byte b) {
        if (b == Block.AIR) return Blocks.AIR.defaultBlockState();
        if (b == Block.PLANT) return Blocks.SNOW.defaultBlockState();
        if (b == Block.WOODY) return Blocks.OAK_LOG.defaultBlockState();
        if (b == Block.solid(Material.POWDER_SNOW)) return Blocks.POWDER_SNOW.defaultBlockState();
        if (Block.isSolid(b)) return Blocks.STONE.defaultBlockState();
        if (Block.isSource(b)) return Blocks.WATER.defaultBlockState();
        if (Block.isWater(b)) {
            int legacy = b == WaterSim.FALLING ? 8 : 8 - Block.amount(b);
            return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, legacy);
        }
        throw new IllegalArgumentException(Block.name(b));
    }

    static byte toCore(BlockState s) {
        if (s.isAir()) return Block.AIR;
        if (s.is(Blocks.SNOW)) return Block.PLANT;
        if (s.is(Blocks.OAK_LOG)) return Block.WOODY;
        if (s.is(Blocks.POWDER_SNOW)) return Block.solid(Material.POWDER_SNOW);
        if (s.is(Blocks.STONE)) return Block.solid(Material.STONE);
        if (s.is(Blocks.WATER)) {
            FluidState f = s.getFluidState();
            return f.isSource() ? Block.SOURCE : Block.flowing(f.getAmount(), f.getAmount() == 8);
        }
        throw new IllegalArgumentException(s.toString());
    }

    /** Never constructed: allocated without a constructor so no server, chunks or storage are needed. */
    private static final class Fake extends ServerLevel {
        private BlockState[] blocks;
        private int sizeX, sizeY, sizeZ;
        private LevelTicks<Fluid> ticks;
        private GameRules rules;
        private RandomSource rng;
        private long time, subTick;

        private Fake() { super(null, null, null, null, null, null, null, false); }

        void init(VoxelVolume v) {
            sizeX = v.sizeX; sizeY = v.sizeY; sizeZ = v.sizeZ;
            blocks = new BlockState[sizeX * sizeY * sizeZ];
            for (int y = 0; y < sizeY; y++)
                for (int z = 0; z < sizeZ; z++)
                    for (int x = 0; x < sizeX; x++) blocks[(y * sizeZ + z) * sizeX + x] = toVanilla(v.get(v.x0 + x, v.minY + y, v.z0 + z));
            ticks = new LevelTicks<>(chunk -> true);
            for (int cx = -1; cx <= (sizeX >> 4) + 1; cx++)
                for (int cz = -1; cz <= (sizeZ >> 4) + 1; cz++) ticks.addContainer(new ChunkPos(cx, cz), new LevelChunkTicks<>());
            rules = new GameRules(FeatureFlags.DEFAULT_FLAGS);
            rng = RandomSource.create(0);
        }

        private boolean inside(BlockPos p) {
            return p.getX() >= 0 && p.getX() < sizeX && p.getY() >= 0 && p.getY() < sizeY && p.getZ() >= 0 && p.getZ() < sizeZ;
        }

        private int index(BlockPos p) { return (p.getY() * sizeZ + p.getZ()) * sizeX + p.getX(); }

        /** Stone around and below the volume, air above: the same surroundings the simulator sees. */
        @Override public BlockState getBlockState(BlockPos pos) {
            if (inside(pos)) return blocks[index(pos)];
            return pos.getY() >= sizeY ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

        /** {@code LevelChunk.setBlockState} then {@code Level.setBlock}, minus chunk, light and client bookkeeping. */
        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int updateLimit) {
            if (!inside(pos)) return false;
            BlockState old = blocks[index(pos)];
            if (old == state) return false;
            blocks[index(pos)] = state;
            if (!old.is(state.getBlock()) && (flags & 1) != 0) old.affectNeighborsAfterRemoval(this, pos, false);
            if ((flags & 512) == 0) state.onPlace(this, pos, old, false);
            if (getBlockState(pos) == state) {
                if ((flags & 1) != 0) updateNeighborsAt(pos, old.getBlock());
                if ((flags & 16) == 0 && updateLimit > 0) {
                    int neighbourFlags = flags & -34;
                    old.updateIndirectNeighbourShapes(this, pos, neighbourFlags, updateLimit - 1);
                    state.updateNeighbourShapes(this, pos, neighbourFlags, updateLimit - 1);
                    state.updateIndirectNeighbourShapes(this, pos, neighbourFlags, updateLimit - 1);
                }
            }
            return true;
        }

        /** {@code Level.destroyBlock} without particles, drops and game events. */
        @Override public boolean destroyBlock(BlockPos pos, boolean drop, Entity breaker, int updateLimit) {
            BlockState state = getBlockState(pos);
            if (state.isAir()) return false;
            return setBlock(pos, getFluidState(pos).createLegacyBlock(), 3, updateLimit);
        }

        @Override public void scheduleTick(BlockPos pos, Fluid fluid, int delay) {
            ticks.schedule(new ScheduledTick<>(fluid, pos.immutable(), time + delay, subTick++));
        }

        @Override public LevelTicks<Fluid> getFluidTicks() { return ticks; }
        @Override public GameRules getGameRules() { return rules; }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
        @Override public RandomSource getRandom() { return rng; }
        @Override public long getGameTime() { return time; }
    }
}
