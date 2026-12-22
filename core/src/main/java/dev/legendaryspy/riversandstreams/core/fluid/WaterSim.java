package dev.legendaryspy.riversandstreams.core.fluid;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.BlockView;
import dev.legendaryspy.riversandstreams.core.world.Material;

/**
 * Vanilla 26.4.1 water updates over the core block vocabulary. See the package documentation for the rules, the
 * block model and the tick order.
 *
 * <p>An instance keeps scratch buffers and is reusable, but not thread-safe: use one per thread. Every call
 * snapshots the cells it needs from the view, so the view is read once per cell and only {@link #simulate} writes.
 */
public final class WaterSim {
    /** Falling water: the non-source state with amount 8. */
    public static final byte FALLING = Block.flowing(8, true);

    private static final byte SOURCE = Block.SOURCE;
    /** Stands in for everything below the view: water never leaves through the bottom. */
    private static final byte FLOOR = Block.solid(Material.BEDROCK);

    /** {@code WaterFluid.getSlopeFindDistance}. */
    private static final int SLOPE_FIND_DISTANCE = 4;
    private static final int NO_SLOPE = 1000;

    /**
     * Cells read around a ticking cell: a spread target is 1 away and the slope search walks 4 further, looking one
     * below each; the block under a falling target is 2 below; the fluid above a target is 1 above.
     */
    private static final int MARGIN_SIDE = 1 + SLOPE_FIND_DISTANCE, MARGIN_UP = 1, MARGIN_DOWN = 2;

    private static final byte IN_PATCH = 1, PENDING = 2;

    /** Per block byte: bit 0 keeps water out (full collision shape or lava), bit 1 is vanilla's legacy "solid". */
    private static final byte[] KIND = new byte[256];
    private static final byte BLOCKS = 1, SOLID = 2;

    static {
        for (int m = 1; m <= 0x3F; m++) KIND[m] = BLOCKS | SOLID;
        // Powder snow is in #washed_away_by_fluids and has no collision shape for fluids: water destroys it.
        KIND[Material.POWDER_SNOW] = 0;
        KIND[Block.WOODY] = BLOCKS | SOLID;
        KIND[Block.LAVA] = BLOCKS;
    }

    private final PlanLookup plans;

    /** Plain vanilla water. */
    public WaterSim() { this((x, z) -> Column.NONE); }

    /** Vanilla water, except that two sources never make a third above a planned river's surface. */
    public WaterSim(PlanLookup plans) { this.plans = plans; }

    private byte[] g = new byte[0];
    private byte[] flags = new byte[0];
    private byte[] before = new byte[0];
    private int ox, oy, oz, sx, sy, sz, dz, dy;
    /** Horizontal neighbour offsets in vanilla's {@code Direction.Plane.HORIZONTAL} order: north, east, south, west. */
    private final int[] side = new int[4];
    private final byte[] spread = new byte[4];

    private int[] current = new int[0], next = new int[0];
    private int nextCount;

    /** Dry mode records the cells a tick would change instead of changing them. */
    private boolean dry;
    private int[] found = new int[16];
    private int foundCount;
    private int outsideSpreads;

    // ---------------------------------------------------------------- public API

    /**
     * Runs vanilla water ticks inside {@code patch} until none is pending or {@code maxSteps} batches have run, and
     * writes the changed patch cells back to the view. Cells outside the patch are a fixed boundary: read, never
     * ticked, never written. Every water cell of the patch starts with a tick scheduled, in y, z, x order.
     */
    public SimResult simulate(BlockView v, Box patch, int maxSteps) {
        load(v, patch);
        dry = false;
        outsideSpreads = 0;
        ensureQueues(patch.volume());
        if (before.length < g.length) before = new byte[g.length];
        System.arraycopy(g, 0, before, 0, dy * sy);

        flood(patch);
        nextCount = 0;
        forEachPatchCell(patch, i -> { if (g[i] < 0) schedule(i); });

        int steps = 0, ticks = 0;
        while (nextCount > 0 && steps < maxSteps) {
            int[] batch = next; next = current; current = batch;
            int count = nextCount;
            nextCount = 0;
            // Vanilla drains the whole batch before running it, so a cell of this batch can be scheduled again.
            for (int k = 0; k < count; k++) flags[batch[k]] &= ~PENDING;
            for (int k = 0; k < count; k++) tick(batch[k]);
            ticks += count;
            steps++;
        }

        int changed = 0;
        for (int y = patch.y0(); y < patch.y1(); y++)
            for (int z = patch.z0(); z < patch.z1(); z++)
                for (int x = patch.x0(), i = index(x, y, z); x < patch.x1(); x++, i++)
                    if (g[i] != before[i]) { v.set(x, y, z, g[i]); changed++; }
        return new SimResult(changed, steps, ticks, nextCount == 0, outsideSpreads);
    }

