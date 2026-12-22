package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.AgeableWaterCreature;
import net.minecraft.world.entity.animal.fish.WaterAnimal;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/** Vanilla only lets fish spawn near sea level; our water has them at any height, two blocks deep or more. */
@Mixin({WaterAnimal.class, AgeableWaterCreature.class})
abstract class WaterSpawnRulesMixin {
    @ModifyReturnValue(method = {"checkSurfaceWaterAnimalSpawnRules", "checkSurfaceAgeableWaterCreatureSpawnRules"}, at = @At("RETURN"))
    private static boolean rivers$anyHeight(boolean allowed, @Local(argsOnly = true) LevelAccessor level, @Local(argsOnly = true) BlockPos pos) {
        return allowed || Flows.entryAt(level, pos) != null && level.getBlockState(pos.above()).is(Blocks.WATER);
    }
}
