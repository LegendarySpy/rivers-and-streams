package dev.legendaryspy.riversandstreams.core.carve;

import java.util.HashMap;
import java.util.Map;
import dev.legendaryspy.riversandstreams.core.fluid.Box;
import dev.legendaryspy.riversandstreams.core.fluid.SimResult;
import dev.legendaryspy.riversandstreams.core.fluid.WaterSim;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.PlanLookup;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.BlockView;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Writes the plan into one chunk. Every block the carver writes lies inside the chunk, and every decision is
 * a function of the plan and of terrain blocks, so chunks can be carved in any order with identical results (I7):
 *
 * <ul>
 *   <li>Base carve, per own column: clear above W in channels, water from the bed up to W on the sediment the
 *       current leaves ({@link Sediment}), bank cuts that keep the column's own top block, bars along the shore.</li>
 *   <li>Seals, per own block: an air or plant block beside a planned source (4 horizontal) or under a bed is sealed.
 *       Where the ground behind a seal is hollow, a sloped ledge fills in under the overhang ({@link Buttress}).
 *       These are the only solid blocks the carver adds (I6, I8).</li>
 *   <li>Steps and falls: vanilla's steady state from {@link WaterSim} on a patch built from the virtual base carve
 *       of the 3 x 3 chunk area, so the result does not depend on whether neighbours were carved yet (I5, I7).</li>
 * </ul>
 */
public final class Carver {
    public record Stats(int water, int cleared, int seals, int bankCuts, int patches, int simChanged, boolean converged) {}

    /** Called for every seal written, so V8 can tell seals from built-up blocks. */
    public interface SealSink { void seal(int x, int y, int z); }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Offsets of the columns within three blocks and their distance in blocks, nearest first. */
    private static final int[][] NEAR = {
        {-1, 0, 1}, {0, -1, 1}, {0, 1, 1}, {1, 0, 1}, {-1, -1, 2}, {-1, 1, 2}, {1, -1, 2}, {1, 1, 2},
        {-2, 0, 2}, {0, -2, 2}, {0, 2, 2}, {2, 0, 2}, {-2, -1, 3}, {-2, 1, 3}, {-1, -2, 3}, {-1, 2, 3},
        {1, -2, 3}, {1, 2, 3}, {2, -1, 3}, {2, 1, 3}, {-2, -2, 3}, {-2, 2, 3}, {2, -2, 3}, {2, 2, 3},
        {-3, 0, 3}, {0, -3, 3}, {0, 3, 3}, {3, 0, 3}, {-3, -1, 3}, {-3, 1, 3}, {-1, -3, 3}, {-1, 3, 3},
        {1, -3, 3}, {1, 3, 3}, {3, -1, 3}, {3, 1, 3}};
    /** How far below a bank's surface caves are filled, so the cut never opens one. */
    private static final int BANK_FILL = 6;
    private static final int PATCH_MARGIN = 15, MAX_SIM_STEPS = 400;

    private final BlockView world;
    private final PlanLookup plans;
    private final WaterSim sim;
    /** Corner of the 3 by 3 chunks that may be read while carving one. */
    private int reachX, reachZ;
    private final Map<Long, Buttress> buttresses = new HashMap<>();

    public Carver(BlockView world, PlanLookup plans) { this.world = world; this.plans = plans; this.sim = new WaterSim(plans); }

    private Buttress buttress(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        return buttresses.computeIfAbsent((long) cx << 32 | cz & 0xFFFFFFFFL, k -> Buttress.of(plans, cx << 4, cz << 4));
    }

