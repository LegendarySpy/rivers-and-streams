package dev.legendaryspy.riversandstreams.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import dev.legendaryspy.riversandstreams.core.world.BlockView;
import dev.legendaryspy.riversandstreams.terrain.BlockCodes;
import dev.legendaryspy.riversandstreams.terrain.BlockStates;

/**
 * The carver's view of the 3 x 3 chunks a feature may read: reads go straight to chunk sections, writes through the
 * generation region with {@link Block#UPDATE_KNOWN_SHAPE}, so placed water is not post-processed (which would tick
 * it; the plan's water is already a fixed point, I5).
 */
class ChunkView implements BlockView {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private final WorldGenLevel level;
    private final ChunkAccess[] chunks = new ChunkAccess[9];
    private final int cx0, cz0, minY, maxY;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    ChunkView(WorldGenLevel level, int cx, int cz) {
        this.level = level;
        this.cx0 = cx - 1;
        this.cz0 = cz - 1;
        this.minY = level.getMinY();
        this.maxY = level.getMaxY() + 1;
        for (int dz = 0; dz < 3; dz++)
            for (int dx = 0; dx < 3; dx++) chunks[dz * 3 + dx] = level.getChunk(cx0 + dx, cz0 + dz);
    }

    @Override public int minY() { return minY; }
    @Override public int maxY() { return maxY; }

    @Override
    public byte get(int x, int y, int z) {
        int dx = (x >> 4) - cx0, dz = (z >> 4) - cz0;
        if (dx < 0 || dz < 0 || dx > 2 || dz > 2 || y < minY || y >= maxY) return dev.legendaryspy.riversandstreams.core.world.Block.AIR;
        ChunkAccess c = chunks[dz * 3 + dx];
        LevelChunkSection s = c.getSection(c.getSectionIndex(y));
        return s.hasOnlyAir() ? dev.legendaryspy.riversandstreams.core.world.Block.AIR : BlockCodes.of(s.getBlockState(x & 15, y & 15, z & 15));
    }

    @Override
    public void set(int x, int y, int z, byte block) {
        level.setBlock(pos.set(x, y, z), BlockStates.of(block), FLAGS);
    }
}
