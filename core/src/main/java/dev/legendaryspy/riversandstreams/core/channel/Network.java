package dev.legendaryspy.riversandstreams.core.channel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.IntList;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.Pin;

/**
 * Channel extraction, pruning and the stream graph.
 *
 * <p>Channels are owned cells that carry a stream (Hydrology.stream) along the D8 graph. Lakes collapse their depression: inflowing channels end
 * at their depression (ChannelBuilder extends them to the footprint), outflow starts at the pour point. A channel that
 * would leave the region anywhere but an outlet pin is removed with everything upstream of it: the neighbour cannot
 * know about it, so keeping it would put a dead end at the border.
 */
public final class Network {
    public final List<Reach> reaches;
    /** Reaches in topological order, upstream first. */
    public final int[] topo;
    public final Stats stats;

    public record Stats(int channelCells, int lostCrossings, int capCut, int spursPruned, int pinStubs) {}

    private Network(List<Reach> reaches, int[] topo, Stats stats) {
        this.reaches = reaches; this.topo = topo; this.stats = stats;
    }

    public static Network build(Hydrology hy, Params p) {
        Window w = hy.window;
        int n = w.size(), width = w.width();
        int[] order = hy.flow.order;
        boolean[] owned = hy.in.owned();
        float[] q = hy.discharge;
        List<Pin> pins = hy.in.pins();
        long self = hy.in.regionId();

        // Downstream pointers; outlet pins force their upstream cell to drain across the pin.
        int[] down = new int[n];
        for (int i = 0; i < n; i++) down[i] = hy.flow.downstream(i);
        boolean[] ch = new boolean[n];
        for (int i = 0; i < n; i++)
            ch[i] = owned[i] && !hy.outlet[i] && hy.stream[i] && !inLake(hy, i);
        int stubs = 0;
        for (Pin pin : pins) {
            if (pin.upstreamRegion() != self || !w.contains(pin.ax(), pin.az()) || !w.contains(pin.bx(), pin.bz()))
                continue;
            int a = w.index(pin.ax(), pin.az()), b = w.index(pin.bx(), pin.bz());
            if (!owned[a] || inLake(hy, a)) continue;
            down[a] = b;
            if (!ch[a]) { ch[a] = true; stubs++; }
        }
        for (int k = 0; k < pins.size(); k++) {
            Pin pin = pins.get(k);
            if (pin.downstreamRegion() == self && w.contains(pin.bx(), pin.bz())) {
                int b = w.index(pin.bx(), pin.bz());
                if (owned[b] && !hy.outlet[b] && !inLake(hy, b)) ch[b] = true;
            }
        }

        // Downstream-first passes: drop channels that leave the region off-pin, channels behind thin-cap runs, and
        // channels that end in a sink (a swallow hole or a pit too big to fill): every stream we draw reaches a lake,
        // the sea, existing water or a pin, instead of running into a wall or a hole.
        int lost = 0, capCut = 0;
        int[] capRun = new int[n];
        boolean[] drop = new boolean[n];
        for (int k = 0; k < n; k++) {
            int i = order[k];
            if (!ch[i]) continue;
            int d = down[i];
            boolean bad;
            if (d < 0) bad = true;
            else if (ch[d]) bad = drop[d];
            else {
                Terminal t = terminal(hy, d);
                bad = t == null || t.end() == Reach.End.SINK;
            }
            if (bad && (d < 0 || !ch[d] || !drop[d])) lost++;
            capRun[i] = hy.thinCap[i] ? 1 + (d >= 0 && ch[d] ? capRun[d] : 0) : 0;
            if (!bad && capRun[i] >= p.capRun()) { bad = true; capCut++; }
            drop[i] = bad;
        }
        for (int i = 0; i < n; i++) if (drop[i]) ch[i] = false;
        // Heads left sitting on thin caps below a cut are removed head-down; a lake's outlet is no head.
        boolean[] outlet = new boolean[n];
        for (Lake lake : hy.lakes) if (lake.hasOutlet() && lake.pour >= 0) outlet[lake.pour] = true;
        int[] inflow = countInflows(ch, down, n);
        for (int k = n - 1; k >= 0; k--) {
            int i = order[k];
            if (ch[i] && hy.thinCap[i] && inflow[i] == 0 && hy.pinAt[i] < 0 && !outlet[i]) {
                ch[i] = false;
                if (down[i] >= 0 && ch[down[i]]) inflow[down[i]]--;
            }
        }

        // Spurs: a tributary shorter than L_min from its head to a junction is removed.
        int spurs = pruneSpurs(hy, p, ch, down, order, n, width);

        // Reaches.
        inflow = countInflows(ch, down, n);
        int[] virtual = new int[n];
        for (Lake lake : hy.lakes)
            if (lake.hasOutlet() && lake.pour >= 0 && ch[lake.pour]) virtual[lake.pour]++;
        for (Pin pin : pins)
            if (pin.downstreamRegion() == self && w.contains(pin.bx(), pin.bz())) {
                int b = w.index(pin.bx(), pin.bz());
                if (ch[b]) virtual[b]++;
            }
        int[] reachOfStart = new int[n];
        Arrays.fill(reachOfStart, -1);
        List<Reach> reaches = new ArrayList<>();
        IntList cells = new IntList();
        for (int k = n - 1; k >= 0; k--) {
            int s = order[k];
            if (!ch[s] || inflow[s] + virtual[s] == 1 && virtual[s] == 0) continue;
            cells.clear();
            int c = s;
            while (true) {
                cells.add(c);
                int d = down[c];
                if (d >= 0 && ch[d] && inflow[d] == 1 && virtual[d] == 0) c = d; else break;
            }
            int[] arr = cells.toArray();
            float[] dq = new float[arr.length];
            for (int m = 0; m < arr.length; m++) dq[m] = q[arr[m]];
            Reach r = new Reach(reaches.size(), arr, dq);
            reachOfStart[s] = r.id;
            reaches.add(r);
        }
        for (Reach r : reaches) {
            int s = r.first();
            r.start = inflow[s] + virtual[s] >= 2 ? Reach.Start.JUNCTION : Reach.Start.HEAD;
            // A lake's pour or an inflow pin starts the reach even when a tributary joins at the same cell.
            if (virtual[s] > 0) {
                Lake outLake = lakeWithPour(hy, s);
                if (outLake != null) { r.start = Reach.Start.LAKE_OUTLET; r.startLevel = outLake.level; r.startTarget = outLake.id; }
                int pk = hy.pinAt[s];
                if (pk >= 0 && pins.get(pk).downstreamRegion() == self) {
                    r.start = Reach.Start.PIN_INFLOW; r.startLevel = pins.get(pk).level(); r.startTarget = pk;
                }
            }
            int d = down[r.last()];
            if (d >= 0 && ch[d]) {
                r.end = Reach.End.JUNCTION;
                r.endTarget = reachOfStart[d];
                reaches.get(r.endTarget).upstream.add(r.id);
                continue;
            }
            Terminal t = terminal(hy, d);
            r.end = t.end; r.endLevel = t.level; r.endTarget = t.target;
        }
        List<Reach> traced = reaches;
        int[] topo = new int[traced.size()];
        Integer[] idx = new Integer[traced.size()];
        int[] popPos = new int[n];
        for (int k = 0; k < n; k++) popPos[order[k]] = k;
        for (int k = 0; k < idx.length; k++) idx[k] = k;
        Arrays.sort(idx, (x, y) -> Integer.compare(popPos[traced.get(y).first()], popPos[traced.get(x).first()]));
        for (int k = 0; k < idx.length; k++) topo[k] = idx[k];
        int chCount = 0;
        for (boolean b : ch) if (b) chCount++;
        return new Network(traced, topo, new Stats(chCount, lost, capCut, spurs, stubs));
    }