    public Stats carveChunk(int chunkX, int chunkZ, SealSink seals) {
        int x0 = chunkX << 4, z0 = chunkZ << 4;
        reachX = x0 - 16;
        reachZ = z0 - 16;
        int water = 0, cleared = 0, sealed = 0, banks = 0;
        Site site = new Site();
        // Pass 1: base carve, column by column. Each column's result depends only on its own raw blocks and plan,
        // and on neighbouring water that no carve changes.
        for (int z = z0; z < z0 + 16; z++)
            for (int x = x0; x < x0 + 16; x++) {
                if (!site.load(x, z)) continue;
                for (int y = site.lo; y <= site.hi; y++) {
                    byte raw = world.get(x, y, z);
                    byte out = base(site, y, raw);
                    if (out != raw) {
                        world.set(x, y, z, out);
                        if (Block.isSource(out)) water++;
                        else if (out == Block.AIR) cleared++;
                        if (isSealWrite(raw, out) && seals != null) { seals.seal(x, y, z); sealed++; }
                    }
                }
                if (Column.kind(site.col) == WaterPlan.BANK) banks++;
            }
        // Pass 2: steady state around steps and falls touching this chunk.
        int patches = 0, simChanged = 0;
        boolean converged = true;
        Box box = stepBox(x0, z0);
        if (box != null) {
            VoxelVolume patch = virtualPatch(box);
            SimResult r = sim.simulate(patch, box, MAX_SIM_STEPS);
            patches++;
            converged = r.converged();
            boolean[] ours = connected(patch, box);
            for (int y = box.y0(); y < box.y1(); y++)
                for (int z = z0; z < z0 + 16; z++)
                    for (int x = x0; x < x0 + 16; x++) {
                        if (!box.contains(x, y, z)) continue;
                        byte b = patch.get(x, y, z);
                        if (Block.isWater(b) && !ours[cell(box, x, y, z)]) continue; // vanilla's own unsettled cave water
                        if (b != world.get(x, y, z)) { world.set(x, y, z, b); simChanged++; }
                    }
        }
        return new Stats(water, cleared, sealed, banks, patches, simChanged, converged);
    }

    /**
     * Cuts the ground along the edges of the neighbours that are not carved yet, so a tree this chunk grows over the
     * border stands on the ground that will be there and loses nothing later. Only lowers the ground, top block and all,
     * and fills the caves right under a bank: a bare lid over one is lost to data packs that wear cliffs down, and the
     * cave with it lies open. Their own carve does the rest and comes out the same either way.
     */
    public void carveEdges(int chunkX, int chunkZ, java.util.function.BiPredicate<Integer, Integer> uncarved, SealSink seals) {
        int x0 = chunkX << 4, z0 = chunkZ << 4;
        reachX = x0 - 16;
        reachZ = z0 - 16;
        Site site = new Site();
        for (int cz = -1; cz <= 1; cz++)
            for (int cx = -1; cx <= 1; cx++) {
                if (cx == 0 && cz == 0 || !uncarved.test(chunkX + cx, chunkZ + cz)) continue;
                for (int z = Math.max(z0 - EDGE, z0 + 16 * cz); z < Math.min(z0 + 16 + EDGE, z0 + 16 * cz + 16); z++)
                    for (int x = Math.max(x0 - EDGE, x0 + 16 * cx); x < Math.min(x0 + 16 + EDGE, x0 + 16 * cx + 16); x++) {
                        long c = plans.column(x, z);
                        if (Column.kind(c) != WaterPlan.BANK && !Column.isWater(c) || !site.load(x, z)) continue;
                        int level = Column.level(c);
                        byte at = world.get(x, level, z);
                        if (!site.uncut || Block.isWater(at) || Column.isShallow(c) && !Block.isSolid(at)) continue;
                        boolean kept = false; // ground that holds back a flooded cave, left to the full carve
                        for (int y = level + 1; y <= site.hi && !kept; y++) kept = Block.isSolid(base(site, y, world.get(x, y, z)));
                        if (kept) continue;
                        for (int y = level + 1; y <= site.hi; y++) {
                            byte raw = world.get(x, y, z), out = base(site, y, raw);
                            if (out != raw) world.set(x, y, z, out);
                        }
                        for (int y = Math.max(level - BANK_FILL, site.lo); Column.kind(c) == WaterPlan.BANK && y < level; y++) {
                            byte raw = world.get(x, y, z), out = base(site, y, raw);
                            if (!isSealWrite(raw, out)) continue;
                            world.set(x, y, z, out);
                            if (seals != null) seals.seal(x, y, z);
                        }
                        world.set(x, level, z, Block.solid(site.surface));
                        if (seals != null && !Block.isSolid(at)) seals.seal(x, level, z);
                    }
            }
    }

    /** How far trees reach into the next chunk. */
    private static final int EDGE = 10;

