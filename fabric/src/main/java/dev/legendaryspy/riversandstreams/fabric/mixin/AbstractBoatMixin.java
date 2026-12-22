package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/** A rowed boat climbs a river's steps: held up by a ledge no more than a block high with river water over it, it rides onto it. */
@Mixin(AbstractBoat.class)
abstract class AbstractBoatMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void rivers$climb(AbstractBoat boat, MoverType type, Vec3 motion, Operation<Void> move) {
        Vec3 from = boat.position();
        move.call(boat, type, motion);
        if (!boat.horizontalCollision || !boat.isInWater() || !(boat.getControllingPassenger() instanceof Player)) return;
        Vec3 left = new Vec3(from.x + motion.x - boat.getX(), 0, from.z + motion.z - boat.getZ());
        double rise = Math.floor(boat.getY()) + 1.001 - boat.getY();
        AABB up = boat.getBoundingBox().move(0, rise, 0);
        if (left.lengthSqr() < 1e-6 || !rivers$riverIn(boat, up.expandTowards(left.normalize().scale(0.5)))
            || !boat.level().noCollision(boat, up.expandTowards(left))) return;
        boat.setPos(boat.getX() + left.x, boat.getY() + rise, boat.getZ() + left.z);
        boat.setDeltaMovement(motion.x, 0, motion.z);
    }

    /** Whether river water runs through the lowest blocks of a box. */
    @Unique
    private static boolean rivers$riverIn(Entity boat, AABB box) {
        for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.minY, box.maxZ)))
            if (boat.level().getFluidState(p).is(FluidTags.WATER) && (Flows.entryAt(boat.level(), p) != null || Flows.entryAt(boat.level(), p.below()) != null)) return true;
        return false;
    }
}
