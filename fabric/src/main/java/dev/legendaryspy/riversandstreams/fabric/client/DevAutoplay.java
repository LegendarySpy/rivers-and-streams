package dev.legendaryspy.riversandstreams.fabric.client;

import java.io.IOException;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.util.FileUtil;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/**
 * Development only: with -Drivers.autoplay=SEED the client skips the menus once and opens a fresh creative world
 * with that seed and cheats on, so a play session starts straight in the world being tested.
 * -Drivers.at="X Y Z YAW PITCH" also starts the player there, flying.
 */
public final class DevAutoplay {
    private DevAutoplay() {}

    private static boolean done, placed;

    public static void register() {
        String seed = System.getProperty("rivers.autoplay");
        if (seed == null) return;
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (done || !(screen instanceof TitleScreen)) return;
            done = true;
            client.execute(() -> open(client, screen, Long.parseLong(seed)));
        });
        String at = System.getProperty("rivers.at");
        if (at == null) return;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (placed || !done || client.player == null) return;
            placed = true;
            client.player.getAbilities().flying = true;
            client.player.onUpdateAbilities();
            client.player.connection.sendCommand("tp @s " + at);
        });
    }

    private static void open(Minecraft mc, Screen parent, long seed) {
        String name = "Rivers & Streams " + seed;
        LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, LevelSettings.DifficultySettings.DEFAULT, true,
            WorldDataConfiguration.DEFAULT).withDifficulty(Difficulty.PEACEFUL);
        try {
            String folder = FileUtil.findAvailableName(mc.getLevelSource().getBaseDir(), name, "");
            mc.createWorldOpenFlows().createFreshLevel(folder, settings, new WorldOptions(seed, true, false),
                WorldPresets::createNormalWorldDimensions, parent);
        } catch (IOException e) {
            throw new IllegalStateException("cannot create the autoplay world", e);
        }
    }
}
