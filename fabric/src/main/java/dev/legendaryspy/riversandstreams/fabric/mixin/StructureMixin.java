package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.RiverHooks;

/** Buildings keep out of planned rivers. */
@Mixin(Structure.class)
abstract class StructureMixin {
    @ModifyReturnValue(method = "generate", at = @At("RETURN"))
    private StructureStart rivers$clearRivers(StructureStart start, @Local(argsOnly = true) ChunkGenerator generator) {
        return RiverHooks.clearRivers(generator, start);
    }
}
