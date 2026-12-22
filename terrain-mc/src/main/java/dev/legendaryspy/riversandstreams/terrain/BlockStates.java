package dev.legendaryspy.riversandstreams.terrain;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;

/** The inverse of {@link BlockCodes} for what the carver writes: one vanilla block state per core code. */
public final class BlockStates {
    private BlockStates() {}

    private static final BlockState[] STATES = buildTable();

    public static BlockState of(byte code) { return STATES[code & 0xFF]; }

    private static BlockState[] buildTable() {
        BlockState[] t = new BlockState[256];
        t[Block.AIR & 0xFF] = Blocks.AIR.defaultBlockState();
        t[Block.PLANT & 0xFF] = Blocks.AIR.defaultBlockState();
        t[Block.WOODY & 0xFF] = Blocks.AIR.defaultBlockState();
        t[Block.LAVA & 0xFF] = Blocks.LAVA.defaultBlockState();
        for (int m = 1; m <= 0x3F; m++) t[m] = solid(m);
        BlockState water = Blocks.WATER.defaultBlockState();
        t[Block.SOURCE & 0xFF] = water;
        // Water's LEVEL property: 0 is a source, 1..7 a flowing amount of 8 - level, 8 and above falling (amount 8).
        for (int amount = 1; amount <= 8; amount++) {
            t[Block.flowing(amount, false) & 0xFF] = water.setValue(LiquidBlock.LEVEL, amount == 8 ? 8 : 8 - amount);
            t[Block.flowing(amount, true) & 0xFF] = water.setValue(LiquidBlock.LEVEL, 8);
        }
        return t;
    }

    private static BlockState solid(int material) {
        var block = switch (material) {
            case Material.DEEPSLATE -> Blocks.DEEPSLATE;
            case Material.DIRT -> Blocks.DIRT;
            case Material.GRASS -> Blocks.GRASS_BLOCK;
            case Material.SAND -> Blocks.SAND;
            case Material.RED_SAND -> Blocks.RED_SAND;
            case Material.GRAVEL -> Blocks.GRAVEL;
            case Material.CLAY -> Blocks.CLAY;
            case Material.SANDSTONE -> Blocks.SANDSTONE;
            case Material.RED_SANDSTONE -> Blocks.RED_SANDSTONE;
            case Material.TERRACOTTA -> Blocks.TERRACOTTA;
            case Material.SNOW -> Blocks.SNOW_BLOCK;
            case Material.ICE -> Blocks.ICE;
            case Material.MUD -> Blocks.MUD;
            case Material.PODZOL -> Blocks.PODZOL;
            case Material.MYCELIUM -> Blocks.MYCELIUM;
            case Material.COARSE_DIRT -> Blocks.COARSE_DIRT;
            case Material.MOSS -> Blocks.MOSS_BLOCK;
            case Material.CALCITE -> Blocks.CALCITE;
            case Material.TUFF -> Blocks.TUFF;
            case Material.BEDROCK -> Blocks.BEDROCK;
            case Material.POWDER_SNOW -> Blocks.POWDER_SNOW;
            case Material.PACKED_ICE -> Blocks.PACKED_ICE;
            case Material.BLUE_ICE -> Blocks.BLUE_ICE;
            case Material.COBBLESTONE -> Blocks.COBBLESTONE;
            case Material.MOSSY_COBBLESTONE -> Blocks.MOSSY_COBBLESTONE;
            default -> Blocks.STONE;
        };
        return block.defaultBlockState();
    }
}