    private static boolean inLake(Hydrology hy, int i) {
        Lake l = hy.lakeAt(i);
        return l != null;
    }

    private static Lake lakeWithPour(Hydrology hy, int cell) {
        for (Lake l : hy.lakes) if (l.hasOutlet() && l.pour == cell) return l;
        return null;
    }

    private record Terminal(Reach.End end, int level, int target) {}

    /** What a channel ends in when its next cell {@code d} is not a channel cell; null if it would be lost. */
    private static Terminal terminal(Hydrology hy, int d) {
        if (d < 0) return null;
        if (hy.isExistingWater(d)) {
            int level = hy.waterLevel(d);
            return new Terminal(level == hy.in.seaLevel() - 1 ? Reach.End.SEA : Reach.End.WATER, level, -1);
        }
        if (hy.flood.sink[d]) return new Terminal(Reach.End.SINK, hy.height[d], -1);
        int pk = hy.pinAt[d];
        if (pk >= 0 && hy.in.pins().get(pk).upstreamRegion() == hy.in.regionId())
            return new Terminal(Reach.End.PIN, hy.in.pins().get(pk).level(), pk);
        Lake l = hy.lakeAt(d);
        if (l != null) return new Terminal(l.holdsWater() ? Reach.End.LAKE : Reach.End.SINK, l.level, l.id);
        return null;
    }

