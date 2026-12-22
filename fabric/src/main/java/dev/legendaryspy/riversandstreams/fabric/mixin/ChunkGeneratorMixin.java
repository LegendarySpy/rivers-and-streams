package dev.legendaryspy.riversandstreams.fabric.mixin;

import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.legendaryspy.riversandstreams.fabric.Carving;

/** Rivers are cut before the first feature of a chunk; no biome feature list can promise that. */
@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void rivers$carve(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        Carving.carve(level, (ChunkGenerator) (Object) this, chunk);
    }
}
