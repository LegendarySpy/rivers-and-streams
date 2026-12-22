package dev.legendaryspy.riversandstreams.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import dev.legendaryspy.riversandstreams.core.decor.Decor;
import dev.legendaryspy.riversandstreams.core.decor.Decorator;
import dev.legendaryspy.riversandstreams.core.decor.Habitat.Wood;

/**
 * Riverside decoration for one chunk (core {@link Decorator}): rocks in rapids, bank plants, sugar cane, lily
 * pads, seagrass and fallen logs. Placed once per chunk in the vegetation step, after the carve.
 */
public record DecorFeature() implements Feature {
    public static final MapCodec<DecorFeature> CODEC = MapCodec.unit(DecorFeature::new);

    /** Like the carver: no neighbour shape updates and no post-processing, so nothing ticks the water. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @Override
    public MapCodec<DecorFeature> codec() { return CODEC; }

    @Override
    public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        LevelWater water = LevelWater.of(level.getLevel(), generator);
        if (water == null) return false;
        int cx = origin.getX() >> 4, cz = origin.getZ() >> 4;
        ChunkAccess chunk = level.getChunk(cx, cz);
        Decorator decorator = new Decorator(new ChunkView(level, cx, cz), water.plans(),
            (x, y, z) -> Habitats.of(chunk.getBiome(x, y, z)),
            level.getSeed());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Decorator.Stats s = decorator.decorateChunk(cx, cz, (x, y, z, code) -> level.setBlock(pos.set(x, y, z), States.TABLE[code], FLAGS));
        return s.blocks() > 0;
    }

    /** One block state per decoration code. */
    private static final class States {
        static final BlockState[] TABLE = build();

        private static BlockState[] build() {
            BlockState[] t = new BlockState[Decor.COUNT];
            t[Decor.CLEAR] = Blocks.AIR.defaultBlockState();
            t[Decor.STONE] = Blocks.STONE.defaultBlockState();
            t[Decor.ANDESITE] = Blocks.ANDESITE.defaultBlockState();
            t[Decor.COBBLESTONE] = Blocks.COBBLESTONE.defaultBlockState();
            t[Decor.MOSSY_COBBLESTONE] = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            t[Decor.MOSS] = Blocks.MOSS_BLOCK.defaultBlockState();
            t[Decor.SHORT_GRASS] = Blocks.SHORT_GRASS.defaultBlockState();
            t[Decor.FERN] = Blocks.FERN.defaultBlockState();
            t[Decor.TALL_GRASS] = Blocks.TALL_GRASS.defaultBlockState();
            t[Decor.TALL_GRASS_TOP] = upper(Blocks.TALL_GRASS);
            t[Decor.LARGE_FERN] = Blocks.LARGE_FERN.defaultBlockState();
            t[Decor.LARGE_FERN_TOP] = upper(Blocks.LARGE_FERN);
            t[Decor.SUGAR_CANE] = Blocks.SUGAR_CANE.defaultBlockState();
            t[Decor.LILY_PAD] = Blocks.LILY_PAD.defaultBlockState();
            t[Decor.SEAGRASS] = Blocks.SEAGRASS.defaultBlockState();
            t[Decor.TALL_SEAGRASS] = Blocks.TALL_SEAGRASS.defaultBlockState();
            t[Decor.TALL_SEAGRASS_TOP] = upper(Blocks.TALL_SEAGRASS);
            for (Wood w : Wood.values()) {
                Block log = switch (w) {
                    case OAK -> Blocks.OAK_LOG;
                    case SPRUCE -> Blocks.SPRUCE_LOG;
                    case BIRCH -> Blocks.BIRCH_LOG;
                    case JUNGLE -> Blocks.JUNGLE_LOG;
                    case ACACIA -> Blocks.ACACIA_LOG;
                    case DARK_OAK -> Blocks.DARK_OAK_LOG;
                    case MANGROVE -> Blocks.MANGROVE_LOG;
                    case CHERRY -> Blocks.CHERRY_LOG;
                    case PALE_OAK -> Blocks.PALE_OAK_LOG;
                };
                t[Decor.log(w, false)] = log.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
                t[Decor.log(w, true)] = log.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
            }
            return t;
        }

        private static BlockState upper(Block b) {
            return b.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
        }
    }
}
