package dev.legendaryspy.riversandstreams.core.region;

import java.util.ArrayList;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.channel.Hydraulics;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * Finds the pins on a region's border. A pin exists where the coarse flow crosses a coarse cell edge
 * that is also a region border, with discharge at least {@code pinQFactor * q0}. Everything about it is computed from
 * the coarse answer of the upstream cell and exact heights on the two column rows along that edge, which both regions
 * hold in their windows, so both find the same pin.
 */
public final class PinFinder {
    private PinFinder() {}

    /**
     * @param bounds region bounds in coarse cells {cx0, cz0, cx1, cz1}
     * @param terrain exact terrain covering the border band (the region window)
     */
    public static List<Pin> find(long region, int[] bounds, Regions grid, CoarseField coarse, Params p,
                                 TerrainTile terrain) {
        List<Pin> pins = new ArrayList<>();
        double qMin = p.pinQFactor() * p.q0();
        for (int cz = bounds[1] - 1; cz <= bounds[3]; cz++)
            for (int cx = bounds[0] - 1; cx <= bounds[2]; cx++) {
                int d = coarse.dir(cx, cz);
                if (d == Dirs.NONE) continue;
                long from = grid.regionOf(cx, cz), to = grid.regionOf(cx + Dirs.DX[d], cz + Dirs.DZ[d]);
                if (from == to || (from != region && to != region)) continue;
                double q = coarse.discharge(cx, cz);
                if (q < qMin) continue;
                Pin pin = place(cx, cz, d, q, from, to, coarse.cell(), p, terrain);
                if (pin != null) pins.add(pin);
            }
        return pins;
    }

    /** The pin on the edge of coarse cell (cx, cz) in direction d, or null when the crossing is existing water. */
    static Pin place(int cx, int cz, int d, double q, long from, long to, int cell, Params p, TerrainTile t) {
        int dx = Dirs.DX[d], dz = Dirs.DZ[d];
        // Column a: the last row inside the upstream cell; b = a + (dx, dz). Tangent runs along the edge.
        int ax0 = dx > 0 ? cx * cell + cell - 1 : cx * cell, az0 = dz > 0 ? cz * cell + cell - 1 : cz * cell;
        int tx = dx == 0 ? 1 : 0, tz = dz == 0 ? 1 : 0;
        int r = Math.min(Hydraulics.halfWidth(p, q), (cell - 3) / 2);
        int best = -1, bestG = Integer.MAX_VALUE;
        for (int s = r + 1; s <= cell - 2 - r; s++) {
            int g = ground(t, ax0 + tx * s, az0 + tz * s, dx, dz);
            if (g < bestG) { bestG = g; best = s; }
        }
        int ax = ax0 + tx * best, az = az0 + tz * best;
        int ring = Integer.MAX_VALUE;
        for (int k = -r - 1; k <= r + 1; k++) {
            int x = ax + tx * k, z = az + tz * k;
            if (water(t, x, z) || water(t, x + dx, z + dz)) return null;
            if (Math.abs(k) == r + 1) ring = Math.min(ring, Math.min(t.top(x, z), t.top(x + dx, z + dz)));
        }
        int level = Math.min(ring, bestG);
        return new Pin(ax, az, ax + dx, az + dz, tx, tz, r, level, q, from, to);
    }

    private static int ground(TerrainTile t, int x, int z, int dx, int dz) {
        return Math.max(t.top(x, z), t.top(x + dx, z + dz));
    }

    private static boolean water(TerrainTile t, int x, int z) {
        return t.waterTop[t.index(x, z)] != TerrainTile.NO_WATER;
    }
}
