package dev.legendaryspy.riversandstreams.fabric.mixin;

import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.SpriteSources;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.legendaryspy.riversandstreams.fabric.RiversAndStreams;
import dev.legendaryspy.riversandstreams.fabric.client.SlowWater;

/** Registers {@link SlowWater} with vanilla's own atlas sources. */
@Mixin(SpriteSources.class)
abstract class SpriteSourcesMixin {
    @Inject(method = "bootstrap", at = @At("TAIL"))
    private static void rivers$slowWater(WritableRegistry<MapCodec<? extends SpriteSource>> registry, CallbackInfo ci) {
        Registry.register(registry, RiversAndStreams.id("slow_water"), SlowWater.CODEC);
    }
}
