package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/** Our water has the river biome's fish and squid wherever the land's own biome has no water life. */
@Mixin(NaturalSpawner.class)
abstract class NaturalSpawnerMixin {
    @ModifyReturnValue(method = "mobsAt", at = @At("RETURN"))
    private static WeightedList<MobSpawnSettings.SpawnerData> rivers$riverLife(WeightedList<MobSpawnSettings.SpawnerData> mobs,
            ServerLevel level, StructureManager structures, ChunkGenerator generator, MobCategory category, BlockPos pos) {
        if (category != MobCategory.WATER_AMBIENT && category != MobCategory.WATER_CREATURE) return mobs;
        if (!mobs.isEmpty() || Flows.entryAt(level, pos) == null) return mobs;
        return level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.RIVER).value().getAttributes()
            .applyModifier(EnvironmentAttributes.NATURAL_MOB_SPAWNS, EnvironmentAttributes.NATURAL_MOB_SPAWNS.defaultValue()).getMobsToSpawn(category);
    }
}
