package dev.legendaryspy.riversandstreams.lab.source;

import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.terrain.ClimateGrid;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Infinite synthetic terrain for testing regions without Minecraft: fractal value-noise hills cut by broad valleys,
 * draining to a sea where a low-frequency "continent" field dips. A pure function of (seed, x, z), like the real
 * source, and cheap enough to sample anywhere.
 */
public final class FieldSource implements TerrainSource {
    public static final int MIN_Y = -64, MAX_Y = 320, SEA = 63;
    private final long seed;
    private final java.util.function.IntBinaryOperator shape;

    public FieldSource(long seed) { this(seed, null); }

    /** A world with an analytic ground height instead of the noise relief; climate still comes from the seed. */
    public FieldSource(long seed, java.util.function.IntBinaryOperator shape) { this.seed = seed; this.shape = shape; }

    /**
     * A long valley falling west to the sea along z = 600 with 1:5 side slopes, crossing several region borders: the
     * synthetic "Border" case, where the pin must be found by both sides and carve identically.
     */
    public static int valley(int x, int z) {
        return (int) Math.floor(Math.min(SEA - 6 + x / 30.0 + Math.abs(z - 600) / 5.0, MAX_Y - 16));
    }

    @Override public int minY() { return MIN_Y; }
    @Override public int maxY() { return MAX_Y; }
    @Override public int seaLevel() { return SEA; }

    /** Ground height (top solid y) at a column. */
    public int height(int x, int z) {
        if (shape != null) return shape.applyAsInt(x, z);
        double cont = noise(x / 3000.0, z / 3000.0, 1) * 2 - 1;          // continents: sea where low
        double hills = fbm(x / 420.0, z / 420.0, 2, 4);                 // rolling relief in [0, 1]
        double ridge = 1 - Math.abs(noise(x / 900.0, z / 900.0, 3) * 2 - 1);
        double land = SEA + 4 + cont * 70 + hills * 55 + ridge * ridge * 30;
        return (int) Math.floor(Math.clamp(land, MIN_Y + 8, MAX_Y - 16));
    }

    @Override
    public TerrainTile sample(int x0, int z0, int width, int depth) {
        TerrainTile t = new TerrainTile(x0, z0, width, depth);
        for (int z = 0; z < depth; z++)
            for (int x = 0; x < width; x++) {
                int i = z * width + x, h = height(x0 + x, z0 + z);
                t.top[i] = (short) h;
                t.waterTop[i] = h < SEA - 1 ? SEA - 1 : TerrainTile.NO_WATER;
                t.cap[i] = 31;
            }
        return t;
    }

    @Override
    public ClimateGrid climate(int qx0, int qz0, int width, int depth, int stride) {
        float[] temp = new float[width * depth], veg = new float[width * depth];
        for (int j = 0; j < depth; j++)
            for (int i = 0; i < width; i++) {
                double bx = (qx0 + i * stride) * 4.0, bz = (qz0 + j * stride) * 4.0;
                temp[j * width + i] = (float) (noise(bx / 2500.0, bz / 2500.0, 5) * 1.6 - 0.6);
                veg[j * width + i] = (float) (noise(bx / 2000.0, bz / 2000.0, 6) * 1.6 - 0.7);
            }
        float[] ocean = new float[temp.length];
        java.util.Arrays.fill(ocean, -1); // any open water is sea
        return new ClimateGrid(qx0, qz0, width, depth, stride, temp, veg, ocean);
    }

    @Override
    public short[] coarseHeights(int cx0, int cz0, int width, int depth, int cell) {
        short[] out = new short[width * depth];
        int step = Math.max(1, cell / 4);
        for (int j = 0; j < depth; j++)
            for (int i = 0; i < width; i++) {
                int m = Integer.MAX_VALUE;
                for (int dz = step / 2; dz < cell; dz += step)
                    for (int dx = step / 2; dx < cell; dx += step) m = Math.min(m, height((cx0 + i) * cell + dx, (cz0 + j) * cell + dz));
                out[j * width + i] = (short) m;
            }
        return out;
    }

    /** Voxels of a box: stone, dirt, grass or sand top, sea water up to sea level. */
    public VoxelVolume voxels(int x0, int z0, int sizeX, int sizeZ, int minY, int maxY) {
        VoxelVolume v = new VoxelVolume(x0, z0, sizeX, sizeZ, minY, maxY - minY, Block.solid(Material.STONE));
        for (int z = z0; z < z0 + sizeZ; z++)
            for (int x = x0; x < x0 + sizeX; x++) {
                int h = Math.min(height(x, z), maxY - 1);
                boolean beach = h <= SEA + 1;
                for (int y = minY; y <= h; y++) {
                    int m = y == h ? (beach ? Material.SAND : Material.GRASS) : y >= h - 3 ? (beach ? Material.SAND : Material.DIRT) : Material.STONE;
                    v.set(x, y, z, Block.solid(m));
                }
                for (int y = h + 1; y <= SEA - 1 && y < maxY; y++) v.set(x, y, z, Block.SOURCE);
            }
        return v;
    }

    private double fbm(double x, double z, int salt, int octaves) {
        double sum = 0, amp = 0.5, norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * noise(x, z, salt * 31 + o);
            norm += amp;
            x *= 2.03; z *= 2.03; amp *= 0.5;
        }
        return sum / norm;
    }

    /** Smooth value noise in [0, 1]. */
    private double noise(double x, double z, int salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        fx = fx * fx * fx * (fx * (fx * 6 - 15) + 10);
        fz = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        double a = lattice(ix, iz, salt), b = lattice(ix + 1, iz, salt);
        double c = lattice(ix, iz + 1, salt), d = lattice(ix + 1, iz + 1, salt);
        double top = a + (b - a) * fx, bot = c + (d - c) * fx;
        return top + (bot - top) * fz;
    }

    private double lattice(int x, int z, int salt) {
        long h = RegionGrid.mix(seed * 0x632BE59BD9B4E019L + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + salt);
        return (h >>> 11) / (double) (1L << 53);
    }
}
