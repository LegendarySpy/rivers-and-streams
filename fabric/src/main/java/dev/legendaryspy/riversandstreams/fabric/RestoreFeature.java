package dev.legendaryspy.riversandstreams.fabric;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluids;
import dev.legendaryspy.riversandstreams.core.carve.Restorer;
import dev.legendaryspy.riversandstreams.core.world.Block;

/** Core {@link Restorer} for one chunk, after every step that lays ground and before vegetation. Leaves structures alone. */
public record RestoreFeature() implements Feature {
    public static final MapCodec<RestoreFeature> CODEC = MapCodec.unit(RestoreFeature::new);

    @Override
    public MapCodec<RestoreFeature> codec() { return CODEC; }

    @Override
    public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        LevelWater water = LevelWater.of(level.getLevel(), generator);
        if (water == null) return false;
        int cx = origin.getX() >> 4, cz = origin.getZ() >> 4;
        List<BoundingBox> built = new ArrayList<>();
        for (StructureStart start : level.getLevel().structureManager().forWorldGenRegion((WorldGenRegion) level).startsForStructure(cx, cz, s -> true))
            for (StructurePiece piece : start.getPieces()) built.add(piece.getBoundingBox());
        return Restorer.restoreChunk(new Settling(level, cx, cz), water.plans(), cx, cz, (x, y, z) -> {
            if ((x >> 4 != cx || z >> 4 != cz) && !level.getChunk(x >> 4, z >> 4).getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return true;
            for (BoundingBox b : built) if (b.isInside(x, y, z)) return true;
            return false;
        }) > 0;
    }

    /** Lets the water around every restored block find its level once the chunk is live: it may have run there before. */
    private static final class Settling extends ChunkView {
        private final WorldGenLevel level;

        Settling(WorldGenLevel level, int cx, int cz) { super(level, cx, cz); this.level = level; }

        @Override
        public void set(int x, int y, int z, byte block) {
            super.set(x, y, z, block);
            BlockPos at = new BlockPos(x, y, z);
            for (Direction d : Direction.values()) {
                BlockPos p = at.relative(d);
                if (Block.isWater(get(p.getX(), p.getY(), p.getZ()))) level.scheduleTick(p, Fluids.WATER, 1);
            }
        }
    }
}