    /**
     * One column's plan, its four neighbours' plans and its terrain top, read once, plus the y range [lo, hi] outside
     * which {@link #base} leaves every block as it is: below the lowest bed or neighbouring water, and above the
     * highest non-air block or the column's own water.
     */
    private final class Site {
        /** Whether the ground here still has to be cut; if not, anything above it grew on the finished ground. */
        boolean uncut;
        /** Whether a plant grew on the ground {@link #carveEdges} left where there will be water. */
        boolean sprout;
        long col, east, west, south, north;
        int x, z, top, surface, lo, hi;
        /** Highest solid block that is not a seal beside planned water. */
        int roof;
        /** Heights to fill where the ground is hollow, always under a roof of real ground. */
        int fillLo, fillHi;
        Buttress rock;
        /** Shore material for a dry column's top beside water, or 0. */
        int shore;
        /** Whether the block under the bed can carry loose sediment. */
        boolean firm;

        /** False when nothing in the column can change (dry, with no water beside it). */
        boolean load(int x, int z) {
            this.x = x;
            this.z = z;
            col = plans.column(x, z);
            east = plans.column(x + 1, z); west = plans.column(x - 1, z);
            south = plans.column(x, z + 1); north = plans.column(x, z - 1);
            int kind = Column.kind(col);
            int sealLo = Math.min(Math.min(bedAbove(east), bedAbove(west)), Math.min(bedAbove(south), bedAbove(north)));
            int sealHi = Math.max(Math.max(wet(east), wet(west)), Math.max(wet(south), wet(north)));
            rock = buttress(x, z);
            fillLo = rock.lo(x, z);
            fillHi = rock.hi(x, z);
            if (kind != WaterPlan.BANK && !Column.isWater(col) && sealLo > sealHi && fillLo > fillHi && shoreWater() == 0) return false;
            int topAny = world.minY() - 1;
            top = world.minY() - 1;
            for (int y = world.maxY() - 1; y >= world.minY(); y--) {
                byte b = world.get(x, y, z);
                if (topAny < world.minY() && b != Block.AIR) topAny = y;
                if (Block.isSolid(b)) { top = y; break; }
            }
            surface = top >= world.minY() ? surfaceMaterial(Block.material(world.get(x, top, z))) : Material.STONE;
            uncut = (kind == WaterPlan.BANK || Column.isWater(col)) && top > Column.level(col);
            sprout = Column.isWater(col) && world.get(x, Column.top(col) + 1, z) == Block.PLANT;
            if (uncut) top = Column.level(col); // from here on as if already cut, see carveEdges
            shore = 0;
            if (!Column.isWater(col)) {
                long near = shoreWater();
                if (near != 0) shore = Sediment.shore(surface, Column.speed(near), ring, x, z);
            }
            // A block beside planned water may be a seal from an earlier pass, so it never counts as a roof.
            roof = top;
            while (roof >= world.minY() && (besideSource(roof) || !Block.isSolid(world.get(x, roof, z)) && !(uncut && roof == top))) roof--;
            fillHi = Math.min(fillHi, roof - 1);
            firm = Column.isWater(col) && (top < Column.bed(col) || Block.isSolid(world.get(x, Column.bed(col) - 1, z)));
            lo = Math.min(sealLo, fillLo);
            hi = Math.max(sealHi, fillHi);
            if (Column.isWater(col)) { lo = Math.min(lo, Math.min(Column.bed(col), top + 1)); hi = Math.max(hi, Math.max(topAny, Column.top(col))); }
            else if (kind == WaterPlan.BANK) { lo = Math.min(lo, Column.level(col) - BANK_FILL); hi = Math.max(hi, topAny); }
            if (shore != 0) { lo = Math.min(lo, shoreTop()); hi = Math.max(hi, shoreTop()); }
            lo = Math.max(lo, world.minY());
            hi = Math.min(hi, world.maxY() - 1);
            return true;
        }

        /** Blocks to the nearest planned water, 1 to 3; set by {@link #shoreWater}. */
        int ring;

        /** The planned water this dry column is a shore of, or 0. */
        long shoreWater() {
            for (int[] d : NEAR) {
                long c = plans.column(x + d[0], z + d[1]);
                if (Column.isWater(c)) { ring = d[2]; return c; }
            }
            return 0;
        }

        /** Height of the column's top block after the bank cut. */
        int shoreTop() { return Column.kind(col) == WaterPlan.BANK ? Math.min(top, Column.level(col)) : top; }

