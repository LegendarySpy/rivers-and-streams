package dev.legendaryspy.riversandstreams.fabric.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.function.DoubleConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.WorldSettings;
import dev.legendaryspy.riversandstreams.fabric.Settings;
import dev.legendaryspy.riversandstreams.fabric.RiversAndStreams;

/** River settings for new worlds, beside a map of the world being created. */
public final class RiversScreen extends Screen {
    private static final Identifier MAP = RiversAndStreams.id("river_preview");
    private static final int GAP = 10, ROW = 24, WHITE = 0xFFFFFFFF;

    private final CreateWorldScreen parent;
    private final @Nullable RiverPreview preview;
    private WorldSettings settings = Settings.forNewWorlds();
    private @Nullable TextureResources texture;
    private RiverPreview.@Nullable Map drawn;
    private int mapX;
    private double zoom = 1, panX, panZ;

    public RiversScreen(CreateWorldScreen parent) {
        super(Component.translatable("riversandstreams.rivers"));
        this.parent = parent;
        preview = RiverPreview.of(parent.getUiState().getSettings());
        replan();
    }

    @Override
    protected void init() {
        int column = Math.min(160, width / 3), x = GAP, y = GAP + 20;
        mapX = x + column + GAP;
        slider(x, y, column, "streams", settings.streams(), WorldSettings.MIN_STREAMS, WorldSettings.MAX_STREAMS, 0.05,
            v -> settings = new WorldSettings(v, settings.width(), settings.maxWidth(), settings.lakes(), settings.bends()));
        slider(x, y + ROW, column, "width", settings.width(), WorldSettings.MIN_WIDTH, WorldSettings.MAX_WIDTH, 0.05,
            v -> settings = new WorldSettings(settings.streams(), v, settings.maxWidth(), settings.lakes(), settings.bends()));
        slider(x, y + 2 * ROW, column, "max_width", settings.maxWidth(), WorldSettings.NARROWEST, WorldSettings.WIDEST, 1,
            v -> settings = new WorldSettings(settings.streams(), settings.width(), (int) v, settings.lakes(), settings.bends()));
        slider(x, y + 3 * ROW, column, "lakes", settings.lakes(), 0, WorldSettings.MAX_LAKES, 0.05,
            v -> settings = new WorldSettings(settings.streams(), settings.width(), settings.maxWidth(), v, settings.bends()));
        slider(x, y + 4 * ROW, column, "bends", settings.bends(), 0, WorldSettings.MAX_BENDS, 0.05,
            v -> settings = new WorldSettings(settings.streams(), settings.width(), settings.maxWidth(), settings.lakes(), v));
        int half = (column - 4) / 2, bottom = Math.max(y + 5 * ROW + 4, height - GAP - 20);
        addRenderableWidget(Button.builder(Component.translatable("riversandstreams.rivers.reset"), b -> {
            settings = WorldSettings.defaults();
            rebuildWidgets();
            replan();
        }).bounds(x, bottom, half, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> {
            Settings.save(settings);
            onClose();
        }).bounds(x + column - half, bottom, half, 20).build());
    }

    private void slider(int x, int y, int width, String name, double value, double min, double max, double step, DoubleConsumer set) {
        addRenderableWidget(new AbstractSliderButton(x, y, width, 20, Component.empty(), (value - min) / (max - min)) {
            { updateMessage(); }

            private double value() { return Math.round((min + this.value * (max - min)) / step) * step; }

            @Override protected void updateMessage() {
                setMessage(Component.translatable("riversandstreams.rivers." + name, Math.round(step < 1 ? value() * 100 : value())));
            }

            @Override protected void applyValue() {
                WorldSettings before = settings;
                set.accept(value());
                if (!settings.equals(before)) replan();
            }
        });
    }

    /** Whether the map still shows older settings. */
    public boolean isDrawing() { return preview != null && !preview.failed() && (preview.busy() || preview.map() == null); }

    /** Zooms the map about its middle. */
    public void zoom(double by) { zoom = Math.clamp(zoom * by, 1, 12); }

    private void replan() { if (preview != null) preview.plan(settings); }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (super.mouseDragged(event, dx, dy)) return true;
        if (event.x() < mapX) return false;
        pan(-dx, -dy);
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (super.mouseScrolled(x, y, scrollX, scrollY)) return true;
        if (x < mapX) return false;
        double before = zoom, ox = x - (mapX + width) / 2.0, oy = y - height / 2.0;
        zoom(Math.pow(1.15, scrollY));
        pan(ox * (zoom / before - 1), oy * (zoom / before - 1)); // toward the pointer
        return true;
    }

    /** Moves the view over the map by a distance on the screen. */
    private void pan(double dx, double dy) {
        if (drawn == null) return;
        double scale = scale(drawn);
        panX = Math.clamp(panX + dx / scale, -drawn.width() / 2.0, drawn.width() / 2.0);
        panZ = Math.clamp(panZ + dy / scale, -drawn.depth() / 2.0, drawn.depth() / 2.0);
    }

    /** Screen units per block; at zoom 1 the whole map shows. */
    private double scale(RiverPreview.Map map) {
        return Math.min((width - mapX - GAP) / (double) map.width(), (height - 2.0 * GAP) / map.depth()) * zoom;
    }

    private void upload(RiverPreview.Map map) {
        clearMap();
        try (NativeImage image = new NativeImage(map.width(), map.depth(), false)) {
            for (int z = 0, i = 0; z < map.depth(); z++) for (int x = 0; x < map.width(); x++, i++) image.setPixel(x, z, map.pixels()[i]);
            texture = TextureResources.from2dImage(() -> "Rivers & Streams river map", image);
        }
        minecraft.getTextureManager().registerProvider(MAP, new ExternalTextureProvider(texture));
        drawn = map;
    }

    private void clearMap() {
        drawn = null;
        if (texture == null) return;
        minecraft.getTextureManager().release(MAP);
        texture.close();
        texture = null;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        RiverPreview.Map map = preview == null ? null : preview.map();
        if (map != null) {
            if (map != drawn) upload(map);
            double scale = scale(map), x = (mapX + width) / 2.0 - (map.width() / 2.0 + panX) * scale, y = height / 2.0 - (map.depth() / 2.0 + panZ) * scale;
            graphics.enableScissor(mapX, 0, width, height);
            graphics.blit(MAP, (int) Math.round(x), (int) Math.round(y), (int) Math.round(x + map.width() * scale), (int) Math.round(y + map.depth() * scale), 0, 1, 0, 1);
            graphics.disableScissor();
        }
        super.extractRenderState(graphics);
        graphics.text(font, title, GAP, GAP + 2, WHITE);
        if (map == null)
            graphics.centeredText(font, Component.translatable(preview == null || preview.failed() ? "riversandstreams.rivers.unavailable" : "riversandstreams.rivers.loading"),
                (mapX + width) / 2, height / 2 - 4, WHITE);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void removed() {
        clearMap();
        if (preview != null) preview.close();
    }
}
