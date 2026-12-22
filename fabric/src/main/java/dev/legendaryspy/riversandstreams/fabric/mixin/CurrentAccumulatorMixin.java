package dev.legendaryspy.riversandstreams.fabric.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hook 2: current strength. Vanilla averages the touched blocks' flow vectors for players but normalizes
 * them for every other entity, so a longer planned flow vector (faster water) would not push items, boats or mobs
 * harder, nor slower water less. This keeps the mean length of the moving water and applies it to their impulse;
 * vanilla's own vectors have unit length, so vanilla water is unchanged.
 */
@Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction$CurrentAccumulator")
abstract class CurrentAccumulatorMixin {
    @Unique private double rivers$lengthSum;
    @Unique private int rivers$moving;

    @Inject(method = "reset", at = @At("HEAD"))
    private void rivers$reset(CallbackInfo ci) { rivers$lengthSum = 0; rivers$moving = 0; }

    @Inject(method = "accumulate", at = @At("HEAD"))
    private void rivers$accumulate(Vec3 flow, CallbackInfo ci) {
        double length = flow.length();
        if (length == 0) return;
        rivers$lengthSum += length;
        rivers$moving++;
    }

    @Inject(method = "getImpulse", at = @At("RETURN"), cancellable = true)
    private void rivers$strength(Entity entity, double scale, CallbackInfoReturnable<Vec3> cir) {
        if (entity instanceof Player || rivers$moving == 0) return;
        double mean = rivers$lengthSum / rivers$moving;
        if (Math.abs(mean - 1) > 1e-3) cir.setReturnValue(cir.getReturnValue().scale(mean));
    }
}