    /** Number of cells {@link #unstable} reports. Zero exactly when the water in the box is a fixed point. */
    public int countUnstable(BlockView v, Box box) {
        return findUnstable(v, box);
    }

    /**
     * The cells a vanilla water tick somewhere in the box would change, as sorted distinct x, y, z triples: water
     * cells of the box whose own state would change, and non-water cells (possibly just outside the box) that a
     * water cell of the box would spread into. Each tick is judged alone against the unchanged view. Empty exactly
     * when no tick of any water cell in the box changes a block.
     */
    public int[] unstable(BlockView v, Box box) {
        int n = findUnstable(v, box);
        int[] out = new int[n * 3];
        for (int k = 0; k < n; k++) {
            int i = found[k];
            out[k * 3] = ox + i % sx;
            out[k * 3 + 1] = oy + i / dy;
            out[k * 3 + 2] = oz + i % dy / sx;
        }
        return out;
    }

    /**
     * Vanilla's {@code FlowingFluid.getNewLiquid} at a position water can occupy: the water state the cell takes
     * given its neighbours, or {@link Block#AIR} when it would hold no water.
     */
    public byte newLiquid(BlockView v, int x, int y, int z) {
        load(v, new Box(x, y, z, x + 1, y + 1, z + 1));
        return newLiquid(index(x, y, z));
    }

    /** What a vanilla water tick at the position does. A position without water does nothing. */
    public WaterTick tick(BlockView v, int x, int y, int z) {
        load(v, new Box(x - 1, y - 1, z - 1, x + 2, y + 1, z + 2));
        dry = false;
        nextCount = 0;
        ensureQueues(18);
        int i = index(x, y, z);
        byte down = g[i - dy], north = g[i + side[0]], east = g[i + side[1]], south = g[i + side[2]], west = g[i + side[3]];
        tick(i);
        return new WaterTick(g[i], written(down, i - dy), written(north, i + side[0]), written(south, i + side[2]),
            written(west, i + side[3]), written(east, i + side[1]));
    }

    private void ensureQueues(int cells) {
        if (current.length < cells) { current = new int[cells]; next = new int[cells]; }
    }

    private byte written(byte before, int i) { return g[i] == before ? Block.AIR : g[i]; }

    // ---------------------------------------------------------------- snapshot

    private void load(BlockView v, Box box) {
        ox = box.x0() - MARGIN_SIDE; oy = box.y0() - MARGIN_DOWN; oz = box.z0() - MARGIN_SIDE;
        sx = box.x1() + MARGIN_SIDE - ox; sy = box.y1() + MARGIN_UP - oy; sz = box.z1() + MARGIN_SIDE - oz;
        dz = sx; dy = Math.multiplyExact(sx, sz);
        int n = Math.multiplyExact(dy, sy);
        if (g.length < n) { g = new byte[n]; flags = new byte[n]; }
        side[0] = -dz; side[1] = 1; side[2] = dz; side[3] = -1;

        int minY = v.minY(), maxY = v.maxY();
        int i = 0;
        for (int y = oy; y < oy + sy; y++) {
            if (y < minY || y >= maxY) {
                Arrays.fill(g, i, i + dy, y < minY ? FLOOR : Block.AIR);
                i += dy;
                continue;
            }
            for (int z = oz; z < oz + sz; z++)
                for (int x = ox; x < ox + sx; x++) g[i++] = canonical(v.get(x, y, z));
        }
        Arrays.fill(flags, 0, n, (byte) 0);
        forEachPatchCell(box, c -> flags[c] = IN_PATCH);
    }

