package dev.legendaryspy.riversandstreams.fabric.mixin;

import java.util.Map;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import dev.legendaryspy.riversandstreams.fabric.client.SlowWater;

@Mixin(FluidStateModelSet.class)
abstract class FluidStateModelSetMixin {
    @Inject(method = "bake", at = @At("HEAD"))
    private static void rivers$slowWater(MaterialBaker materials, CallbackInfoReturnable<Map<Fluid, FluidModel>> cir) {
        SlowWater.baked = materials.get(new Material(SlowWater.SPRITE), () -> "Slow water");
    }
}
