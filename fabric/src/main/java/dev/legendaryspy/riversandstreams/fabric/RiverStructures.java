package dev.legendaryspy.riversandstreams.fabric;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/**
 * Keeps surface structures out of planned rivers: buildings that would stand in the water or hang over a cut bank are
 * left out, and a structure whose first building would is not started. Village streets stay, since vanilla lays them
 * over water as plank bridges.
 */
final class RiverStructures {
    private static final Logger LOG = LogUtils.getLogger();
    /** A building may lose this share of the ground under it: a corner over the bank. */
    private static final double TOLERANCE = 0.125;

    private RiverStructures() {}

    static @Nullable StructureStart clear(@Nullable StructureStart start, PlanLookup plans) {
        if (start == null || start.getStructure().step() != GenerationStep.Decoration.SURFACE_STRUCTURES) return start;
        List<StructurePiece> pieces = start.getPieces(), kept = new ArrayList<>(pieces.size());
        for (StructurePiece p : pieces) {
            if (isStreet(p) || !undermined(p.getBoundingBox(), plans)) kept.add(p);
            else if (p == pieces.getFirst()) {
                LOG.debug("No structure at chunk {}: a river runs there", start.getChunkPos());
                return null;
            }
        }
        if (kept.size() == pieces.size()) return start;
        LOG.debug("Structure at chunk {}: left out {} of {} pieces in a river's way", start.getChunkPos(),
            pieces.size() - kept.size(), pieces.size());
        return new StructureStart(start.getStructure(), start.getChunkPos(), start.getReferences(), new PiecesContainer(kept));
    }

    private static boolean isStreet(StructurePiece p) {
        return p instanceof PoolElementStructurePiece pool
            && pool.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING;
    }

    private static boolean undermined(BoundingBox b, PlanLookup plans) {
        int lost = 0;
        for (int z = b.minZ(); z <= b.maxZ(); z++)
            for (int x = b.minX(); x <= b.maxX(); x++) {
                long c = plans.column(x, z);
                if (Column.isWater(c) ? b.maxY() >= Column.bed(c)
                    : Column.kind(c) == WaterPlan.BANK && b.minY() > Column.level(c) + 1) lost++;
            }
        return lost > TOLERANCE * b.getXSpan() * b.getZSpan();
    }
}