        boolean besideSource(int y) {
            boolean open = !Column.isWater(col) && Block.isSource(world.get(x, y - 1, z)); // running water pours onto a natural pool
            return heldAt(east, y, open) || heldAt(west, y, open) || heldAt(south, y, open) || heldAt(north, y, open);
        }

        private boolean heldAt(long c, int y, boolean open) { return sourceAt(c, y) && !(open && Column.isShallow(c));
        }
    }

    /** The block the base carve leaves at height y of the site given the raw block there; pure in its arguments. */
    private byte base(Site c, int y, byte raw) {
        long col = c.col;
        int kind = Column.kind(col);
        byte terrain = Block.isNonTerrain(raw) ? Block.AIR : raw;
        // A tree of the next chunk, over ground {@link #carveEdges} had already cut for it.
        if (terrain != raw && !c.uncut && (kind == WaterPlan.BANK || Column.isWater(col)) && y > Column.top(col) && !(c.sprout && y <= Column.top(col) + 2)) return raw;
        if (Column.isWater(col)) {
            int level = Column.level(col), bed = Column.bed(col);
            if (y > level) return Block.AIR;
            if (y > bed) return Block.SOURCE;
            if (y == bed) {
                if (!Block.holdsWater(terrain)) return Block.solid(sealMaterial(y, c.top, c.surface));
                return Block.solid(c.firm ? Sediment.bed(c.surface, Column.speed(col), level - bed, c.x, c.z) : sealMaterial(y, c.top, c.surface));
            }
            if (y > c.top) return Block.solid(sealMaterial(y, c.top, c.surface)); // a floor laid over a hole
            // Below the bed: a deeper neighbour's water may sit beside this block.
            if (!Block.holdsWater(terrain) && !Block.isWater(terrain) && c.besideSource(y))
                return Block.solid(sealMaterial(y, c.top, c.surface));
            return raw;
        }
        // The cut closes a cave it opens, so the bank has no holes.
        boolean closed = kind == WaterPlan.BANK && y == Column.level(col) && c.uncut && !Block.isWater(terrain);
        if (c.shore != 0 && y == c.shoreTop() && (closed || Block.isSolid(terrain)) && shoreLow(c, y)) return Block.solid(c.shore);
        if (closed) return Block.solid(c.surface);
        if (kind == WaterPlan.BANK) {
            int level = Column.level(col);
            if (y > level) return Block.isSource(terrain) || Block.isSolid(terrain) && holdsBack(c, y) ? terrain : Block.AIR;
            if (y >= level - BANK_FILL && y < c.roof && !Block.holdsWater(terrain) && !Block.isWater(terrain))
                return Block.solid(sealMaterial(y, c.top, c.surface));
        }
        // Dry block: seal it if a planned source sits beside it at this height, or fill the hollow behind such a seal.
        if (!Block.holdsWater(terrain) && !Block.isWater(terrain)
            && (y <= c.fillHi && c.rock.fills(c.x, y, c.z) || c.besideSource(y)))
            return Block.solid(sealMaterial(y, c.top, c.surface));
        return raw;
    }

    /** Whether a cut here would open the side or floor of water that is not ours, such as a flooded cave. */
    private boolean holdsBack(Site c, int y) {
        return keptSource(c.x, y + 1, c.z, c.col) || keptSource(c.x + 1, y, c.z, c.east) || keptSource(c.x - 1, y, c.z, c.west)
            || keptSource(c.x, y, c.z + 1, c.south) || keptSource(c.x, y, c.z - 1, c.north);
    }

    private boolean keptSource(int x, int y, int z, long col) {
        return !Column.isWater(col) && x >= reachX && x < reachX + 48 && z >= reachZ && z < reachZ + 48 && Block.isSource(world.get(x, y, z));
    }

    /** Bars lie at the water's edge, not up on a bank, and never as loose blocks over a hollow. */
    private boolean shoreLow(Site c, int y) {
        return y <= Column.top(c.shoreWater()) && Block.isSolid(world.get(c.x, y - 1, c.z));
    }

    private static boolean isSealWrite(byte raw, byte out) {
        return Block.isSolid(out) && !Block.isSolid(raw);
    }

    private static boolean sourceAt(long col, int y) {
        return Column.isWater(col) && y > Column.bed(col) && y <= Column.top(col);
    }

