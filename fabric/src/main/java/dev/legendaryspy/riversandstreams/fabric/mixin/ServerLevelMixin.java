package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Freezing;

/** Thin ice on moving water in cold weather, and never solid ice. */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z", ordinal = 0))
    private boolean rivers$thinIce(ServerLevel level, BlockPos pos, BlockState ice, Operation<Boolean> set) {
        BlockState thin = Freezing.ice(level, pos);
        // Placed without its own tick, which would melt it by daylight as it does under Frost Walker.
        return thin.is(Blocks.FROSTED_ICE) ? level.setBlock(pos, thin, Block.UPDATE_ALL | Block.UPDATE_SKIP_ON_PLACE) : set.call(level, pos, ice);
    }

    @WrapMethod(method = "tickPrecipitation")
    private void rivers$weather(BlockPos pos, Operation<Void> original) {
        Freezing.weather((ServerLevel) (Object) this, pos, () -> original.call(pos));
    }
}
