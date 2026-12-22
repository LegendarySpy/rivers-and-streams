package dev.legendaryspy.riversandstreams.core.check;

import java.util.ArrayList;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** The lab's invariant counts. Each returns violations with locations, so a failure can be looked at. */
public final class Invariants {
    private Invariants() {}

    public record Violation(String test, int x, int y, int z, String detail) {
        @Override public String toString() { return test + " at " + x + "," + y + "," + z + ": " + detail; }
    }

    /** V4: every dry 4-neighbour of a planned water column has ground (after bank cuts) at or above W. */
    public static List<Violation> v4Banks(FinePlan fp) {
        List<Violation> out = new ArrayList<>();
        Hydrology hy = fp.hydrology();
        WaterPlan p = fp.water();
        Window w = p.window;
        boolean[] owned = hy.in.owned();
        for (int i = 0; i < w.size(); i++) {
            if (!owned[i] || !p.isWater(i)) continue;
            int x = w.x(i), z = w.z(i), level = p.level[i];
            for (int d = 0; d < 4; d++) {
                int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
                if (!w.contains(nx, nz)) continue;
                int j = w.index(nx, nz);
                if (p.isWater(j) && owned[j] || hy.isExistingWater(j)) continue;
                if (!owned[j]) {
                    if (pinWater(hy, nx, nz)) continue;
                }
                int top = p.kind[j] == WaterPlan.BANK ? p.level[j] : hy.bankHeight[j];
                if (top < level) out.add(new Violation("V4", nx, level, nz, "bank top " + top + " < W " + level
                    + " (" + (hy.routable[j] ? "routable" : owned[j] ? "margin" : "outside") + ", " + kindName(p.kind[i]) + ")"));
            }
        }
        return out;
    }

    private static String kindName(byte k) {
        return switch (k) { case WaterPlan.CHANNEL -> "channel"; case WaterPlan.LAKE -> "lake"; case WaterPlan.POOL -> "pool"; default -> "other"; };
    }

    private static boolean pinWater(Hydrology hy, int x, int z) {
        for (var pin : hy.in.pins()) {
            for (int k = -pin.halfWidth(); k <= pin.halfWidth(); k++) {
                if (pin.ax() + pin.tx() * k == x && pin.az() + pin.tz() * k == z) return true;
                if (pin.bx() + pin.tx() * k == x && pin.bz() + pin.tz() * k == z) return true;
            }
        }
        return false;
    }

    /** V5: W never rises downstream; inlets meet lakes at or above L; outlets leave at or below L; junctions match. */
    public static List<Violation> v5Monotone(FinePlan fp) {
        List<Violation> out = new ArrayList<>();
        Window w = fp.water().window;
        List<Reach> reaches = fp.channels().reaches();
        for (Reach r : reaches) {
            Centerline c = r.line;
            for (int k = 1; k < c.size; k++)
                if (c.level[k] > c.level[k - 1])
                    out.add(new Violation("V5", (int) c.x[k], c.level[k], (int) c.z[k], "reach " + r.id + " rises " + c.level[k - 1] + "->" + c.level[k]));
            int end = c.level[c.size - 1];
            int x = (int) Math.floor(c.x[c.size - 1]), z = (int) Math.floor(c.z[c.size - 1]);
            switch (r.end) {
                case JUNCTION -> {
                    int next = reaches.get(r.endTarget).line.level[0];
                    if (next > end) out.add(new Violation("V5", x, end, z, "junction rises " + end + "->" + next));
                }
                case LAKE -> {
                    Lake l = fp.hydrology().lakes.get(r.endTarget);
                    if (l.holdsWater() && end < l.level) out.add(new Violation("V5", x, end, z, "inlet below lake " + end + "<" + l.level));
                }
                case SEA, WATER, PIN -> {
                    if (end < r.endLevel) out.add(new Violation("V5", x, end, z, r.end + " inlet below terminal " + end + "<" + r.endLevel));
                }
                default -> {}
            }
            if (r.start == Reach.Start.LAKE_OUTLET) {
                Lake l = fp.hydrology().lakes.get(r.startTarget);
                if (l.holdsWater() && c.level[0] > l.level)
                    out.add(new Violation("V5", (int) c.x[0], c.level[0], (int) c.z[0], "outlet above lake"));
            }
        }
        return out;
    }

    /** V10: every stream ends somewhere classified. */
    public static List<Violation> v10Ends(FinePlan fp) {
        List<Violation> out = new ArrayList<>();
        for (Reach r : fp.channels().reaches()) {
            boolean ok = r.end != null && (r.end != Reach.End.JUNCTION || r.endTarget >= 0);
            if (!ok) out.add(new Violation("V10", (int) r.line.x[r.line.size - 1], 0, (int) r.line.z[r.line.size - 1], "unclassified end"));
        }
        return out;
    }

    /**
     * V7: our source blocks have water or a water-holding block on all four sides and below; our other water blocks
     * have water or a water-holding block below (flowing sheets over a pool and falling columns).
     */
    public static List<Violation> v7Leaks(VoxelVolume after, VoxelVolume before, int x0, int z0, int x1, int z1) {
        List<Violation> out = new ArrayList<>();
        for (int y = after.minY + 1; y < after.maxY(); y++)
            for (int z = z0; z < z1; z++)
                for (int x = x0; x < x1; x++) {
                    byte b = after.get(x, y, z);
                    if (!Block.isWater(b) || b == before.get(x, y, z)) continue;
                    byte below = after.get(x, y - 1, z);
                    if (!Block.isWater(below) && !Block.holdsWater(below))
                        out.add(new Violation("V7", x, y - 1, z, "below " + Block.name(b) + " is " + Block.name(below)));
                    if (!Block.isSource(b)) continue;
                    for (int d = 0; d < 4; d++) {
                        byte nb = after.get(x + Dirs.DX[d], y, z + Dirs.DZ[d]);
                        if (Block.isWater(nb) || Block.holdsWater(nb)) continue;
                        // Air beside a source is a step only when the neighbour column is our water at a lower level.
                        if (isLowerWaterColumn(after, x + Dirs.DX[d], y, z + Dirs.DZ[d])) continue;
                        out.add(new Violation("V7", x + Dirs.DX[d], y, z + Dirs.DZ[d], "beside source is " + Block.name(nb)));
                    }
                }
        return out;
    }

    private static boolean isLowerWaterColumn(VoxelVolume v, int x, int y, int z) {
        for (int yy = y - 1; yy >= v.minY; yy--) {
            byte b = v.get(x, yy, z);
            if (Block.isWater(b)) return true;
            if (!Block.isAir(b)) return false;
        }
        return false;
    }

    /** V8: solid blocks added anywhere except recorded seals. */
    public static List<Violation> v8BuiltUp(VoxelVolume after, VoxelVolume before, java.util.Set<Long> seals) {
        List<Violation> out = new ArrayList<>();
        byte[] a = after.raw(), b = before.raw();
        for (int i = 0; i < a.length; i++) {
            if (!Block.isSolid(a[i]) || Block.isSolid(b[i])) continue;
            int x = after.x0 + i % after.sizeX, z = after.z0 + (i / after.sizeX) % after.sizeZ;
            int y = after.minY + i / (after.sizeX * after.sizeZ);
            if (!seals.contains(key(x, y, z))) out.add(new Violation("V8", x, y, z, "built " + Block.name(a[i])));
        }
        return out;
    }

    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