    /** Material a cut bank is re-skinned with, from the column's top block. */
    private static int surfaceMaterial(int top) {
        if (top == Material.DIRT || top == Material.GRASS || top == Material.PODZOL || top == Material.MYCELIUM
            || top == Material.COARSE_DIRT || top == Material.MOSS || top == Material.MUD) return top;
        if (Material.isSandy(top) || top == Material.GRAVEL || top == Material.TERRACOTTA || top == Material.SNOW
            || top == Material.CLAY) return top;
        if (top == Material.POWDER_SNOW) return Material.SNOW; // water washes powder snow away
        return top == 0 ? Material.STONE : top;
    }

    /** Seals look like natural bank: soil near the surface, stone deeper; never a gravity block. */
    private static int sealMaterial(int y, int top, int surface) {
        if (y >= top - 3) {
            if (surface == Material.SAND || surface == Material.SANDSTONE) return Material.SANDSTONE;
            if (surface == Material.RED_SAND || surface == Material.RED_SANDSTONE) return Material.RED_SANDSTONE;
            if (surface == Material.GRASS || surface == Material.PODZOL || surface == Material.MYCELIUM
                || surface == Material.MOSS || surface == Material.MUD || surface == Material.COARSE_DIRT) return Material.DIRT;
            if (surface == Material.GRAVEL) return Material.STONE;
            if (surface == Material.SNOW || surface == Material.POWDER_SNOW) return Material.DIRT;
            return surface == Material.ICE || surface == Material.PACKED_ICE ? Material.STONE : surface;
        }
        return Material.STONE;
    }

    // ---------------------------------------------------------------- steps

    /** How far running water spreads over level ground, so how far a fall in the next chunk reaches into this one. */
    private static final int RUN = 7;

    /** Box around the water columns that border water at another level, in this chunk or in reach of it, or null. */
    private Box stepBox(int x0, int z0) {
        int bx0 = Integer.MAX_VALUE, bz0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE, bz1 = Integer.MIN_VALUE;
        int ylo = Integer.MAX_VALUE, yhi = Integer.MIN_VALUE;
        for (int z = z0 - RUN; z < z0 + 16 + RUN; z++)
            for (int x = x0 - RUN; x < x0 + 16 + RUN; x++) {
                long c = plans.column(x, z);
                if (!Column.isWater(c)) continue;
                int lv = Column.level(c);
                int hi = Math.max(Math.max(lvl(plans.column(x + 1, z)), lvl(plans.column(x - 1, z))),
                    Math.max(lvl(plans.column(x, z + 1)), lvl(plans.column(x, z - 1))));
                int lo = Math.min(Math.min(lvlLow(plans.column(x + 1, z)), lvlLow(plans.column(x - 1, z))),
                    Math.min(lvlLow(plans.column(x, z + 1)), lvlLow(plans.column(x, z - 1))));
                if (hi <= lv && lo >= lv && !Column.isShallow(c) && !besideShallow(x, z) && !belowPool(x, z, lv)) continue;
                bx0 = Math.min(bx0, x); bx1 = Math.max(bx1, x); bz0 = Math.min(bz0, z); bz1 = Math.max(bz1, z);
                ylo = Math.min(ylo, Math.min(lv, lo)); yhi = Math.max(yhi, Math.max(Column.top(c), hi));
            }
        if (bx0 == Integer.MAX_VALUE) return null;
        int cx0 = x0 - 16, cz0 = z0 - 16, cx1 = x0 + 32, cz1 = z0 + 32;
        // The water running in here may come from a higher fall in the next chunk.
        for (int z = Math.max(cz0, bz0 - PATCH_MARGIN); z < Math.min(cz1, bz1 + PATCH_MARGIN + 1); z++)
            for (int x = Math.max(cx0, bx0 - PATCH_MARGIN); x < Math.min(cx1, bx1 + PATCH_MARGIN + 1); x++) yhi = Math.max(yhi, wet(plans.column(x, z)));
        return new Box(Math.max(cx0 + 1, bx0 - PATCH_MARGIN), Math.max(world.minY() + 1, ylo - 1),
            Math.max(cz0 + 1, bz0 - PATCH_MARGIN), Math.min(cx1 - 1, bx1 + PATCH_MARGIN + 1),
            Math.min(world.maxY() - 1, yhi + 2), Math.min(cz1 - 1, bz1 + PATCH_MARGIN + 1));
    }

