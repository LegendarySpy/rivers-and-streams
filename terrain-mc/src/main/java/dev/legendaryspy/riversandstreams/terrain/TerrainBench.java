package dev.legendaryspy.riversandstreams.terrain;

import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Timings and coarse height accuracy for terrain-mc/README.md. Usage: TerrainBench [threads] [seed].
 * "Cold" is the first call in a fresh JVM for a fresh seed; "warm" is the best of the next three.
 */
public final class TerrainBench {
    private TerrainBench() {}

    public static void main(String[] args) {
        int threads = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 987654321L;
        System.out.printf("boot %.0f ms%n", Headless.bootMillis());
        Headless world = Headless.overworld(seed);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        // The caller works alongside the executor, so n threads in total means n - 1 helpers. A shut down
        // executor rejects work, which leaves everything to the caller.
        ExecutorService helpers = Executors.newFixedThreadPool(Math.max(1, threads - 1));
        if (threads == 1) helpers.shutdown();
        McTerrainSource source = world.terrainSource(helpers);

        int size = 1024, columns = size * size;
        double[] region = time(() -> source.sample(0, 0, size, size));
        System.out.printf("sample %dx%d, %d threads: cold %.0f ms (%.2f us/column wall), warm %.0f ms (%.2f us/column wall, %.2f us/column cpu)%n",
            size, size, threads, region[0], region[0] * 1000 / columns, region[1], region[1] * 1000 / columns,
            region[1] * 1000 * threads / columns);

        double[] coarse = time(() -> source.coarseHeights(0, 0, 64, 64, 32));
        System.out.printf("coarseHeights 64x64 cells of 32, 1 thread: cold %.0f ms, warm %.0f ms%n", coarse[0], coarse[1]);

        for (int stride : new int[] {1, 8}) {
            double[] climate = time(() -> source.climate(0, 0, 256, 256, stride));
            System.out.printf("climate 256x256 samples, stride %d: cold %.1f ms, warm %.1f ms (%.3f us/sample)%n",
                stride, climate[0], climate[1], climate[1] * 1000 / (256 * 256));
        }

        for (boolean carvers : new boolean[] {false, true}) {
            double[] voxels = time(() -> ChunkVoxels.build(world, 0, 0, 8, 8, carvers));
            System.out.printf("chunk voxels 8x8, carvers %s: cold %.0f ms, warm %.0f ms%n", carvers, voxels[0], voxels[1]);
        }

        if (threads >= 8) coarseAccuracy(executor);
        executor.shutdown();
        helpers.shutdown();
    }

    /** {first call, best of three more} in milliseconds. */
    private static double[] time(Supplier<?> call) {
        double[] out = {0, Double.MAX_VALUE};
        for (int pass = 0; pass < 4; pass++) {
            long t = System.nanoTime();
            call.get();
            double ms = (System.nanoTime() - t) / 1e6;
            if (pass == 0) out[0] = ms; else out[1] = Math.min(out[1], ms);
        }
        return out;
    }

    /** Coarse heights against exact terrain over two 2048 x 2048 areas on each fixture seed. */
    private static void coarseAccuracy(ExecutorService executor) {
        int cell = 32, n = 64, size = cell * n;
        long cells = 0, dry = 0, bias = 0, abs = 0, above = 0, dryBias = 0, dryAbove = 0, p10Bias = 0, p10Above = 0;
        long wet = 0, wetCaught = 0, readWet = 0;
        int[] column = new int[cell * cell];
        for (long seed : TerrainChecks.FIXTURE_SEEDS) {
            McTerrainSource source = Headless.overworld(seed).terrainSource(executor);
            int sea = source.seaLevel();
            for (int r = 0; r < 2; r++) {
                int cx0 = (int) ((seed * 31 + r * 977) % 200 - 100) * 16, cz0 = (int) ((seed * 17 + r * 131) % 200 - 100) * 16;
                TerrainTile exact = source.sample(cx0 * cell, cz0 * cell, size, size);
                short[] coarse = source.coarseHeights(cx0, cz0, n, n, cell);
                for (int j = 0; j < n; j++) {
                    for (int i = 0; i < n; i++) {
                        for (int z = 0; z < cell; z++) {
                            for (int x = 0; x < cell; x++) column[z * cell + x] = exact.top[(j * cell + z) * size + i * cell + x];
                        }
                        Arrays.sort(column);
                        int min = column[0], p10 = column[column.length / 10], c = coarse[j * n + i];
                        cells++;
                        bias += c - min; abs += Math.abs(c - min); if (c > min) above++;
                        p10Bias += c - p10; if (c > p10) p10Above++;
                        // Top below sea - 1 means at least one block of sea-level water can stand on it.
                        boolean isWet = min < sea - 1;
                        if (isWet) { wet++; if (c < sea) wetCaught++; } else { dry++; dryBias += c - min; if (c > min) dryAbove++; }
                        if (c < sea) readWet++;
                    }
                }
            }
        }
        System.out.printf("coarse accuracy over %d cells (vs exact min over the cell): bias %.2f, mean abs error %.2f, above the min %.1f%%%n",
            cells, bias / (double) cells, abs / (double) cells, 100.0 * above / cells);
        System.out.printf("  dry cells (%d): bias %.2f, above the min %.1f%%%n", dry, dryBias / (double) dry, 100.0 * dryAbove / dry);
        System.out.printf("  vs 10th percentile height: bias %.2f, above %.1f%%%n", p10Bias / (double) cells, 100.0 * p10Above / cells);
        System.out.printf("  cells with ground below sea level (%d): %.1f%% read below sea level; of cells read below sea level, %.1f%% are%n",
            wet, 100.0 * wetCaught / wet, 100.0 * wetCaught / readWet);
    }
}
