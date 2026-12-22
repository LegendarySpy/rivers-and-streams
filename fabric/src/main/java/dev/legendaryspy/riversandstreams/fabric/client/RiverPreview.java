package dev.legendaryspy.riversandstreams.fabric.client;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.Planner;
import dev.legendaryspy.riversandstreams.core.WorldSettings;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;
import dev.legendaryspy.riversandstreams.terrain.Headless;
import dev.legendaryspy.riversandstreams.terrain.McTerrainSource;

/**
 * A map of the land around spawn with the rivers it would get, from the planner that carves the world, a pixel per block. The
 * land is read and routed once; a changed setting only plans the water again, and only the newest one is planned.
 */
final class RiverPreview implements AutoCloseable {
    private static final int RIVER = 0xFF3F76E4, SAND = 0xFFDBCFA0, STONE = 0xFF85827E, SNOW = 0xFFF2F6F8, CLAY = 0xFFB5653A;

    private final ExecutorService tiles = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2), RiverPreview::daemon);
    private final ExecutorService planning = Executors.newSingleThreadExecutor(RiverPreview::daemon);
    private final AtomicInteger newest = new AtomicInteger();
    private final RegionPlanner planner;
    private final long seed;
    private final RandomState random;
    private final NoiseBasedChunkGenerator generator;
    private volatile @Nullable Map map;
    private volatile boolean failed, busy;

    // Set by the first plan, on the planning thread.
    private Hydrology.Routing routing;
    private int[] ground;

    private RiverPreview(WorldCreationContext world, NoiseBasedChunkGenerator generator) {
        this.generator = generator;
        seed = world.options().seed();
        var noise = generator.generatorSettings().value().noiseSettings();
        random = RandomState.createForGenerator(world.worldgenLoadContext().lookupOrThrow(Registries.NOISE), seed,
            generator, LevelHeightAccessor.create(noise.minY(), noise.height()));
        planner = new RegionPlanner(new McTerrainSource(random, generator.generatorSettings().value(), Headless.fluidPicker(generator), tiles),
            Params.defaults(), seed, 0);
    }

    /** Null for worlds whose overworld is not made from noise (superflat), which get no rivers. */
    static @Nullable RiverPreview of(WorldCreationContext world) {
        return world.selectedDimensions().overworld() instanceof NoiseBasedChunkGenerator g ? new RiverPreview(world, g) : null;
    }

    /** Colors row by row, 0 outside the planned region. */
    record Map(int width, int depth, int[] pixels) {}

    /** The newest finished map, or null while the land is still being read. */
    @Nullable Map map() { return map; }

    boolean failed() { return failed; }

    /** Whether a newer map is on its way. */
    boolean busy() { return busy; }

    /** Plans the water for these settings in the background. */
    void plan(WorldSettings settings) {
        int mine = newest.incrementAndGet();
        busy = true;
        planning.execute(() -> {
            if (mine != newest.get()) return;
            try {
                if (routing == null) readLand();
                map = pour(Planner.plan(routing, Params.defaults().scaled(settings), seed).water());
            } catch (RuntimeException e) {
                if (mine != newest.get()) return;
                failed = true;
                LogUtils.getLogger().error("Rivers & Streams: cannot draw the river preview", e);
            }
            if (mine == newest.get()) busy = false;
        });
    }

    private void readLand() {
        FineInput in = planner.input(planner.grid().regionAtBlock(0, 0));
        Window w = in.window();
        TerrainTile land = in.terrain();
        int[] ground = new int[w.size()];
        var biomes = generator.getBiomeSource().createCachingResolver(random);
        Look[] row = new Look[w.width() / 4 + 2];
        for (int i = 0; i < ground.length; i++) {
            int x = w.x(i), z = w.z(i), h = land.top[i], quart = (x >> 2) - (w.x0() >> 2);
            if (x == w.x0() && (z & 3) == 0) Arrays.fill(row, null);
            if (!in.owned()[i]) continue; // clear
            if (land.waterTop[i] != TerrainTile.NO_WATER) { ground[i] = RIVER; continue; }
            if (row[quart] == null) row[quart] = Look.of(biomes.getNoiseBiome(x >> 2, h >> 2, z >> 2), x, h, z, in.seaLevel());
            Look look = row[quart];
            int west = w.contains(x - 2, z) ? land.top[i - 2] : h, north = w.contains(x, z - 2) ? land.top[w.index(x, z - 2)] : h;
            boolean cliff = Math.max(Math.abs(h - west), Math.abs(h - north)) > 4, tree = !cliff && noise(x >> 2, z >> 2) < look.trees;
            ground[i] = shade(cliff ? STONE : tree ? look.leaf : look.top, Math.clamp(1 + 0.05 * (2 * h - west - north), 0.7, 1.25));
        }
        this.ground = ground;
        routing = Hydrology.route(in, Params.defaults());
    }

    /** The land with this water in it. */
    private Map pour(WaterPlan plan) {
        int[] pixels = ground.clone();
        for (int i = 0; i < pixels.length; i++) if (pixels[i] != 0 && plan.isWater(i)) pixels[i] = RIVER;
        return new Map(plan.window.width(), plan.window.depth(), pixels);
    }

    /** What a biome looks like from above. */
    private record Look(int top, int leaf, double trees) {
        static Look of(Holder<Biome> biome, int x, int y, int z, int sea) {
            Biome b = biome.value();
            boolean snow = b.coldEnoughToSnow(new BlockPos(x, y, z), sea), sand = biome.is(Biomes.DESERT) || biome.is(BiomeTags.IS_BEACH);
            int top = snow ? SNOW : sand ? SAND : biome.is(BiomeTags.IS_BADLANDS) ? CLAY : 0xFF000000 | b.getGrassColor(x, z);
            int leaf = snow ? 0xFFC9D6D2 : shade(0xFF000000 | b.getFoliageColor(), 0.8);
            double trees = biome.is(BiomeTags.IS_JUNGLE) ? 0.8 : biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) ? 0.55
                : biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP) ? 0.35 : biome.is(BiomeTags.IS_SAVANNA) ? 0.08 : 0;
            return new Look(top, leaf, trees);
        }
    }

    private static int shade(int color, double by) {
        int r = (int) Math.min(255, (color >> 16 & 255) * by), g = (int) Math.min(255, (color >> 8 & 255) * by), b = (int) Math.min(255, (color & 255) * by);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    /** Uniform [0, 1) from a position. */
    private static double noise(int x, int z) {
        int h = x * 0x2C1B3C6D ^ z * 0x297A2D39;
        h = (h ^ h >>> 15) * 0x5BD1E995;
        return ((h ^ h >>> 13) & 0xFFFF) / 65536.0;
    }

    @Override
    public void close() {
        newest.incrementAndGet();
        planning.shutdownNow();
        tiles.shutdownNow();
    }

    private static Thread daemon(Runnable r) {
        Thread t = new Thread(r, "Rivers & Streams preview");
        t.setDaemon(true);
        return t;
    }
}