    private static int cell(Box b, int x, int y, int z) {
        return ((y - b.y0()) * (b.z1() - b.z0()) + z - b.z0()) * (b.x1() - b.x0()) + x - b.x0();
    }

    /** Water cells of the box joined to planned water through other water, but not through a pool that was there before. */
    private boolean[] connected(VoxelVolume patch, Box b) {
        int sx = b.x1() - b.x0(), sz = b.z1() - b.z0(), n = sx * sz * (b.y1() - b.y0());
        boolean[] seen = new boolean[n];
        int[] queue = new int[n];
        int tail = 0;
        for (int z = b.z0(); z < b.z1(); z++)
            for (int x = b.x0(); x < b.x1(); x++) {
                long c = plans.column(x, z);
                if (!Column.isWater(c)) continue;
                for (int y = Math.max(b.y0(), Column.bed(c) + 1); y < b.y1(); y++)
                    if (Block.isWater(patch.get(x, y, z))) { int i = cell(b, x, y, z); seen[i] = true; queue[tail++] = i; }
            }
        for (int head = 0; head < tail; head++) {
            int i = queue[head], x = b.x0() + i % sx, z = b.z0() + i / sx % sz, y = b.y0() + i / (sx * sz);
            for (int[] d : FACES) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                if (!b.contains(nx, ny, nz)) continue;
                int j = cell(b, nx, ny, nz);
                if (seen[j] || !Block.isWater(patch.get(nx, ny, nz)) || keptSource(nx, ny, nz, plans.column(nx, nz))) continue;
                seen[j] = true;
                queue[tail++] = j;
            }
        }
        return seen;
    }

    private static int lvl(long c) { return Column.isWater(c) ? Column.level(c) : Integer.MIN_VALUE; }
    private boolean besideShallow(int x, int z) {
        return Column.isShallow(plans.column(x + 1, z)) || Column.isShallow(plans.column(x - 1, z))
            || Column.isShallow(plans.column(x, z + 1)) || Column.isShallow(plans.column(x, z - 1));
    }

    /** Whether the channel here cuts into the side of a natural pool standing above it, which then runs in. */
    private boolean belowPool(int x, int z, int level) {
        return keptSource(x + 1, level + 1, z, plans.column(x + 1, z)) || keptSource(x - 1, level + 1, z, plans.column(x - 1, z))
            || keptSource(x, level + 1, z + 1, plans.column(x, z + 1)) || keptSource(x, level + 1, z - 1, plans.column(x, z - 1));
    }

    private static int wet(long c) { return Column.isWater(c) ? Column.top(c) : Integer.MIN_VALUE; }
    private static int lvlLow(long c) { return Column.isWater(c) ? Column.level(c) : Integer.MAX_VALUE; }
    private static int bedAbove(long c) { return Column.isWater(c) ? Column.bed(c) + 1 : Integer.MAX_VALUE; }

    /** The patch plus a one-block frame, as the base carve would leave it, regardless of what neighbours ran. */
    private VoxelVolume virtualPatch(Box box) {
        int x0 = box.x0() - 1, z0 = box.z0() - 1, y0 = box.y0() - 1;
        int sx = box.x1() - box.x0() + 2, sz = box.z1() - box.z0() + 2, sy = box.y1() - box.y0() + 2;
        VoxelVolume v = new VoxelVolume(x0, z0, sx, sz, y0, sy, Block.solid(Material.STONE));
        Site site = new Site();
        for (int z = z0; z < z0 + sz; z++)
            for (int x = x0; x < x0 + sx; x++) {
                boolean active = site.load(x, z);
                for (int y = y0; y < y0 + sy; y++) {
                    byte raw = world.get(x, y, z);
                    // Water a neighbour's simulation already wrote above its level is ours: the base carve clears it.
                    if (Block.isWater(raw) && !Block.isSource(raw) && Column.isWater(site.col) && y > Column.level(site.col)) raw = Block.AIR;
                    v.set(x, y, z, active && y >= site.lo && y <= site.hi ? base(site, y, raw) : raw);
                }
            }
        return v;
    }
}
