package dev.legendaryspy.riversandstreams.fabric;

import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import dev.legendaryspy.riversandstreams.core.carve.Carver;
import dev.legendaryspy.riversandstreams.core.flow.FlowBuilder;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;

/**
 * Carves the plan into one chunk and stores its flow layer. Runs once per chunk before any feature,
 * when terrain and vanilla carvers are final: whatever a data pack paints by the shape of the ground sees the finished one.
 */
public final class Carving {
    private Carving() {}

    public static void carve(WorldGenLevel level, ChunkGenerator generator, ChunkAccess chunk) {
        LevelWater water = LevelWater.of(level.getLevel(), generator);
        if (water == null) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        ChunkView view = new ChunkView(level, cx, cz);
        Carver carver = new Carver(view, water.plans());
        carver.carveChunk(cx, cz, null);
        carver.carveEdges(cx, cz, (x, z) -> !level.getChunk(x, z).getPersistedStatus().isOrAfter(ChunkStatus.FEATURES), null);
        FlowLayer flow = FlowBuilder.build(water.plans(), view, cx, cz);
        if (!flow.isEmpty()) chunk.setAttached(Flows.LAYER, flow);
    }
}
