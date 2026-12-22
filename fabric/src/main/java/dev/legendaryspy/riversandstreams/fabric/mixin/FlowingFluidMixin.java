package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/** Hooks into water: planned water flows along the plan's direction; falling water and other water stay vanilla. */
@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
    @Inject(method = "getFlow", at = @At("HEAD"), cancellable = true)
    private void rivers$plannedFlow(BlockGetter level, BlockPos pos, FluidState state, CallbackInfoReturnable<Vec3> cir) {
        if (state.isFalling()) return;
        Vec3 flow = Flows.flowAt(level, pos);
        if (flow != null) cir.setReturnValue(flow);
    }

    /** Planned rivers never rise above their planned surface, so their steps can bend. */
    @WrapOperation(method = "getNewLiquid", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/material/FlowingFluid;canConvertToSource(Lnet/minecraft/server/level/ServerLevel;)Z"))
    private boolean rivers$keepSurface(FlowingFluid self, ServerLevel level, Operation<Boolean> original, @Local(argsOnly = true) BlockPos pos) {
        return original.call(self, level) && !Flows.aboveSurface(level, pos);
    }
}
