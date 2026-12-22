package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Freezing;

/** Thin ice on moving water in world generation. */
@Mixin(SnowAndFreezeFeature.class)
abstract class SnowAndFreezeFeatureMixin {
    @WrapOperation(method = "place", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/WorldGenLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z", ordinal = 0))
    private boolean rivers$thinIce(WorldGenLevel level, BlockPos pos, BlockState ice, int flags, Operation<Boolean> set) {
        return set.call(level, pos, Freezing.ice(level, pos), flags);
    }
}
