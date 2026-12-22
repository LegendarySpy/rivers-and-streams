package dev.legendaryspy.riversandstreams.core.region;

import java.util.Arrays;
import java.util.concurrent.ForkJoinPool;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.concurrent.Memo;
import dev.legendaryspy.riversandstreams.core.concurrent.Parallel;
import dev.legendaryspy.riversandstreams.core.grid.Dirs;
import dev.legendaryspy.riversandstreams.core.grid.MinHeap;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Climate;
import dev.legendaryspy.riversandstreams.core.hydro.Flood;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;

/**
 * The coarse level: filled height, D4 flow direction and discharge per coarse cell, identical for every
 * region that asks.
 *
 * <p>The answers for a coarse tile come from one priority flood over the tile and {@code coarseWindowTiles} tiles of
 * context on every side, with the context window's edge open and sea cells as outlets. That makes every answer a pure
 * function of its tile. Heights and tile answers are memoized.
 */
public final class CoarseField {
    /** Coarse answers for one tile, row-major over the tile's cells. */
    public record Tile(int tx, int tz, short[] height, short[] fill, byte[] dir, float[] discharge, float[] toSea) {}

    private record Heights(short[] height, float[] wetness, float[] continents) {}

    private final TerrainSource src;
    private final Params p;
    private final int cell, tile, radius;
    private final Memo<Long, Heights> heights;
    private final Memo<Long, Tile> tiles;

    public CoarseField(TerrainSource src, Params p) {
        this.src = src;
        this.p = p;
        this.cell = p.coarseCell();
        this.tile = p.coarseTile();
        this.radius = p.coarseWindowTiles();
        int span = 2 * radius + 1;
        this.heights = new Memo<>(Math.max(64, 4 * span * span), this::loadHeights);
        this.tiles = new Memo<>(64, this::solve);
    }

    public int cell() { return cell; }

    public Tile tileOf(int cx, int cz) { return tiles.get(key(Math.floorDiv(cx, tile), Math.floorDiv(cz, tile))); }

    private int local(Tile t, int cx, int cz) { return (cz - t.tz * tile) * tile + (cx - t.tx * tile); }

    public int fill(int cx, int cz) { Tile t = tileOf(cx, cz); return t.fill[local(t, cx, cz)]; }

    public int height(int cx, int cz) { Tile t = tileOf(cx, cz); return t.height[local(t, cx, cz)]; }

    /** D4 flow direction of the cell (see {@link Dirs}), or {@link Dirs#NONE} for outlets. */
    public int dir(int cx, int cz) { Tile t = tileOf(cx, cz); return t.dir[local(t, cx, cz)]; }

    /** Discharge leaving the cell: its catchment area in blocks times wetness. */
    public double discharge(int cx, int cz) { Tile t = tileOf(cx, cz); return t.discharge[local(t, cx, cz)]; }

