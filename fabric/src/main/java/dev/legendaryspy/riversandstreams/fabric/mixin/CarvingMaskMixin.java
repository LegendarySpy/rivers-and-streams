package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.core.carve.CaveGuard;
import dev.legendaryspy.riversandstreams.fabric.RiverHooks;

/** Vanilla caves and ravines stay out of the corridor around planned water (see {@link CaveGuard}). */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class CarvingMaskMixin {
    @ModifyReturnValue(method = "generateCarvingMask", at = @At("RETURN"))
    private CarvingMask rivers$guardRivers(CarvingMask mask, ChunkAccess chunk) {
        if (mask == null) return null;
        int[] floors = RiverHooks.caveFloors((ChunkGenerator) (Object) this, chunk);
        if (floors == null) return mask;
        mask.applyFilter((x, y, z) -> y < floors[z * 16 + x]);
        return mask.isEmpty() ? null : mask;
    }
}
