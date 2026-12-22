package dev.legendaryspy.riversandstreams.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Maps vanilla block states to the core's one-byte {@link Block} codes. The table is built once for every state,
 * so lookups are an array read and safe from any thread. Tags must be bound before this class is first used.
 */
public final class BlockCodes {
    private BlockCodes() {}

    private static final byte[] CODES = buildTable();

    public static byte of(BlockState state) {
        return CODES[net.minecraft.world.level.block.Block.getId(state)];
    }

    private static byte[] buildTable() {
        Map<net.minecraft.world.level.block.Block, Integer> materials = new IdentityHashMap<>();
        materials.put(Blocks.STONE, Material.STONE);
        materials.put(Blocks.DEEPSLATE, Material.DEEPSLATE);
        materials.put(Blocks.DIRT, Material.DIRT);
        materials.put(Blocks.ROOTED_DIRT, Material.DIRT);
        materials.put(Blocks.GRASS_BLOCK, Material.GRASS);
        materials.put(Blocks.SAND, Material.SAND);
        materials.put(Blocks.RED_SAND, Material.RED_SAND);
        materials.put(Blocks.GRAVEL, Material.GRAVEL);
        materials.put(Blocks.CLAY, Material.CLAY);
        materials.put(Blocks.SANDSTONE, Material.SANDSTONE);
        materials.put(Blocks.RED_SANDSTONE, Material.RED_SANDSTONE);
        materials.put(Blocks.SNOW_BLOCK, Material.SNOW);
        materials.put(Blocks.ICE, Material.ICE);
        materials.put(Blocks.MUD, Material.MUD);
        materials.put(Blocks.PODZOL, Material.PODZOL);
        materials.put(Blocks.MYCELIUM, Material.MYCELIUM);
        materials.put(Blocks.COARSE_DIRT, Material.COARSE_DIRT);
        materials.put(Blocks.MOSS_BLOCK, Material.MOSS);
        materials.put(Blocks.CALCITE, Material.CALCITE);
        materials.put(Blocks.TUFF, Material.TUFF);
        materials.put(Blocks.BEDROCK, Material.BEDROCK);
        materials.put(Blocks.POWDER_SNOW, Material.POWDER_SNOW);
        materials.put(Blocks.PACKED_ICE, Material.PACKED_ICE);
        materials.put(Blocks.BLUE_ICE, Material.BLUE_ICE);
        materials.put(Blocks.COBBLESTONE, Material.COBBLESTONE);
        materials.put(Blocks.MOSSY_COBBLESTONE, Material.MOSSY_COBBLESTONE);

        var states = net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY;
        byte[] table = new byte[states.size()];
        for (BlockState state : states) {
            table[net.minecraft.world.level.block.Block.getId(state)] = classify(state, materials);
        }
        return table;
    }

    private static byte classify(BlockState state, Map<net.minecraft.world.level.block.Block, Integer> materials) {
        if (state.isAir()) return Block.AIR;
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            if (!McTerrainSource.isWater(state)) return Block.LAVA;
            if (state.getBlock() instanceof LiquidBlock) {
                return fluid.isSource() ? Block.SOURCE : Block.flowing(fluid.getAmount(), fluid.isFalling());
            }
            // Waterlogged: water plants are the water they stand in, anything with a shape keeps water out.
            return state.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) ? Block.WOODY : Block.SOURCE;
        }
        Integer known = materials.get(state.getBlock());
        if (known != null) return Block.solid(known);
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) return Block.WOODY;
        if (!state.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) || state.canBeReplaced()) return Block.PLANT;
        if (!state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) return Block.WOODY;
        return Block.solid(materialByTag(state));
    }

    private static int materialByTag(BlockState state) {
        if (state.is(BlockTags.TERRACOTTA)) return Material.TERRACOTTA;
        if (state.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES) || isDeepslateOre(state)) return Material.DEEPSLATE;
        if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.STONE_ORE_REPLACEABLES)) return Material.STONE;
        if (state.is(BlockTags.DIRT)) return Material.DIRT;
        if (state.is(BlockTags.SAND)) return Material.SAND;
        if (state.is(BlockTags.ICE)) return Material.ICE;
        return Material.OTHER;
    }

    private static boolean isDeepslateOre(BlockState state) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().startsWith("deepslate_");
    }
}
