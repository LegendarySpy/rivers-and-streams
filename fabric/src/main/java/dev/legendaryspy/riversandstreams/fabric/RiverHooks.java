package dev.legendaryspy.riversandstreams.fabric;

import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.carve.CaveGuard;

/** Entry points for mixins into package-private wiring. */
public final class RiverHooks {
    private RiverHooks() {}

    /** {@link CaveGuard#floors} for a chunk of a planned overworld; null when nothing there is guarded. */
    public static int @Nullable [] caveFloors(ChunkGenerator generator, ChunkAccess chunk) {
        LevelWater water = LevelWater.of(generator);
        return water == null ? null
            : CaveGuard.floors(water.plans(), chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ());
    }

    /** {@link RiverStructures#clear} for a structure of a planned overworld. */
    public static @Nullable StructureStart clearRivers(ChunkGenerator generator, @Nullable StructureStart start) {
        LevelWater water = LevelWater.of(generator);
        return water == null ? start : RiverStructures.clear(start, water.plans());
    }
}
