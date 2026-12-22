package dev.legendaryspy.riversandstreams.core.decor;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.BlockView;
import dev.legendaryspy.riversandstreams.core.world.Material;

/**
 * Riverside decoration for one chunk, after the carver: rocks in rapids,
 * bank plants, sugar cane at the waterline, lily pads on still water, seagrass on soft beds, and the odd fallen log.
 *
 * <p><b>Chunk order.</b> Every block it writes is inside the chunk, and every decision reads only the plan (pure),
 * the habitat (pure), a hash of the world seed and position, and blocks of this chunk, which at this point hold
 * terrain plus this chunk's own carve (the carver never writes outside its chunk). So a chunk decorates the same
 * whatever its neighbours have done. Logs fit inside the chunk whole.
 *
 * <p><b>Water stays a fixed point.</b> The carved water is stable, so an air cell beside it never receives water. What
 * decoration may change, and how each is kept out of reach of vanilla's fluid tick:
 * <ul>
 *   <li>Short grass, ferns and tall grass are washed away by water exactly like air, so they change nothing.</li>
 *   <li>Seagrass replaces a source with a waterlogged source: the same fluid. Only placed in source cells.</li>
 *   <li>A barrier (stone, log, sugar cane, lily pad) replacing air above dry ground matters only to flowing water
 *       nearby: vanilla's slope search walks through air and looks for holes below it. Calm sources never spread, so
 *       flowing water exists only around steps, within {@link #FLOW_REACH} of one (a fall lands one block out, the
 *       sheet over the lower pool spreads 7) and never above the step's upper level. A barrier is placed only where no
 *       flowing or falling water can be within {@link #SLOPE_REACH} of it at its height or one above: for columns of
 *       this chunk that is read from its carved blocks, which are final; beyond the chunk it comes from the plan's
 *       steps. The same rule keeps the carver's step patches, which read neighbour chunks, independent of whether this
 *       chunk was decorated yet: a barrier no flowing water can reach changes nothing in their simulation.</li>
 *   <li>A rock in the channel replaces sources: neighbouring sources stay sources, and a source blocks vanilla's
 *       slope search just like stone. It is placed only where every neighbour at its height is a source or solid (no
 *       flowing water fed by it), with water upstream, downstream and on at least one side in the plan (a gap remains
 *       beside it) and never next to another rock. A rock that pokes above the surface adds a barrier and follows the
 *       barrier rule.</li>
 *   <li>Nothing within {@link #STEP_CLEAR} blocks of a step, and no air is placed except over a plant left without
 *       support (water treats both the same).</li>
 * </ul>
 */
public final class Decorator {
    public record Stats(int rocks, int logs, int canes, int plants, int lilies, int seagrass, int blocks) {
        public static final Stats NONE = new Stats(0, 0, 0, 0, 0, 0, 0);

        public Stats plus(Stats o) {
            return new Stats(rocks + o.rocks, logs + o.logs, canes + o.canes, plants + o.plants,
                lilies + o.lilies, seagrass + o.seagrass, blocks + o.blocks);
        }
    }

    /** Receives every block decoration writes, in the order written. */
    @FunctionalInterface
    public interface Sink { void place(int x, int y, int z, int decor); }

    /** Bank decoration reaches this many face steps from the water. */
    private static final int REACH = 5;
    /** Nothing is placed within this Chebyshev distance of a step (where neighbouring water levels differ). */
    private static final int STEP_CLEAR = 2;
    /** Flowing water stays this close to a step column: a fall lands 1 out, then the sheet spreads 7, plus 1. */
    private static final int FLOW_REACH = 9;
    /** How far a flowing cell's spread looks sideways: the target plus vanilla's slope search of 4. */
    private static final int SLOPE_REACH = 5;
    /** Beyond this, no step's flowing water can see a barrier. */
    private static final int STEP_REACH = FLOW_REACH + SLOPE_REACH;
    private static final int M = STEP_REACH + 1, W = 16 + 2 * M;
    private static final byte FAR = Byte.MAX_VALUE;

