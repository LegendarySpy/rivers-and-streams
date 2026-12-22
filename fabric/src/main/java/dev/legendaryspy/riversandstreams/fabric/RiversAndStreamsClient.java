package dev.legendaryspy.riversandstreams.fabric;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import dev.legendaryspy.riversandstreams.fabric.client.DevAutoplay;
import dev.legendaryspy.riversandstreams.fabric.client.RiverLife;

public final class RiversAndStreamsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Flows.clientLevel = () -> Minecraft.getInstance().level;
        RiverLife.register();
        DevAutoplay.register();
    }
}