    private interface CellAction { void at(int index); }

    private void forEachPatchCell(Box box, CellAction action) {
        for (int y = box.y0(); y < box.y1(); y++)
            for (int z = box.z0(); z < box.z1(); z++)
                for (int x = box.x0(), i = index(x, y, z); x < box.x1(); x++, i++) action.at(i);
    }

    private int index(int x, int y, int z) { return ((y - oy) * sz + (z - oz)) * sx + (x - ox); }

    /** Vanilla has ten water states: source, amounts 1..7, and falling (non-source amount 8). */
    private static byte canonical(byte b) {
        if (b >= 0) return b;
        if (Block.isSource(b)) return SOURCE;
        int amount = Block.amount(b);
        return Block.isFalling(b) || amount >= 8 ? FALLING : Block.flowing(Math.max(amount, 1), false);
    }

    private int findUnstable(BlockView v, Box box) {
        load(v, box);
        dry = true;
        foundCount = 0;
        forEachPatchCell(box, this::tick);
        Arrays.sort(found, 0, foundCount);
        int n = 0;
        for (int k = 0; k < foundCount; k++) if (k == 0 || found[k] != found[k - 1]) found[n++] = found[k];
        return foundCount = n;
    }

    // ---------------------------------------------------------------- vanilla rules

    private static boolean blocks(byte b) { return (KIND[b & 0xFF] & BLOCKS) != 0; }

    /** {@code FlowingFluid.tick}. */
    private void tick(int i) {
        byte b = g[i];
        if (b >= 0) return;
        if (b != SOURCE) {
            byte now = newLiquid(i);
            if (now != b) {
                if (dry) { record(i); return; }
                set(i, now);
                if (now == Block.AIR) return;
                b = now;
            }
        }

        // FlowingFluid.spread
        byte below = g[i - dy];
        if (below >= 0 && !blocks(below)) {
            spreadTo(i - dy, newLiquid(i - dy));
            if (sourceNeighbours(i) >= 3) spreadToSides(i, b);
            return;
        }
        // Sources always try the sides; other water only when it does not stand over a hole (water or open space).
        if (b == SOURCE || blocks(below)) spreadToSides(i, b);
    }

    /** {@code FlowingFluid.getNewLiquid}. */
    private byte newLiquid(int i) {
        int highest = 0, sources = 0;
        for (int k = 0; k < 4; k++) {
            byte b = g[i + side[k]];
            if (b < 0) {
                if (b == SOURCE) sources++;
                highest = Math.max(highest, b & 0x0F);
            }
        }
        if (sources >= 2 && !abovePlan(i)) {
            byte below = g[i - dy];
            if (below == SOURCE || (KIND[below & 0xFF] & SOLID) != 0) return SOURCE;
        }
        if (g[i + dy] < 0) return FALLING;
        return highest <= 1 ? Block.AIR : (byte) (0x80 | highest - 1);
    }

    /**
     * Fills the open cells above planned rivers with the running water their sources feed. Vanilla spreads only along
     * the shortest way down but keeps running water wherever it is fed, so what it settles to depends on the order of
     * its ticks; this is the fullest settled state, reached by only ever adding water, so every chunk finds the same.
     */
    private void flood(Box patch) {
        int[] open = new int[patch.volume()];
        int[] count = {0};
        forEachPatchCell(patch, i -> { if (g[i] == Block.AIR && abovePlan(i)) open[count[0]++] = i; });
        boolean changed = count[0] > 0;
        for (boolean down = true; changed; down = !down) {
            changed = false;
            for (int k = 0; k < count[0]; k++) {
                int i = open[down ? count[0] - 1 - k : k];
                if (g[i] == FALLING || !fed(i)) continue;
                byte b = newLiquid(i);
                if (b != g[i]) { g[i] = b; changed = true; }
            }
        }
    }

    /** Whether water above the cell, or beside it on a floor of its own, runs into it. */
    private boolean fed(int i) {
        if (g[i + dy] < 0) return true;
        for (int k = 0; k < 4; k++) {
            int t = i + side[k];
            byte b = g[t];
            if (b < 0 && (b & 0x0F) > 1 && (b == SOURCE || blocks(g[t - dy]))) return true;
        }
        return false;
    }