    // Rocks in rapids: one candidate per 4 x 4 cell, in water at least this fast and at most 2 deep.
    private static final int RAPIDS = 100, ROCK_CELL = 4;
    private static final double ROCK_P = 0.15, ROCK_FAST_P = 0.35;
    // Plants by face steps from the water (index 1..5), sugar cane, lily pads, seagrass, logs.
    private static final double[] PLANT_P = {0, 0.62, 0.5, 0.34, 0.2, 0.1};
    private static final double CANE_P = 0.12, LILY_SWAMP = 0.09, LILY_WET = 0.012, SEAGRASS_SLOW = 0.09,
        SEAGRASS_FAST = 0.004, TALL_SEAGRASS = 0.35, LOG_P = 0.004;
    private static final int LILY_MAX_SPEED = 6;

    private static final int S_ROCK = 1, S_ROCK_X = 2, S_ROCK_Z = 3, S_STONE = 8, S_LOG = 9, S_LOG_LEN = 10, S_CANE = 11, S_CANE_H = 12, S_PLANT = 13, S_KIND = 14,
        S_LILY = 15, S_SEAGRASS = 16, S_TALL = 17, S_CLUMP = 18, S_WET = 77;

    private final BlockView world;
    private final PlanLookup plans;
    private final HabitatLookup habitats;
    private final long seed;

    private final long[] plan = new long[W * W];
    private final byte[] dist = new byte[W * W];
    /** Window index of the nearest water column (breadth first, ties by index), for columns within reach. */
    private final int[] nearest = new int[W * W];
    private final int[] queue = new int[W * W];
    private final int[] stepX = new int[W * W], stepZ = new int[W * W], stepUp = new int[W * W], stepLow = new int[W * W];
    private int steps;
    /** Per window column near the chunk: the highest upper level of steps within {@link #FLOW_REACH}, filled lazily. */
    private final int[] flowTop = new int[W * W];
    private boolean flowTopReady;
    /** Per chunk column: Chebyshev distance to the nearest step, and the highest upper level of steps in reach. */
    private final int[] stepDist = new int[256], stepTop = new int[256];
    private final boolean[] used = new boolean[256];
    private int x0, z0, wx0, wz0;
    private Sink sink;
    private int blocks;

    public Decorator(BlockView world, PlanLookup plans, HabitatLookup habitats, long seed) {
        this.world = world;
        this.plans = plans;
        this.habitats = habitats;
        this.seed = mix(seed ^ 0x5DEECE66DL);
    }

    public Stats decorateChunk(int chunkX, int chunkZ, Sink sink) {
        x0 = chunkX << 4;
        z0 = chunkZ << 4;
        wx0 = x0 - M;
        wz0 = z0 - M;
        if (!load()) return Stats.NONE;
        this.sink = sink;
        blocks = 0;
        Arrays.fill(used, false);
        distances();
        steps();
        flowTopReady = false;
        int rocks = rocks();
        int[] water = waterPlants();
        int logs = logs();
        int[] bank = bankPlants();
        wetRock();
        this.sink = null;
        return new Stats(rocks, logs, bank[0], bank[1], water[0], water[1], blocks);
    }

    // ---------------------------------------------------------------- plan window

    /** Reads the plan around the chunk; false when no planned water is within reach of it (nothing to do). */
    private boolean load() {
        int in = M - REACH - 1;
        boolean any = false;
        for (int j = in; j < W - in; j++)
            for (int i = in; i < W - in; i++) {
                long c = plans.column(wx0 + i, wz0 + j);
                plan[j * W + i] = c;
                any |= Column.isWater(c);
            }
        if (!any) return false;
        for (int j = 0; j < W; j++)
            for (int i = 0; i < W; i++)
                if (i < in || i >= W - in || j < in || j >= W - in) plan[j * W + i] = plans.column(wx0 + i, wz0 + j);
        return true;
    }

