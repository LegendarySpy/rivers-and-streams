package dev.legendaryspy.riversandstreams.lab.render;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** RGB raster with integer upscaling on write. */
public final class Png {
    public final int width, height;
    public final int[] rgb;

    public Png(int width, int height) { this.width = width; this.height = height; this.rgb = new int[width * height]; }

    public void set(int x, int y, int c) { if (x >= 0 && y >= 0 && x < width && y < height) rgb[y * width + x] = c; }

    public int get(int x, int y) { return rgb[y * width + x]; }

    public void write(Path path, int scale) throws IOException {
        Files.createDirectories(path.getParent());
        BufferedImage img = new BufferedImage(width * scale, height * scale, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height * scale; y++)
            for (int x = 0; x < width * scale; x++) img.setRGB(x, y, rgb[(y / scale) * width + x / scale]);
        ImageIO.write(img, "png", path.toFile());
    }

    public static int rgb(double r, double g, double b) {
        return (c(r) << 16) | (c(g) << 8) | c(b);
    }

    public static int mix(int a, int b, double t) {
        double r = ((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t;
        double g = ((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t;
        double bl = (a & 255) * (1 - t) + (b & 255) * t;
        return rgb(r, g, bl);
    }

    private static int c(double v) { return (int) Math.max(0, Math.min(255, Math.round(v))); }

    public static int scaleFor(int size) { return size >= 1024 ? 1 : Math.max(1, 768 / size); }
}
