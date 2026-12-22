package dev.legendaryspy.riversandstreams.fabric.test;

import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import dev.legendaryspy.riversandstreams.core.WorldSettings;
import dev.legendaryspy.riversandstreams.fabric.Settings;
import dev.legendaryspy.riversandstreams.fabric.client.RiversScreen;

/** With {@code riversandstreams.menu}, opens Rivers from Create World, moves the sliders and pictures the model each time. */
public final class RiverMenu implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext ctx) {
        if (System.getProperty("rivers.menu") == null) return;
        Path out = Path.of(System.getProperty("rivers.out", "screenshots"));
        Settings.save(WorldSettings.defaults());
        ctx.runOnClient(mc -> CreateWorldScreen.openFresh(mc, () -> mc.gui.setScreen(null)));
        ctx.waitForScreen(CreateWorldScreen.class);
        ctx.runOnClient(mc -> ((CreateWorldScreen) mc.gui.screen()).getUiState().setSeed(System.getProperty("rivers.seed", "42")));
        ctx.runOnClient(mc -> mc.gui.screen().children().stream().filter(TabNavigationBar.class::isInstance)
            .map(TabNavigationBar.class::cast).findFirst().orElseThrow().selectTab(2, false));
        ctx.waitTicks(5);
        shot(ctx, out, "more");
        ctx.clickScreenButton("riversandstreams.rivers");
        ctx.waitForScreen(RiversScreen.class);
        map(ctx, out, "default");
        slide(ctx, 0, 1);
        slide(ctx, 3, 1);
        map(ctx, out, "most");
        slide(ctx, 0, 0);
        slide(ctx, 3, 0);
        slide(ctx, 1, 0);
        map(ctx, out, "least");
        ctx.clickScreenButton("riversandstreams.rivers.reset");
        ctx.runOnClient(mc -> ((RiversScreen) mc.gui.screen()).zoom(4));
        map(ctx, out, "close");
        ctx.clickScreenButton("gui.done");
        ctx.waitForScreen(CreateWorldScreen.class);
        System.out.println("SURVEY saved " + Settings.forNewWorlds());
        Settings.save(WorldSettings.defaults());
        ctx.setScreen(() -> null);
    }

    /** Presses the n-th slider at a share of its length, as a player would. */
    private static void slide(ClientGameTestContext ctx, int n, double share) {
        ctx.runOnClient(mc -> {
            var slider = mc.gui.screen().children().stream().filter(AbstractSliderButton.class::isInstance)
                .map(AbstractSliderButton.class::cast).toList().get(n);
            var at = new net.minecraft.client.input.MouseButtonEvent(slider.getX() + 4 + share * (slider.getWidth() - 8), slider.getY() + 10,
                new net.minecraft.client.input.MouseButtonInfo(0, 0));
            slider.onClick(at, false);
            slider.onRelease(at);
        });
    }

    private static void map(ClientGameTestContext ctx, Path out, String name) {
        long t0 = System.nanoTime();
        ctx.waitFor(mc -> mc.gui.screen() instanceof RiversScreen s && !s.isDrawing(), 20 * 60);
        System.out.printf("SURVEY map %s after %.1f s%n", name, (System.nanoTime() - t0) / 1e9);
        ctx.waitTicks(3);
        shot(ctx, out, name);
    }

    private static void shot(ClientGameTestContext ctx, Path out, String name) {
        ctx.takeScreenshot(TestScreenshotOptions.of(name).withDestinationDir(out).disableCounterPrefix());
    }
}