    /** Face-step distance to planned water, up to {@link #REACH}, and the nearest water column. */
    private void distances() {
        Arrays.fill(dist, FAR);
        int head = 0, tail = 0;
        for (int i = 0; i < W * W; i++)
            if (Column.isWater(plan[i])) { dist[i] = 0; nearest[i] = i; queue[tail++] = i; }
        while (head < tail) {
            int i = queue[head++];
            int d = dist[i] + 1;
            if (d > REACH) continue;
            int x = i % W, z = i / W;
            if (x + 1 < W) tail = visit(i + 1, i, d, tail);
            if (x > 0) tail = visit(i - 1, i, d, tail);
            if (z + 1 < W) tail = visit(i + W, i, d, tail);
            if (z > 0) tail = visit(i - W, i, d, tail);
        }
    }

    private int visit(int n, int from, int d, int tail) {
        if (dist[n] != FAR) return tail;
        dist[n] = (byte) d;
        nearest[n] = nearest[from];
        queue[tail++] = n;
        return tail;
    }

    /** Steps: water columns beside water at another level. Their reach decides where barriers may go. */
    private void steps() {
        int n = 0;
        for (int j = 1; j < W - 1; j++)
            for (int i = 1; i < W - 1; i++) {
                int k = j * W + i;
                long c = plan[k];
                if (!Column.isWater(c)) continue;
                int lv = Column.level(c), up = lv, low = lv;
                boolean step = false;
                for (int d = 0; d < 4; d++) {
                    long o = plan[k + DX[d] + DZ[d] * W];
                    if (!Column.isWater(o) || Column.level(o) == lv) continue;
                    step = true;
                    up = Math.max(up, Column.level(o));
                    low = Math.min(low, Column.level(o));
                }
                if (!step) continue;
                stepX[n] = i; stepZ[n] = j; stepUp[n] = up; stepLow[n] = low; n++;
            }
        steps = n;
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int i = lx + M, j = lz + M, best = Integer.MAX_VALUE, top = Integer.MIN_VALUE;
                for (int s = 0; s < n; s++) {
                    int d = Math.max(Math.abs(stepX[s] - i), Math.abs(stepZ[s] - j));
                    if (d > STEP_REACH) continue;
                    best = Math.min(best, d);
                    top = Math.max(top, stepUp[s]);
                }
                stepDist[lz * 16 + lx] = best;
                stepTop[lz * 16 + lx] = top;
            }
    }

    // ---------------------------------------------------------------- waterfalls

    /** Lowest drop that sprays its surroundings, and how many blocks the spray carries. */
    private static final int FALL = 3, SPRAY = 5;

    /** Ground the spray of a waterfall keeps wet: patches of stone and moss on every face around it, fewer further out. */
    private void wetRock() {
        for (int c = 0; c < 256; c++) {
            if (stepDist[c] > SPRAY) continue;
            int x = x0 + (c & 15), z = z0 + (c >> 4), low = Integer.MAX_VALUE, up = Integer.MIN_VALUE;
            double near = SPRAY;
            for (int s = 0; s < steps; s++) {
                double d = Math.hypot(stepX[s] - M - (c & 15), stepZ[s] - M - (c >> 4));
                if (stepUp[s] - stepLow[s] < FALL || d >= SPRAY) continue;
                near = Math.min(near, d);
                low = Math.min(low, stepLow[s]);
                up = Math.max(up, stepUp[s]);
            }
            if (near >= SPRAY) continue;
            Habitat h = habitats.at(x, up, z);
            if (h.is(Habitat.ARID)) continue;
            for (int y = low - 1; y <= up + 1; y++) {
                if (!Block.isSolid(world.get(x, y, z)) || !bare(x, y, z)) continue;
                double wet = 1 - near / SPRAY, patch = noise(x + 7 * y, z - 5 * y, 2.6, S_WET);
                if (patch > 0.25 + 0.6 * wet) continue;
                boolean top = !Block.isSolid(world.get(x, y + 1, z));
                double pick = rand(x, y, z, S_WET);
                boolean moss = !h.is(Habitat.COLD) && pick < 0.35 + 0.35 * wet;
                place(x, y, z, moss ? top && pick < 0.3 && !Block.isWater(world.get(x, y + 1, z)) ? Decor.MOSS : Decor.MOSSY_COBBLESTONE
                    : pick < 0.8 ? Decor.STONE : pick < 0.9 ? Decor.COBBLESTONE : Decor.ANDESITE);
            }
        }
    }

    /** Whether a block shows a face to air or water inside this chunk: the next one may not be carved yet. */
    private boolean bare(int x, int y, int z) {
        if (!Block.isSolid(world.get(x, y + 1, z))) return true;
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            if (nx >> 4 == x >> 4 && nz >> 4 == z >> 4 && !Block.isSolid(world.get(nx, y, nz))) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- in the water

    /** Single sunken rocks in fast, shallow channel water, at most one per 4 x 4 cell and never touching another. */
    private int rocks() {
        int count = 0;
        for (int gz = z0 / ROCK_CELL; gz < (z0 + 16) / ROCK_CELL; gz++)
            for (int gx = x0 / ROCK_CELL; gx < (x0 + 16) / ROCK_CELL; gx++) {
                // Offsets 0..2 in a 4-cell keep candidates of neighbouring cells at least one block apart.
                int x = gx * ROCK_CELL + (int) (rand(gx, 0, gz, S_ROCK_X) * 3);
                int z = gz * ROCK_CELL + (int) (rand(gx, 0, gz, S_ROCK_Z) * 3);
                int lx = x - x0, lz = z - z0, c = lz * 16 + lx;
                if (lx < 1 || lx > 14 || lz < 1 || lz > 14 || stepDist[c] <= STEP_CLEAR) continue;
                long col = at(x, z);
                if (Column.kind(col) != WaterPlan.CHANNEL || Column.speed(col) < RAPIDS) continue;
                int level = Column.level(col), bed = Column.bed(col);
                if (level - bed < 2 || level - bed > 3) continue;
                if (rand(x, 0, z, S_ROCK) >= ROCK_P + ROCK_FAST_P * intensity(idx(x, z))) continue;
                if (!openAround(x, z, col) || !calmAround(x, z, bed, level)) continue;
                Habitat h = habitats.at(x, level, z);
                int top = level - 1; // under the surface: single blocks standing out of the water look placed
                for (int y = bed + 1; y <= top; y++) place(x, y, z, stone(h, x, y, z, y == top, rand(x, 0, z, S_STONE)));
                used[c] = true;
                count++;
            }
        return count;
    }

    /**
     * Water at the same level upstream, downstream and on at least one side across the flow, so the channel stays
     * open beside the rock (rocks are never adjacent, so that side is water).
     */
    private boolean openAround(int x, int z, long col) {
        int level = Column.level(col);
        double a = Column.dir(col) * (Math.PI / 128);
        boolean alongX = Math.abs(Math.cos(a)) >= Math.abs(Math.sin(a));
        int ax = alongX ? 1 : 0, az = alongX ? 0 : 1;
        return sameWater(x + ax, z + az, level) && sameWater(x - ax, z - az, level)
            && (sameWater(x + az, z + ax, level) || sameWater(x - az, z - ax, level));
    }

    private boolean sameWater(int x, int z, int level) {
        long o = at(x, z);
        return Column.isWater(o) && Column.level(o) == level;
    }

    /** The column is source water from bed + 1 to the level, with sources or solids beside it and air above. */
    private boolean calmAround(int x, int z, int bed, int level) {
        for (int y = bed + 1; y <= level; y++) {
            if (!Block.isSource(world.get(x, y, z))) return false;
            for (int d = 0; d < 4; d++) {
                byte b = world.get(x + DX[d], y, z + DZ[d]);
                if (!Block.isSource(b) && !Block.holdsWater(b)) return false;
            }
        }
        return world.get(x, level + 1, z) == Block.AIR;
    }

    /** Lily pads on slow water and seagrass on soft beds. Returns {lily pads, seagrass}. */
    private int[] waterPlants() {
        int lilies = 0, grass = 0;
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz, c = lz * 16 + lx;
                long col = at(x, z);
                if (!Column.isWater(col) || used[c] || stepDist[c] <= STEP_CLEAR) continue;
                int level = Column.level(col), bed = Column.bed(col), speed = Column.speed(col);
                double ul = rand(x, 0, z, S_LILY), us = rand(x, 0, z, S_SEAGRASS);
                if (ul >= 2 * LILY_SWAMP && us >= 2 * SEAGRASS_SLOW) continue; // clump() is at most 2
                Habitat h = habitats.at(x, level, z);
                if (h.is(Habitat.COLD)) continue;
                if (speed <= LILY_MAX_SPEED) {
                    double p = (h.is(Habitat.SWAMP) ? LILY_SWAMP : h.is(Habitat.WET) ? LILY_WET : 0) * clump(x, z, 5);
                    if (ul < p && Block.isSource(world.get(x, level, z)) && world.get(x, level + 1, z) == Block.AIR
                        && barriersOk(x, z, x, z, level + 1, level + 1)) {
                        place(x, level + 1, z, Decor.LILY_PAD);
                        used[c] = true;
                        lilies++;
                    }
                }
                double s = speed / 255.0;
                double p = (SEAGRASS_FAST + (SEAGRASS_SLOW - SEAGRASS_FAST) * (1 - s) * (1 - s)) * clump(x, z, 6);
                if (us >= p || !softBed(Block.material(world.get(x, bed, z)))) continue;
                if (!Block.isSource(world.get(x, bed + 1, z))) continue;
                if (level - bed >= 2 && Block.isSource(world.get(x, bed + 2, z)) && rand(x, 1, z, S_TALL) < TALL_SEAGRASS) {
                    place(x, bed + 1, z, Decor.TALL_SEAGRASS);
                    place(x, bed + 2, z, Decor.TALL_SEAGRASS_TOP);
                } else place(x, bed + 1, z, Decor.SEAGRASS);
                used[c] = true;
                grass++;
            }
        return new int[]{lilies, grass};
    }

    private static boolean softBed(int m) {
        return m == Material.SAND || m == Material.RED_SAND || m == Material.GRAVEL || m == Material.CLAY
            || m == Material.MUD || m == Material.DIRT || m == Material.COARSE_DIRT || m == Material.GRASS || m == Material.PODZOL;
    }

    // ---------------------------------------------------------------- on the banks

    /**
     * How wild the water at a water column is, 0..1: mostly how steep the stream is (the drop of its surface within 6
     * blocks), partly its planned speed. Speed alone hardly tells a mountain stream from a lowland one.
     */
    private double intensity(int k) {
        double speed = clamp((Column.speed(plan[k]) / 255.0 - 0.25) / 0.55), steep = clamp((drop(k) - 1) / 5.0);
        return 0.3 * speed + 0.7 * steep;
    }

    /** Range of planned levels among water within 6 blocks of a water column: how steep the stream is there. */
    private int drop(int k) {
        int i = k % W, j = k / W, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int b = Math.max(0, j - 6); b <= Math.min(W - 1, j + 6); b++)
            for (int a = Math.max(0, i - 6); a <= Math.min(W - 1, i + 6); a++) {
                long c = plan[b * W + a];
                if (!Column.isWater(c)) continue;
                lo = Math.min(lo, Column.level(c));
                hi = Math.max(hi, Column.level(c));
            }
        return hi - lo;
    }

    /** Fallen logs, 3 to 6 long, lying along the bank on flat ground a few blocks from the water. */
    private int logs() {
        int count = 0;
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz, c = lz * 16 + lx, k = idx(x, z);
                double u = rand(x, 0, z, S_LOG);
                if (u >= LOG_P || dist[k] < 2 || dist[k] > 4 || used[c] || stepDist[c] <= STEP_CLEAR) continue;
                int level = Column.level(plan[nearest[k]]);
                Habitat h = habitats.at(x, level + 1, z);
                if (u >= LOG_P * h.trees()) continue;
                int g = ground(x, z, level - 1, level + 4);
                if (g == NO_GROUND) continue;
                boolean alongZ = bankAlongZ(k);
                int len = 3 + (int) (rand(x, 1, z, S_LOG_LEN) * 4), from = -(len / 2);
                if (log(x, z, g, from, len, alongZ, h)) count++;
            }
        return count;
    }

    /** True when the bank at a column runs north-south: the water lies east or west of it. */
    private boolean bankAlongZ(int k) {
        int gx = dist[k + 1] - dist[k - 1], gz = dist[k + W] - dist[k - W];
        if (gx != gz && Math.abs(gx) != Math.abs(gz)) return Math.abs(gx) > Math.abs(gz);
        double a = Column.dir(plan[nearest[k]]) * (Math.PI / 128);
        return Math.abs(Math.sin(a)) > Math.abs(Math.cos(a));
    }

    private boolean log(int cx, int cz, int g, int from, int len, boolean alongZ, Habitat h) {
        for (int s = from; s < from + len; s++) {
            int x = alongZ ? cx : cx + s, z = alongZ ? cz + s : cz;
            int lx = x - x0, lz = z - z0;
            if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return false;
            int c = lz * 16 + lx, k = idx(x, z);
            if (used[c] || dist[k] < 1 || stepDist[c] <= STEP_CLEAR) return false;
            int own = ground(x, z, g - 2, g + 2);
            boolean end = s == from || s == from + len - 1;
            if (own != g && (end || own != g - 1)) return false;
            byte b = world.get(x, g + 1, z);
            if (b != Block.AIR && b != Block.PLANT) return false;
        }
        int last = from + len - 1;
        if (!barriersOk(alongZ ? cx : cx + from, alongZ ? cz + from : cz, alongZ ? cx : cx + last, alongZ ? cz + last : cz, g + 1, g + 1))
            return false;
        int code = Decor.log(h.wood(), alongZ);
        for (int s = from; s < from + len; s++) {
            int x = alongZ ? cx : cx + s, z = alongZ ? cz + s : cz;
            place(x, g + 1, z, code);
            clearAbove(x, g + 1, z);
            used[(z - z0) * 16 + (x - x0)] = true;
        }
        return true;
    }

    /** Sugar cane at the waterline in warm places, grass and ferns thinning out away from the water. {canes, plants} */
    private int[] bankPlants() {
        int canes = 0, plants = 0;
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int x = x0 + lx, z = z0 + lz, c = lz * 16 + lx, k = idx(x, z), d = dist[k];
                if (d < 1 || d > REACH || used[c] || stepDist[c] <= STEP_CLEAR) continue;
                double uc = rand(x, 0, z, S_CANE), up = rand(x, 0, z, S_PLANT);
                if (uc >= 2 * CANE_P && up >= 2 * PLANT_P[d]) continue; // clump() is at most 2
                int level = Column.level(plan[nearest[k]]);
                int g = ground(x, z, level - 1, level + 2 + d);
                if (g == NO_GROUND) continue;
                Habitat h = habitats.at(x, g + 1, z);
                int m = Block.material(world.get(x, g, z));
                if (d == 1 && g == level && h.is(Habitat.WARM) && uc < CANE_P * clump(x, z, 4)
                    && (Material.isSoil(m) || m == Material.MUD || m == Material.SAND || m == Material.RED_SAND)
                    && waterBeside(x, g, z)) {
                    double hv = rand(x, 1, z, S_CANE_H);
                    int height = 1 + (hv < 0.75 ? 1 : 0) + (hv < 0.3 ? 1 : 0);
                    if (cane(x, g, z, c, height)) {
                        canes++;
                        continue;
                    }
                }
                if (h.is(Habitat.ARID) || !(Material.isSoil(m) || m == Material.MUD)) continue;
                double p = PLANT_P[d] * (h.is(Habitat.COLD) ? 0.35 : 1) * clump(x, z, 7);
                if (up >= p || world.get(x, g + 1, z) != Block.AIR) continue;
                double kind = rand(x, 1, z, S_KIND), tall = d <= 2 ? 0.35 : 0.2;
                boolean roomForTwo = world.get(x, g + 2, z) == Block.AIR;
                int code;
                if (h.is(Habitat.FERNY)) code = kind < 0.15 && roomForTwo ? Decor.LARGE_FERN : kind < 0.5 ? Decor.FERN
                    : kind < 0.5 + tall / 2 && roomForTwo ? Decor.TALL_GRASS : Decor.SHORT_GRASS;
                else code = kind < tall && roomForTwo ? Decor.TALL_GRASS : kind < tall + 0.08 ? Decor.FERN : Decor.SHORT_GRASS;
                place(x, g + 1, z, code);
                if (code == Decor.TALL_GRASS) place(x, g + 2, z, Decor.TALL_GRASS_TOP);
                if (code == Decor.LARGE_FERN) place(x, g + 2, z, Decor.LARGE_FERN_TOP);
                used[c] = true;
                plants++;
            }
        return new int[]{canes, plants};
    }

    private boolean cane(int x, int g, int z, int c, int height) {
        for (int y = g + 1; y <= g + height; y++) if (world.get(x, y, z) != Block.AIR) return false;
        if (!barriersOk(x, z, x, z, g + 1, g + height)) return false;
        for (int y = g + 1; y <= g + height; y++) place(x, y, z, Decor.SUGAR_CANE);
        used[c] = true;
        return true;
    }

    /** Water beside the block at (x, y, z): this chunk's blocks, or the plan beyond its edge. */
    private boolean waterBeside(int x, int y, int z) {
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            if (nx >= x0 && nx < x0 + 16 && nz >= z0 && nz < z0 + 16) {
                if (Block.isWater(world.get(nx, y, nz))) return true;
            } else {
                long o = at(nx, nz);
                if (Column.isWater(o) && Column.bed(o) < y && Column.level(o) >= y) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- helpers

    private static final int NO_GROUND = Integer.MIN_VALUE;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    /**
     * The ground in a column of this chunk: the highest solid block in [lo, hi], ignoring plants and logs, or
     * {@link #NO_GROUND} when there is none, when water lies on it, or when solid ground continues above hi (a cliff).
     */
    private int ground(int x, int z, int lo, int hi) {
        if (Block.isSolid(world.get(x, hi + 1, z))) return NO_GROUND;
        for (int y = hi; y >= Math.max(lo, world.minY()); y--) {
            byte b = world.get(x, y, z);
            if (Block.isSolid(b)) return y;
            if (Block.isWater(b) || b == Block.LAVA) return NO_GROUND;
        }
        return NO_GROUND;
    }

    /**
     * Barriers (blocks that keep water out) in columns [xa, xb] x [za, zb] of this chunk at heights [ylo, yhi] are out
     * of reach of flowing water: by the plan, or failing that by this chunk's blocks (see the class notes).
     */
    private boolean barriersOk(int xa, int za, int xb, int zb, int ylo, int yhi) {
        boolean plan = true;
        for (int z = za; z <= zb && plan; z++)
            for (int x = xa; x <= xb && plan; x++) plan = ylo > stepTop[(z - z0) * 16 + (x - x0)];
        if (plan) return true;
        if (!flowTopReady) fillFlowTop();
        for (int z = za - SLOPE_REACH; z <= zb + SLOPE_REACH; z++)
            for (int x = xa - SLOPE_REACH; x <= xb + SLOPE_REACH; x++) {
                if (x < x0 || x >= x0 + 16 || z < z0 || z >= z0 + 16) {
                    if (flowTop[idx(x, z)] >= ylo) return false; // a neighbour chunk: only the plan is final there
                    continue;
                }
                for (int y = ylo; y <= yhi + 1; y++) {
                    byte b = world.get(x, y, z);
                    if (Block.isWater(b) && !Block.isSource(b)) return false;
                }
            }
        return true;
    }

    private void fillFlowTop() {
        int lo = M - SLOPE_REACH, hi = M + 15 + SLOPE_REACH;
        for (int j = lo; j <= hi; j++)
            for (int i = lo; i <= hi; i++) {
                int top = Integer.MIN_VALUE;
                for (int s = 0; s < steps; s++)
                    if (Math.max(Math.abs(stepX[s] - i), Math.abs(stepZ[s] - j)) <= FLOW_REACH) top = Math.max(top, stepUp[s]);
                flowTop[j * W + i] = top;
            }
        flowTopReady = true;
    }

    /** Clears a plant left standing on a block decoration just covered (a tall plant's upper half). */
    private void clearAbove(int x, int y, int z) {
        for (int k = 1; k <= 2 && world.get(x, y + k, z) == Block.PLANT; k++) place(x, y + k, z, Decor.CLEAR);
    }

    /** Rock stone from the habitat: mossy where it is wet, plain stone and andesite elsewhere. */
    private int stone(Habitat h, int x, int y, int z, boolean top, double pick) {
        double u = rand(x, y, z, S_STONE);
        boolean mossy = h.is(Habitat.WET) && !h.is(Habitat.ARID) && !h.is(Habitat.COLD);
        if (mossy) {
            int primary = pick < 0.55 ? Decor.MOSSY_COBBLESTONE : pick < 0.8 ? Decor.COBBLESTONE : Decor.STONE;
            return u < (top ? 0.5 : 0.25) ? Decor.MOSSY_COBBLESTONE : primary;
        }
        int primary = pick < 0.5 ? Decor.STONE : pick < 0.85 ? Decor.ANDESITE : Decor.COBBLESTONE;
        return u < 0.25 ? (pick < 0.5 ? Decor.ANDESITE : Decor.STONE) : primary;
    }

    private void place(int x, int y, int z, int code) {
        sink.place(x, y, z, code);
        blocks++;
    }

    private long at(int x, int z) { return plan[idx(x, z)]; }
    private int idx(int x, int z) { return (z - wz0) * W + (x - wx0); }

    /** Patches: smooth noise mapped so about a third of the ground gets none and the mean stays near 1. */
    private double clump(int x, int z, double scale) {
        double n = noise(x, z, scale, S_CLUMP);
        double t = clamp((n - 0.3) / 0.4);
        return 2 * t * t * (3 - 2 * t);
    }

    private static double clamp(double v) { return Math.clamp(v, 0, 1); }

    /** Uniform [0, 1) from the world seed, a position and a salt. */
    private double rand(int x, int y, int z, int salt) {
        long h = mix(seed + salt * 0x9E3779B97F4A7C15L + x * 0xC2B2AE3D27D4EB4FL);
        h = mix(h + z * 0x165667B19E3779F9L + y * 0x27D4EB2F165667C5L);
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Smooth value noise in [0, 1) with the given feature size in blocks. */
    private double noise(int x, int z, double scale, int salt) {
        double fx = x / scale, fz = z / scale;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double a = rand(ix, 0, iz, salt), b = rand(ix + 1, 0, iz, salt), c = rand(ix, 0, iz + 1, salt), d = rand(ix + 1, 0, iz + 1, salt);
        return a + (b - a) * tx + (c - a) * tz + (a - b - c + d) * tx * tz;
    }

    private static long mix(long h) {
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        return h ^ h >>> 33;
    }
}
