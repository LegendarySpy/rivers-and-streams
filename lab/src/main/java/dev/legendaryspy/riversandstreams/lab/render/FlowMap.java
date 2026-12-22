package dev.legendaryspy.riversandstreams.lab.render;

import java.awt.Color;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * Plan view of a window's flow layers, drawn from the decoded layers so the picture
 * shows what the game will read. Over a hillshade, each water column is colored by direction (hue) with speed as
 * brightness; still water is a flat grey-blue. Dark arrows on a 4-block grid make direction readable without a legend.
 * North is up, east right; chunk borders are faint lines.
 */
public final class FlowMap {
    private FlowMap() {}

    private static final int S = 6, ARROW_GRID = 4, STILL = 0x9fb3c4, ARROW = 0x141414;

    /** @param layers per chunk, row order (z outer), the window covering whole chunks starting at its origin */
    public static Png render(Window w, short[] heights, int seaLevel, FlowLayer[] layers) {
        Png shade = Maps.hillshade(w, heights, seaLevel);
        Png img = new Png(w.width() * S, w.depth() * S);
        int chunksX = w.width() / 16;
        FlowLayer.Entry[] top = new FlowLayer.Entry[w.size()];
        for (int c = 0; c < layers.length; c++)
            for (FlowLayer.Entry e : layers[c].entries()) // sorted by minY within a column: the last one is the highest
                top[((c / chunksX) * 16 + e.z()) * w.width() + (c % chunksX) * 16 + e.x()] = e;
        for (int z = 0; z < w.depth(); z++)
            for (int x = 0; x < w.width(); x++) {
                FlowLayer.Entry e = top[z * w.width() + x];
                int c = e == null ? shade.get(x, z) : e.speed() == 0 ? STILL
                    : Color.HSBtoRGB(e.dir() / 256f, 0.8f, 0.45f + 0.55f * e.speed() / 255f) & 0xFFFFFF;
                for (int py = 0; py < S; py++)
                    for (int px = 0; px < S; px++) {
                        boolean border = x % 16 == 0 && px == 0 || z % 16 == 0 && py == 0;
                        img.set(x * S + px, z * S + py, border ? Png.mix(c, 0, 0.25) : c);
                    }
            }
        for (int z = ARROW_GRID / 2; z < w.depth(); z += ARROW_GRID)
            for (int x = ARROW_GRID / 2; x < w.width(); x += ARROW_GRID) {
                FlowLayer.Entry e = top[z * w.width() + x];
                if (e != null && e.speed() > 0) arrow(img, (x + 0.5) * S, (z + 0.5) * S, e.radians(), ARROW_GRID * S * (0.3 + 0.55 * e.speed() / 255.0));
            }
        return img;
    }

    private static void arrow(Png img, double cx, double cz, double a, double len) {
        double dx = Math.cos(a), dz = Math.sin(a), hx = cx + dx * len / 2, hz = cz + dz * len / 2;
        line(img, cx - dx * len / 2, cz - dz * len / 2, hx, hz);
        double head = Math.min(5, len * 0.4);
        for (int side = -1; side <= 1; side += 2) {
            double b = a + Math.PI + side * 0.5;
            line(img, hx, hz, hx + Math.cos(b) * head, hz + Math.sin(b) * head);
        }
    }

    private static void line(Png img, double x0, double z0, double x1, double z1) {
        int n = (int) Math.ceil(Math.hypot(x1 - x0, z1 - z0) * 2);
        for (int k = 0; k <= n; k++) {
            double t = n == 0 ? 0 : (double) k / n;
            img.set((int) (x0 + (x1 - x0) * t), (int) (z0 + (z1 - z0) * t), ARROW);
        }
    }
}