    /** Blocks along water, or over land at a higher price, to the nearest open sea; between cell centers it is smooth. */
    public float toSea(int x, int z) {
        double fx = (x + 0.5) / cell - 0.5, fz = (z + 0.5) / cell - 0.5;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double tx = fx - cx, tz = fz - cz;
        double a = toSeaCell(cx, cz), b = toSeaCell(cx + 1, cz), c = toSeaCell(cx, cz + 1), d = toSeaCell(cx + 1, cz + 1);
        if (a + b + c + d == Double.POSITIVE_INFINITY) return Float.POSITIVE_INFINITY;
        return (float) ((a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz);
    }

    private float toSeaCell(int cx, int cz) { Tile t = tileOf(cx, cz); return t.toSea[local(t, cx, cz)]; }

    /** Price of a cell of land in cells of water: a river winds a long way round before it would cross a hill. */
    private static final float LAND = 8;

    /** Continentalness below which the game makes ocean; above it, wide water is a river. */
    private static final float OCEAN = -0.19f;
    /** Added where no sea is near enough to aim for; there water runs toward the lower continentalness, scaled to blocks. */
    private static final float FAR = 1e6f, INLAND = 4000;

    /** Open sea is a cell of ocean under water with only water around it. */
    private float[] seaDistance(short[] h, float[] land, int size, int sea) {
        float[] far = new float[h.length];
        Arrays.fill(far, Float.POSITIVE_INFINITY);
        MinHeap heap = new MinHeap(1024);
        for (int z = 1; z < size - 1; z++)
            for (int x = 1; x < size - 1; x++) {
                int i = z * size + x;
                boolean open = h[i] < sea && land[i] < OCEAN;
                for (int d = 0; d < 8 && open; d++) open = h[i + Dirs.DX[d] + Dirs.DZ[d] * size] < sea;
                if (open) { far[i] = 0; heap.push(i, 0); }
            }
        if (heap.isEmpty()) for (int i = 0; i < far.length; i++) far[i] = FAR + INLAND * land[i];
        while (!heap.isEmpty()) {
            float at = heap.peekKey();
            int i = heap.pop(), x = i % size, z = i / size;
            if (at > far[i]) continue;
            for (int d = 0; d < 8; d++) {
                int nx = x + Dirs.DX[d], nz = z + Dirs.DZ[d];
                if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                int j = nz * size + nx;
                float next = at + cell * (d < 4 ? 1 : 1.4142135f) * (h[j] < sea ? 1 : LAND);
                if (next < far[j]) { far[j] = next; heap.push(j, next); }
            }
        }
        return far;
    }

    private static long key(int tx, int tz) { return ((long) tx << 32) | (tz & 0xFFFFFFFFL); }

    private Heights loadHeights(long k) {
        int tx = (int) (k >> 32), tz = (int) k;
        short[] h = src.coarseHeights(tx * tile, tz * tile, tile, tile, cell);
        int strideQ = Math.max(1, cell / 4);
        // Climate at each cell's center quart.
        ClimateGrid c = src.climate(Math.floorDiv(tx * tile * cell + cell / 2, 4), Math.floorDiv(tz * tile * cell + cell / 2, 4),
            tile, tile, strideQ);
        float[] wet = new float[tile * tile];
        for (int i = 0; i < wet.length; i++) wet[i] = Climate.wetness(c.temperature()[i], c.vegetation()[i], p.wetDry());
        return new Heights(h, wet, c.continents());
    }

    private static final ForkJoinPool LOADERS = new ForkJoinPool(Math.max(2, Runtime.getRuntime().availableProcessors() - 2));

    private Tile solve(long k) {
        int tx = (int) (k >> 32), tz = (int) k;
        int span = 2 * radius + 1, size = span * tile;
        Window w = new Window(0, 0, size, size);
        short[] h = new short[size * size];
        float[] wet = new float[size * size], land = new float[size * size];
        // Missing tiles load in parallel, each a pure function of its key, on our own pool: the game's workers may all be
        // waiting on plans.
        Parallel.forEach(LOADERS, span * span, k2 -> heights.get(key(tx - radius + k2 % span, tz - radius + k2 / span)));
        for (int j = 0; j < span; j++)
            for (int i = 0; i < span; i++) {
                Heights t = heights.get(key(tx - radius + i, tz - radius + j));
                for (int z = 0; z < tile; z++) {
                    System.arraycopy(t.height, z * tile, h, (j * tile + z) * size + i * tile, tile);
                    System.arraycopy(t.wetness, z * tile, wet, (j * tile + z) * size + i * tile, tile);
                    System.arraycopy(t.continents, z * tile, land, (j * tile + z) * size + i * tile, tile);
                }
            }
        int sea = src.seaLevel();
        int[] seed = new int[h.length];
        Arrays.fill(seed, Flood.NOT_SEED);
        for (int i = 0; i < h.length; i++) {
            if (h[i] < sea) seed[i] = sea;
            else if (w.isEdge(i)) seed[i] = h[i];
        }
        Flood f = Flood.run(w, h, seed, src.minY(), Math.max(src.maxY(), sea + 1));
        double area = (double) cell * cell;
        double[] q = new double[h.length];
        for (int k2 = f.order.length - 1; k2 >= 0; k2--) {
            int i = f.order[k2];
            q[i] += area * wet[i];
            int d = f.parent[i];
            if (d != Dirs.NONE) q[(i % size + Dirs.DX[d]) + (i / size + Dirs.DZ[d]) * size] += q[i];
        }
        float[] far = seaDistance(h, land, size, sea);
        int n = tile * tile, off = radius * tile;
        short[] th = new short[n], tf = new short[n];
        byte[] td = new byte[n];
        float[] tq = new float[n], ts = new float[n];
        for (int z = 0; z < tile; z++)
            for (int x = 0; x < tile; x++) {
                int i = (off + z) * size + off + x, o = z * tile + x;
                th[o] = h[i];
                tf[o] = f.fill[i];
                td[o] = f.parent[i];
                tq[o] = (float) q[i];
                ts[o] = far[i];
            }
        return new Tile(tx, tz, th, tf, td, tq, ts);
    }
}
