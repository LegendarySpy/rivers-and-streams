package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Flows;
import dev.legendaryspy.riversandstreams.fabric.client.SlowWater;

/**
 * Slow currents run slower on the water's surface: only ours are shorter than a full step, vanilla's never are. And
 * water below a ledge that water runs over reaches up to it, where vanilla leaves a strip of the ledge bare.
 */
@Mixin(FluidRenderer.class)
abstract class FluidRendererMixin {
    @ModifyExpressionValue(method = "tesselate", at = @At(value = "INVOKE", ordinal = 0,
        target = "Lnet/minecraft/client/renderer/block/FluidModel;flowingMaterial()Lnet/minecraft/client/resources/model/sprite/Material$Baked;"))
    private Material.Baked rivers$slow(Material.Baked flowing, @Local Vec3 flow) {
        Material.Baked slow = SlowWater.baked;
        return slow != null && flow.lengthSqr() < Flows.SLOW * Flows.SLOW ? slow : flowing;
    }

    @ModifyReturnValue(method = "getHeight(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)F", at = @At("RETURN"))
    private float rivers$reachLedge(float height, BlockAndTintGetter level, Fluid fluid, BlockPos pos, BlockState state, FluidState fluidState) {
        return height < 0 && fluid == Fluids.WATER && level.getFluidState(pos.above()).is(fluid) ? 1 : height;
    }
}
