package dev.legendaryspy.riversandstreams.lab;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import dev.legendaryspy.riversandstreams.core.carve.Carver;
import dev.legendaryspy.riversandstreams.core.check.Invariants;
import dev.legendaryspy.riversandstreams.core.flow.FlowBuilder;
import dev.legendaryspy.riversandstreams.core.flow.FlowCodec;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;
import dev.legendaryspy.riversandstreams.lab.render.FlowMap;
import dev.legendaryspy.riversandstreams.lab.render.Iso;
import dev.legendaryspy.riversandstreams.lab.render.Slices;
import dev.legendaryspy.riversandstreams.lab.world.World;

/**
 * lab chunks: carves a square window of chunks in row order, the way the game's feature step would, and
 * builds each chunk's flow layer right after carving it. Voxels cover a one-chunk ring around the window because the
 * carver reads neighbours; the ring itself is not carved. Writes slices through the water, an isometric view, the
 * flow layers ({@code flow.bin}), their plan-view map and metrics with per-chunk timings.
 *
 * <p>{@code flow.bin}: u8 version (1), i32 chunkX0, i32 chunkZ0, i32 chunksX, i32 chunksZ (big endian), then per
 * chunk in row order (z outer): u16 length and the {@link FlowCodec} bytes.
 */
final class ChunksCommand {
    private ChunksCommand() {}

    private static final int SLICES_PER_AXIS = 3, SLICE_SPACING = 16, SLICE_SCALE = 4;

    record ChunkRun(int cx, int cz, double carveMs, double flowMs, Carver.Stats stats, FlowLayer layer, byte[] bytes) {
        int waterBlocks() { return layer.entries().stream().mapToInt(e -> e.maxY() - e.minY() + 1).sum(); }
    }

    static int run(Lab.Options o) throws Exception {
        String source = o.get("source", "mc");
        long seed = o.getLong("seed", 42);
        int size = o.getInt("size", 8);
        int cx0, cz0;
        if (o.has("chunk")) {
            int[] c = pair(o.get("chunk", "0,0"));
            cx0 = c[0]; cz0 = c[1];
        } else {
            int[] at = pair(o.get("at", "0,0"));
            cx0 = Math.floorDiv(at[0], 16) - size / 2; cz0 = Math.floorDiv(at[1], 16) - size / 2;
        }
        Path out = o.out("lab-out/chunks").resolve(source + "-" + seed + "-c" + cx0 + "_" + cz0);
        Files.createDirectories(out);
        Progress progress = new Progress(out.resolve("progress.txt"));

        World world = Sources.world(source, seed);
        RegionPlanner planner = Sources.planner(source, seed);
        long t0 = System.nanoTime();
        VoxelVolume v = world.voxels(cx0 - 1, cz0 - 1, size + 2, size + 2);
        double voxelMs = ms(t0);
        // Plan every region the carver will read up front, so carve timings measure carving only.
        t0 = System.nanoTime();
        for (int z = v.z0; z < v.z0 + v.sizeZ; z++) for (int x = v.x0; x < v.x0 + v.sizeX; x++) planner.column(x, z);
        double planMs = ms(t0);

        Carver carver = new Carver(v, planner);
        Set<Long> seals = new HashSet<>();
        List<ChunkRun> runs = new ArrayList<>();
        long start = System.nanoTime();
        int total = size * size;
        for (int k = 0; k < total; k++) {
            int cx = cx0 + k % size, cz = cz0 + k / size;
            long a = System.nanoTime();
            Carver.Stats s = carver.carveChunk(cx, cz, (x, y, z) -> seals.add(Invariants.key(x, y, z)));
            long b = System.nanoTime();
            FlowLayer layer = FlowBuilder.build(planner, v, cx, cz);
            byte[] bytes = FlowCodec.encode(layer);
            runs.add(new ChunkRun(cx, cz, (b - a) / 1e6, ms(b), s, layer, bytes));
            progress.step("carve", k + 1, total, start);
        }
        double carveTotalMs = ms(start);

        Window w = new Window(cx0 * 16, cz0 * 16, size * 16, size * 16);
        writeFlowBin(out.resolve("flow.bin"), cx0, cz0, size, runs);
        FlowLayer[] decoded = readBack(runs);
        short[] heights = new short[w.size()];
        for (int i = 0; i < w.size(); i++) heights[i] = (short) v.topSolid(w.x(i), w.z(i));
        FlowMap.render(w, heights, world.terrain().seaLevel(), decoded).write(out.resolve("map-flowlayer.png"), 1);
        Iso.render(v, w.x0(), w.z0(), w.width(), w.depth(), seals).write(out.resolve("iso.png"), 1);
        int slices = writeSlices(out, v, w, decoded, seals);

        String json = metrics(source, seed, cx0, cz0, size, voxelMs, planMs, carveTotalMs, runs, seals.size());
        Files.writeString(out.resolve("metrics.json"), json);
        System.out.print(summary(runs, voxelMs, planMs, seals.size(), slices));
        System.out.println("wrote " + out);
        return 0;
    }