    private boolean abovePlan(int i) {
        long c = plans.column(ox + i % sx, oz + i % dy / sx);
        return Column.isWater(c) && oy + i / dy > Column.level(c);
    }

    private int sourceNeighbours(int i) {
        int count = 0;
        for (int k = 0; k < 4; k++) if (g[i + side[k]] == SOURCE) count++;
        return count;
    }

    /** {@code FlowingFluid.spreadToSides} and {@code getSpread}. */
    private void spreadToSides(int i, byte b) {
        if ((b & 0x0F) <= 1) return;
        int lowest = NO_SLOPE;
        for (int k = 0; k < 4; k++) {
            spread[k] = Block.AIR;
            int t = i + side[k];
            byte target = g[t];
            if (target == SOURCE || blocks(target)) continue;
            int distance = blocks(g[t - dy]) ? slopeDistance(t, 1, k ^ 2) : 0;
            if (distance < lowest) spread[0] = spread[1] = spread[2] = spread[3] = Block.AIR;
            if (distance <= lowest) {
                // Existing water competes for the shortest slope but is never overwritten.
                if (target >= 0) spread[k] = newLiquid(t);
                lowest = distance;
            }
        }
        // Vanilla walks an EnumMap: north, south, west, east.
        if (spread[0] != 0) spreadTo(i + side[0], spread[0]);
        if (spread[2] != 0) spreadTo(i + side[2], spread[2]);
        if (spread[3] != 0) spreadTo(i + side[3], spread[3]);
        if (spread[1] != 0) spreadTo(i + side[1], spread[1]);
    }

    /**
     * {@code FlowingFluid.getSlopeDistance}: steps to the nearest hole, walking through cells water can enter,
     * never straight back. Skipping a branch that cannot beat the best so far does not change the minimum.
     */
    private int slopeDistance(int pos, int pass, int from) {
        int lowest = NO_SLOPE;
        for (int k = 0; k < 4; k++) {
            if (k == from) continue;
            int t = pos + side[k];
            byte b = g[t];
            if (b == SOURCE || blocks(b)) continue;
            if (!blocks(g[t - dy])) return pass;
            if (pass < SLOPE_FIND_DISTANCE && pass + 1 < lowest) {
                int d = slopeDistance(t, pass + 1, k ^ 2);
                if (d < lowest) lowest = d;
            }
        }
        return lowest;
    }

    /** {@code FlowingFluid.spreadTo} onto a non-water cell. */
    private void spreadTo(int t, byte water) {
        if (dry) { record(t); return; }
        if ((flags[t] & IN_PATCH) == 0) { outsideSpreads++; return; }
        // A washed-away block is destroyed first, which is its own block update.
        if (g[t] != Block.AIR) set(t, Block.AIR);
        set(t, water);
    }

    // ---------------------------------------------------------------- block updates and scheduled ticks

    /**
     * {@code Level.setBlock} with neighbour updates: the new water schedules itself ({@code LiquidBlock.onPlace}),
     * then each water neighbour does ({@code LiquidBlock.neighborChanged}) in {@code NeighborUpdater.UPDATE_ORDER}:
     * west, east, down, up, north, south.
     */
    private void set(int i, byte b) {
        g[i] = b;
        if (b < 0) schedule(i);
        scheduleWater(i - 1);
        scheduleWater(i + 1);
        scheduleWater(i - dy);
        scheduleWater(i + dy);
        scheduleWater(i - dz);
        scheduleWater(i + dz);
    }

    private void scheduleWater(int i) { if (g[i] < 0) schedule(i); }

    /** A cell holds at most one pending tick; all water ticks share one delay, so run order is schedule order. */
    private void schedule(int i) {
        if (flags[i] != IN_PATCH) return;
        flags[i] = IN_PATCH | PENDING;
        next[nextCount++] = i;
    }

    private void record(int i) {
        if (foundCount == found.length) found = Arrays.copyOf(found, foundCount * 2);
        found[foundCount++] = i;
    }
}
