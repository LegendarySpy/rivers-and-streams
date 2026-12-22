package dev.legendaryspy.riversandstreams.fabric.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.tabs.GridLayoutTab;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.legendaryspy.riversandstreams.fabric.client.RiversScreen;

/** Adds Rivers under the other world options on the Create World screen. */
@Mixin(targets = "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen$MoreTab")
abstract class MoreTabMixin extends GridLayoutTab {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void rivers$addRivers(CallbackInfo ci) {
        layout.addChild(Button.builder(Component.translatable("riversandstreams.rivers"), b -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.gui.screen() instanceof CreateWorldScreen parent) mc.gui.setScreen(new RiversScreen(parent));
        }).width(210).build(), 3, 0);
    }
}
