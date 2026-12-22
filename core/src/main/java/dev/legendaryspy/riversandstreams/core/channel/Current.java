package dev.legendaryspy.riversandstreams.core.channel;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.MinHeap;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;

/**
 * Which way all the water runs, as one grid. Every column starts with a pull: a channel along its line, a lake toward
 * its outlet, a river the world already had toward the sea. Then each column settles to the mean of its own pull and
 * its four neighbours, and slides along any bank it touches. Joins, bays, bends and mouths all follow from that.
 */
final class Current {
    /** Speed of a big natural river, and of a lake at its outlet; streams run at 48 and up. */
    private static final int RIVER = 28, LAKE = 40;
    /** How firmly a column holds to its own pull against its neighbours' four votes. */
    private static final float CHANNEL_HOLD = 1.5f, OPEN_HOLD = 0.08f;
    private static final int ROUNDS = 24;
    /** Path lengths count for less than the coarse map's distance to the sea, so one river never runs two ways. */
    private static final float PATH = 0.5f;
    /** Blocks from open sea over which a river's current fades in. */
    private static final float MOUTH = 64;

    private final Hydrology hy;
    private final WaterPlan plan;
    private final Window w;
    private final int width, n;
    private final float[] vx, vz, dist;

    private Current(Hydrology hy, WaterPlan plan) {
        this.hy = hy;
        this.plan = plan;
        w = plan.window;
        width = w.width();
        n = w.size();
        vx = new float[n];
        vz = new float[n];
        dist = new float[n];
        Arrays.fill(dist, Float.POSITIVE_INFINITY);
    }

    /** Sets direction and speed of the planned water, and adds {@link WaterPlan#CURRENT} columns for natural rivers. */
    static void solve(Hydrology hy, WaterPlan plan) { new Current(hy, plan).run(); }

    private boolean natural(int i) { return hy.isExistingWater(i) && !plan.isWater(i); }

    private void run() {
        MinHeap heap = new MinHeap(256);
        for (Lake l : hy.lakes)
            if (l.holdsWater() && l.hasOutlet() && hy.footprint[l.exit] == l.id) { dist[l.exit] = 1; heap.push(l.exit, 1); }
        spread(heap, 1, false);
        // Natural water is left where the coarse map takes over: in the open sea and past the region's edge.
        boolean[] owned = hy.in.owned();
        for (int i = 0; i < n; i++) {
            if (!natural(i)) continue;
            float sea = hy.in.toSea().at(w.x(i), w.z(i));
            if (sea == Float.POSITIVE_INFINITY || sea > 0 && owned[i]) continue;
            dist[i] = sea;
            heap.push(i, sea);
        }
        spread(heap, PATH, true);

        IntList water = new IntList();
        float[] px = new float[n], pz = new float[n], hold = new float[n];
        for (int i = 0; i < n; i++) {
            boolean ours = plan.isWater(i);
            if (!ours && (!natural(i) || dist[i] == Float.POSITIVE_INFINITY || dist[i] == 0)) continue;
            if (ours && plan.kind[i] == WaterPlan.CHANNEL) {
                double a = (plan.flowDir[i] & 255) * (Math.PI / 128);
                float speed = plan.flowSpeed[i] & 255;
                px[i] = (float) Math.cos(a) * speed;
                pz[i] = (float) Math.sin(a) * speed;
                hold[i] = CHANNEL_HOLD;
            } else if (dist[i] != Float.POSITIVE_INFINITY) {
                float gx = slope(i, 1, 0), gz = slope(i, 0, 1), g = (float) Math.hypot(gx, gz);
                float speed = ours ? Math.max(1, LAKE * (float) Math.exp(-dist[i] / 12)) : RIVER;
                if (g > 0) { px[i] = -gx / g * speed; pz[i] = -gz / g * speed; }
                hold[i] = OPEN_HOLD;
            }
            vx[i] = px[i];
            vz[i] = pz[i];
            if (!w.isEdge(i)) water.add(i);
        }
        for (int round = 0; round < ROUNDS; round++)
            for (int k = 0; k < water.size(); k++) {
                int i = water.get(round % 2 == 0 ? k : water.size() - 1 - k);
                float x = hold[i] * px[i], z = hold[i] * pz[i];
                for (int d = 0; d < 4; d++) {
                    int j = i + Dirs.DX[d] + Dirs.DZ[d] * width;
                    boolean open = plan.isWater(j) || natural(j) || !owned[j];
                    // A bank passes on the current along it, not into it.
                    if (open || Dirs.DX[d] == 0) x += open && (plan.isWater(j) || natural(j)) ? vx[j] : vx[i];
                    if (open || Dirs.DZ[d] == 0) z += open && (plan.isWater(j) || natural(j)) ? vz[j] : vz[i];
                }
                vx[i] = x / (4 + hold[i]);
                vz[i] = z / (4 + hold[i]);
            }
        for (int k = 0; k < water.size(); k++) store(water.get(k), owned);
    }

    private void store(int i, boolean[] owned) {
        float speed = (float) Math.hypot(vx[i], vz[i]);
        byte dir = angle(vx[i], vz[i]);
        if (plan.kind[i] == WaterPlan.CHANNEL) {
            if (speed > 0.5f) plan.flowDir[i] = dir;
        } else if (plan.isWater(i)) {
            if (speed < 0.5f && dist[i] == Float.POSITIVE_INFINITY) return;
            plan.flowDir[i] = dir;
            plan.flowSpeed[i] = (byte) Math.clamp(Math.round(speed), 1, 255);
        } else if (owned[i]) {
            int s = Math.round(Math.max(speed, RIVER / 2f) * Math.min(1, hy.in.toSea().at(w.x(i), w.z(i)) / MOUTH));
            if (s < 1 || plan.kind[i] != WaterPlan.NONE) return;
            plan.kind[i] = WaterPlan.CURRENT;
            plan.level[i] = plan.bed[i] = (short) hy.waterLevel(i);
            plan.flowDir[i] = dir;
            plan.flowSpeed[i] = (byte) Math.min(255, s);
        }
    }

    /** Grows {@link #dist} from the seeds in the heap, through natural water or within each lake. */
    private void spread(MinHeap heap, float step, boolean natural) {
        while (!heap.isEmpty()) {
            float dc = heap.peekKey();
            int c = heap.pop();
            if (dc > dist[c] || w.isEdge(c)) continue;
            for (int d = 0; d < 8; d++) {
                int j = c + Dirs.DX[d] + Dirs.DZ[d] * width;
                if (natural ? !natural(j) : hy.footprint[j] != hy.footprint[c]) continue;
                float nd = dc + (d < 4 ? step : step * 1.4142135f);
                if (nd < dist[j]) { dist[j] = nd; heap.push(j, nd); }
            }
        }
    }

    /** Central difference of the path distance along one axis, one-sided where a neighbour has none. */
    private float slope(int i, int dx, int dz) {
        if (w.isEdge(i)) return 0;
        float a = dist[i + dx + dz * width], b = dist[i - dx - dz * width];
        if (a == Float.POSITIVE_INFINITY) a = dist[i];
        if (b == Float.POSITIVE_INFINITY) b = dist[i];
        return a - b;
    }

    static byte angle(double x, double z) {
        return (byte) Math.floorMod(Math.round(Math.atan2(z, x) / (2 * Math.PI) * 256), 256);
    }
}