    private static int[] countInflows(boolean[] ch, int[] down, int n) {
        int[] inflow = new int[n];
        for (int i = 0; i < n; i++) if (ch[i] && down[i] >= 0 && ch[down[i]]) inflow[down[i]]++;
        return inflow;
    }

    private static int pruneSpurs(Hydrology hy, Params p, boolean[] ch, int[] down, int[] order, int n, int width) {
        float[] len = new float[n];
        int[] bestUp = new int[n];
        float[] bestLen = new float[n];
        Arrays.fill(bestUp, -1);
        boolean[] cutRoot = new boolean[n];
        int pruned = 0;
        // Lake outlets and pins are not heads: what they carry comes from beyond the channel, so they count as long.
        for (Lake lake : hy.lakes) if (lake.hasOutlet() && lake.pour >= 0) bestLen[lake.pour] = (float) p.lMin();
        for (int i = 0; i < n; i++) if (hy.pinAt[i] >= 0) bestLen[i] = (float) p.lMin();
        // Upstream first: len[i] = longest channel path from a head to i.
        for (int k = n - 1; k >= 0; k--) {
            int i = order[k];
            if (!ch[i]) continue;
            len[i] = Math.max(bestLen[i], 0);
            int d = down[i];
            if (d < 0 || !ch[d]) continue;
            float step = (float) stepLength(i, d, width);
            float l = len[i] + step;
            if (l > bestLen[d] || l == bestLen[d] && (bestUp[d] < 0 || i < bestUp[d])) { bestUp[d] = i; bestLen[d] = l; }
        }
        for (int k = n - 1; k >= 0; k--) {
            int i = order[k];
            if (!ch[i]) continue;
            int d = down[i];
            if (d < 0 || !ch[d] || bestUp[d] == i) continue;
            // i joins d as a side branch; keep it only if long enough.
            if (len[i] + stepLength(i, d, width) < p.lMin()) { cutRoot[i] = true; pruned++; }
        }
        // Remove the cut branches: everything upstream of a cut root.
        boolean[] gone = new boolean[n];
        for (int k = 0; k < n; k++) {
            int i = order[k];
            if (!ch[i]) continue;
            int d = down[i];
            gone[i] = cutRoot[i] || (d >= 0 && ch[d] && gone[d]);
        }
        for (int i = 0; i < n; i++) if (gone[i]) ch[i] = false;
        return pruned;
    }

    private static double stepLength(int a, int b, int width) {
        int dx = Math.abs(a % width - b % width), dz = Math.abs(a / width - b / width);
        return dx + dz == 2 ? Math.sqrt(2) : 1;
    }
}
