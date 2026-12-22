package dev.legendaryspy.riversandstreams.lab.render;

import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/** Plan-view maps. North is up (negative z), east right. */
public final class Maps {
    private Maps() {}

    static final int SEA = 0x2a5d8f, WATER = 0x3f7fbf, LAKE = 0x4f9fd8, CLOSED = 0x6fb7a8, POOL = 0x7fc8e8,
        BANK = 0xc9a66b;

    /** Shaded relief with elevation tint: low green-brown to high pale grey. */
    public static Png hillshade(Window w, short[] h, int seaLevel) {
        Png img = new Png(w.width(), w.depth());
        int width = w.width();
        for (int z = 0; z < w.depth(); z++)
            for (int x = 0; x < width; x++) {
                int i = z * width + x;
                int hx = h[z * width + Math.min(x + 1, width - 1)] - h[z * width + Math.max(x - 1, 0)];
                int hz = h[Math.min(z + 1, w.depth() - 1) * width + x] - h[Math.max(z - 1, 0) * width + x];
                double shade = Math.max(0.35, Math.min(1.25, 0.85 - (hx + hz) * 0.08));
                double t = Math.max(0, Math.min(1, (h[i] - seaLevel) / 140.0));
                int base = t < 0.5 ? Png.mix(0x6d8f4e, 0xa89f78, t * 2) : Png.mix(0xa89f78, 0xe8e8e8, (t - 0.5) * 2);
                img.rgb[i] = Png.mix(0, base, shade / 1.25);
            }
        return img;
    }

    /** Hillshade plus existing water, lakes, pools and channels colored by water level. */
    public static Png streams(Hydrology hy, WaterPlan p) {
        Window w = p.window;
        Png img = hillshade(w, hy.height, hy.in.seaLevel());
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int i = 0; i < w.size(); i++) if (p.kind[i] == WaterPlan.CHANNEL) { lo = Math.min(lo, p.level[i]); hi = Math.max(hi, p.level[i]); }
        for (int i = 0; i < w.size(); i++) {
            if (hy.isExistingWater(i)) img.rgb[i] = hy.waterLevel(i) == hy.in.seaLevel() - 1 ? SEA : Png.mix(SEA, WATER, 0.5);
            if (!hy.in.owned()[i]) { img.rgb[i] = Png.mix(img.rgb[i], 0x000000, 0.35); continue; }
            switch (p.kind[i]) {
                case WaterPlan.CHANNEL -> {
                    double t = hi > lo ? (p.level[i] - lo) / (double) (hi - lo) : 0;
                    img.rgb[i] = Png.mix(0x1f4fbf, 0x3fc8ff, t);
                }
                case WaterPlan.LAKE -> img.rgb[i] = hy.lakes.get(p.feature[i]).kind == dev.legendaryspy.riversandstreams.core.lake.Lake.Kind.CLOSED ? CLOSED : LAKE;
                case WaterPlan.POOL -> img.rgb[i] = POOL;
                case WaterPlan.BANK -> img.rgb[i] = Png.mix(img.rgb[i], BANK, 0.35);
                default -> {}
            }
        }
        return img;
    }

    /** F - H: how deep each pit would fill. */
    public static Png pits(Hydrology hy) {
        Window w = hy.window;
        Png img = hillshade(w, hy.height, hy.in.seaLevel());
        for (int i = 0; i < w.size(); i++) {
            int d = hy.flood.fill[i] - hy.height[i];
            if (hy.isExistingWater(i)) img.rgb[i] = SEA;
            else if (d > 0) img.rgb[i] = Png.mix(0xffe08a, 0xd0302a, Math.min(1, d / 12.0));
        }
        return img;
    }

    /** log Q, dark to bright. */
    public static Png discharge(Hydrology hy) {
        Window w = hy.window;
        Png img = new Png(w.width(), w.depth());
        double max = 1;
        for (float q : hy.discharge) max = Math.max(max, q);
        double lmax = Math.log10(max);
        for (int i = 0; i < w.size(); i++) {
            double t = hy.discharge[i] <= 1 ? 0 : Math.log10(hy.discharge[i]) / lmax;
            img.rgb[i] = hy.isExistingWater(i) ? 0x10203a : Png.mix(0x101010, 0xfff2a0, Math.pow(t, 1.6));
        }
        return img;
    }

    /** Lakes by kind over a muted relief. */
    public static Png lakes(Hydrology hy, WaterPlan p) {
        Window w = p.window;
        Png img = hillshade(w, hy.height, hy.in.seaLevel());
        for (int i = 0; i < w.size(); i++) {
            img.rgb[i] = Png.mix(img.rgb[i], 0xffffff, 0.45);
            if (hy.isExistingWater(i)) img.rgb[i] = SEA;
            if (p.kind[i] == WaterPlan.LAKE) img.rgb[i] = hy.lakes.get(p.feature[i]).kind == dev.legendaryspy.riversandstreams.core.lake.Lake.Kind.CLOSED ? 0xd0802a : LAKE;
            if (p.kind[i] == WaterPlan.POOL) img.rgb[i] = 0x8a4fd0;
            if (p.kind[i] == WaterPlan.CHANNEL) img.rgb[i] = 0x2f6fcf;
        }
        return img;
    }

    /** Flow arrows on a coarse lattice over the streams map. */
    public static Png flow(Hydrology hy, WaterPlan p, int step) {
        Png img = streams(hy, p);
        Window w = p.window;
        for (int z = step / 2; z < w.depth(); z += step)
            for (int x = step / 2; x < w.width(); x += step) {
                int i = z * w.width() + x;
                if (!p.isWater(i) || p.flowSpeed[i] == 0) continue;
                double a = (p.flowDir[i] & 255) / 256.0 * 2 * Math.PI;
                double len = step * 0.45 * Math.min(1, 0.3 + (p.flowSpeed[i] & 255) / 255.0);
                for (double t = 0; t <= len; t += 0.5)
                    img.set((int) Math.round(x + Math.cos(a) * t), (int) Math.round(z + Math.sin(a) * t), 0xffffff);
                img.set(x, z, 0xff3030);
            }
        return img;
    }
}
