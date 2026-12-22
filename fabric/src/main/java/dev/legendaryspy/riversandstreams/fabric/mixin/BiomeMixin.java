package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Freezing;

/** Moving water resists freezing, in world generation and in weather alike, and thin ice carries no snow. */
@Mixin(Biome.class)
abstract class BiomeMixin {
    @ModifyReturnValue(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z", at = @At("RETURN"))
    private boolean rivers$moving(boolean freezes, LevelReader level, BlockPos pos, boolean checkNeighbors) {
        return freezes && Freezing.allows(level, pos);
    }

    @ModifyReturnValue(method = "shouldSnow", at = @At("RETURN"))
    private boolean rivers$thinIce(boolean snows, LevelReader level, BlockPos pos) {
        return snows && !level.getBlockState(pos.below()).is(Blocks.FROSTED_ICE);
    }
}
