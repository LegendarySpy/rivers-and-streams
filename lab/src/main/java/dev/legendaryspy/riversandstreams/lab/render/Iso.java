package dev.legendaryspy.riversandstreams.lab.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Isometric view of a carved window, seen from the south-east (north-west corner at the top), drawn back to front
 * with the painter's algorithm: each column is a stack of cubes from the lowest face its front neighbours leave
 * visible up to its top. Water is drawn as translucent cubes over the bed, so depth reads as darker blue; seals are
 * magenta wherever they show, and the top of every column holding a seal is tinted so buried seals are still seen.
 * Caves cut by the window's edges show as dark voids.
 */
public final class Iso {
    private Iso() {}

    /** Half tile width, half tile height and cube height, in pixels. */
    private static final int HW = 4, HH = 2, V = 4;
    private static final int BACKGROUND = 0xdde3e9, SEAL = 0xff40c0, CAVE = 0x2b2b30;
    private static final double WATER_ALPHA = 0.35;
    private static final int TOP = 1, LEFT = 2, RIGHT = 3;
    /** Cube sprite relative to the top face's center: dx, dy, face triples. */
    private static final int[] SPRITE = sprite();

    public static Png render(VoxelVolume v, int x0, int z0, int w, int d, Set<Long> seals) {
        int[] solid = new int[w * d], water = new int[w * d];
        boolean[] sealed = new boolean[w * d];
        int floor = Integer.MAX_VALUE, ymax = Integer.MIN_VALUE;
        for (int lz = 0; lz < d; lz++)
            for (int lx = 0; lx < w; lx++) {
                int i = lz * w + lx, x = x0 + lx, z = z0 + lz, t = v.topSolid(x, z), wt = t;
                while (wt + 1 < v.maxY() && Block.isWater(v.get(x, wt + 1, z))) wt++;
                solid[i] = t;
                water[i] = wt;
                floor = Math.min(floor, t - 2);
                ymax = Math.max(ymax, wt);
            }
        for (long k : seals) {
            int x = (int) (k >> 38), z = (int) (k << 26 >> 38); // Invariants.key layout
            if (x >= x0 && x < x0 + w && z >= z0 && z < z0 + d) sealed[(z - z0) * w + x - x0] = true;
        }
        Png img = new Png((w + d) * HW, (w + d) * HH + (ymax - floor + 1) * V);
        Arrays.fill(img.rgb, BACKGROUND);
        for (int s = 0; s <= w + d - 2; s++)
            for (int lx = Math.max(0, s - d + 1); lx <= Math.min(w - 1, s); lx++) {
                int lz = s - lx, i = lz * w + lx, x = x0 + lx, z = z0 + lz;
                int sx = (lx - lz) * HW + d * HW, sy0 = (lx + lz) * HH + HH + ymax * V;
                int bottom = floor;
                if (lx < w - 1 && lz < d - 1) bottom = Math.max(floor, Math.min(solid[i], Math.min(solid[i + 1], solid[i + w]) + 1));
                for (int y = bottom; y <= solid[i]; y++) {
                    byte b = v.get(x, y, z);
                    int c = seals.contains(Invariants.key(x, y, z)) ? SEAL
                        : Block.isAir(b) || Block.isNonTerrain(b) ? CAVE : Slices.color(b);
                    cube(img, sx, sy0 - y * V, c, 1, sealed[i] && y == water[i]);
                }
                for (int y = solid[i] + 1; y <= water[i]; y++)
                    cube(img, sx, sy0 - y * V, Slices.color(v.get(x, y, z)), WATER_ALPHA, sealed[i] && y == water[i]);
            }
        return img;
    }

    private static void cube(Png img, int cx, int cy, int color, double alpha, boolean sealMark) {
        for (int k = 0; k < SPRITE.length; k += 3) {
            int px = cx + SPRITE[k], py = cy + SPRITE[k + 1], face = SPRITE[k + 2];
            if (px < 0 || py < 0 || px >= img.width || py >= img.height) continue;
            int c = face == TOP ? (sealMark ? Png.mix(color, SEAL, 0.6) : color) : Png.mix(0, color, face == LEFT ? 0.8 : 0.64);
            img.set(px, py, alpha >= 1 ? c : Png.mix(img.get(px, py), c, alpha));
        }
    }

    private static int[] sprite() {
        List<Integer> out = new ArrayList<>();
        for (int py = -HH; py < HH + V; py++)
            for (int px = -HW; px < HW; px++) {
                double u = px + 0.5, vy = py + 0.5, edge = Math.abs(u) * HH / HW;
                int face = vy >= -HH + edge && vy < HH - edge ? TOP : vy >= HH - edge && vy < HH - edge + V ? (u < 0 ? LEFT : RIGHT) : 0;
                if (face != 0) { out.add(px); out.add(py); out.add(face); }
            }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
}