    private static int[] pair(String s) {
        String[] a = s.split(",");
        return new int[]{Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim())};
    }

    private static double ms(long since) { return (System.nanoTime() - since) / 1e6; }

    private static void writeFlowBin(Path file, int cx0, int cz0, int size, List<ChunkRun> runs) throws java.io.IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeByte(1);
        out.writeInt(cx0); out.writeInt(cz0); out.writeInt(size); out.writeInt(size);
        for (ChunkRun r : runs) { out.writeShort(r.bytes.length); out.write(r.bytes); }
        Files.write(file, buf.toByteArray());
    }

    /** Decodes what was written and requires it to match what was built, so the map shows the stored layers. */
    private static FlowLayer[] readBack(List<ChunkRun> runs) {
        FlowLayer[] out = new FlowLayer[runs.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = FlowCodec.decode(runs.get(k).bytes);
            if (!out[k].entries().equals(runs.get(k).layer.entries()))
                throw new IllegalStateException("flow layer round trip differs in chunk " + runs.get(k).cx + "," + runs.get(k).cz);
        }
        return out;
    }

    /**
     * Up to three planes per axis through the most water columns, at least a chunk apart, cropped in y to the window's
     * water with some terrain above and below. slice-x{k} is the plane x = k, slice-z{k} the plane z = k.
     */
    private static int writeSlices(Path out, VoxelVolume v, Window w, FlowLayer[] layers, Set<Long> seals) throws java.io.IOException {
        int[] perX = new int[w.width()], perZ = new int[w.depth()];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, chunksX = w.width() / 16;
        for (int c = 0; c < layers.length; c++)
            for (FlowLayer.Entry e : layers[c].entries()) {
                perX[(c % chunksX) * 16 + e.x()]++;
                perZ[(c / chunksX) * 16 + e.z()]++;
                lo = Math.min(lo, e.minY()); hi = Math.max(hi, e.maxY());
            }
        if (lo > hi) return 0;
        int y0 = Math.max(v.minY, lo - 12), y1 = Math.min(v.maxY(), hi + 24);
        int n = 0;
        for (int k : busiest(perX)) {
            Slices.slice(v, false, w.x0() + k, w.z0(), w.z1(), y0, y1, seals).write(out.resolve("slice-x" + (w.x0() + k) + ".png"), SLICE_SCALE);
            n++;
        }
        for (int k : busiest(perZ)) {
            Slices.slice(v, true, w.z0() + k, w.x0(), w.x1(), y0, y1, seals).write(out.resolve("slice-z" + (w.z0() + k) + ".png"), SLICE_SCALE);
            n++;
        }
        return n;
    }

    private static List<Integer> busiest(int[] counts) {
        List<Integer> order = new ArrayList<>();
        for (int k = 0; k < counts.length; k++) if (counts[k] > 0) order.add(k);
        order.sort((a, b) -> Integer.compare(counts[b], counts[a]));
        List<Integer> picked = new ArrayList<>();
        for (int k : order) {
            if (picked.size() == SLICES_PER_AXIS) break;
            if (picked.stream().allMatch(p -> Math.abs(p - k) >= SLICE_SPACING)) picked.add(k);
        }
        return picked;
    }

    private static String summary(List<ChunkRun> runs, double voxelMs, double planMs, int seals, int slices) {
        var carve = runs.stream().mapToDouble(ChunkRun::carveMs).summaryStatistics();
        var bytes = runs.stream().mapToInt(r -> r.bytes.length).summaryStatistics();
        return String.format(Locale.ROOT,
            "%d chunks  voxels %.0f ms  plan %.0f ms  carve mean %.2f ms max %.2f ms%n"
                + "  water %d blocks  seals %d  flow entries %d  flow bytes mean %.1f max %d  slices %d%n",
            runs.size(), voxelMs, planMs, carve.getAverage(), carve.getMax(), runs.stream().mapToInt(ChunkRun::waterBlocks).sum(),
            seals, runs.stream().mapToInt(r -> r.layer.size()).sum(), bytes.getAverage(), bytes.getMax(), slices);
    }

    private static String metrics(String source, long seed, int cx0, int cz0, int size, double voxelMs, double planMs,
                                  double carveTotalMs, List<ChunkRun> runs, int seals) {
        var carve = runs.stream().mapToDouble(ChunkRun::carveMs).summaryStatistics();
        var flow = runs.stream().mapToDouble(ChunkRun::flowMs).summaryStatistics();
        var bytes = runs.stream().mapToInt(r -> r.bytes.length).summaryStatistics();
        StringBuilder chunks = new StringBuilder();
        for (ChunkRun r : runs) {
            if (!chunks.isEmpty()) chunks.append(",\n  ");
            chunks.append(String.format(Locale.ROOT,
                "{\"chunk\":[%d,%d],\"carveMs\":%.3f,\"flowMs\":%.3f,\"water\":%d,\"sourcesWritten\":%d,\"seals\":%d,\"patches\":%d,"
                    + "\"simChanged\":%d,\"converged\":%b,\"flowEntries\":%d,\"flowBytes\":%d}",
                r.cx, r.cz, r.carveMs, r.flowMs, r.waterBlocks(), r.stats.water(), r.stats.seals(), r.stats.patches(),
                r.stats.simChanged(), r.stats.converged(), r.layer.size(), r.bytes.length));
        }
        return String.format(Locale.ROOT, """
            {"source":"%s","seed":%d,"window":{"chunkX0":%d,"chunkZ0":%d,"size":%d},
             "waterBlocks":%d,"seals":%d,"flowEntries":%d,"flowBytes":{"total":%d,"mean":%.1f,"max":%d},
             "ms":{"voxels":%.1f,"plan":%.1f,"carveTotal":%.1f,"carveMean":%.3f,"carveMax":%.3f,"flowMean":%.3f,"flowMax":%.3f},
             "chunks":[
              %s]}
            """, source, seed, cx0, cz0, size, runs.stream().mapToInt(ChunkRun::waterBlocks).sum(), seals,
            runs.stream().mapToInt(r -> r.layer.size()).sum(), bytes.getSum(), bytes.getAverage(), bytes.getMax(),
            voxelMs, planMs, carveTotalMs, carve.getAverage(), carve.getMax(), flow.getAverage(), flow.getMax(), chunks);
    }
}
