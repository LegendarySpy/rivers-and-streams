package dev.legendaryspy.riversandstreams.fabric.test;

import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/**
 * Screenshot harness: creates a creative world for {@code riversandstreams.seed}, then for each line
 * {@code name x y z yaw pitch} of the file {@code riversandstreams.shots} teleports there, waits until every visible section
 * is built, saves {@code <riversandstreams.out>/<name>.png} and prints how the planned water came through. Lets river changes be
 * judged in the real renderer. {@code riversandstreams.mods} adds mod jars, such as a data pack wrapped as a mod.
 */
public final class RiverShots implements FabricClientGameTest {
    private static boolean chunksLoaded(net.minecraft.client.Minecraft mc, int cx, int cz, int r) {
        if (mc.level == null) return false;
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++)
                if (!mc.level.getChunkSource().hasChunk(cx + dx, cz + dz)) return false;
        return true;
    }

    /**
     * How the planned water around a chunk came through generation: river surface blocks that are no longer water and
     * what replaced them, and still water with an open side or floor. Tells whether other world generation built over it.
     */
    private static String survey(ServerLevel level, int cx, int cz, int r) {
        int columns = 0, lost = 0, leaks = 0;
        StringBuilder where = new StringBuilder();
        Map<String, Integer> by = new TreeMap<>();
        for (int i = 0; i < (2 * r + 1) * (2 * r + 1); i++) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx - r + i % (2 * r + 1), cz - r + i / (2 * r + 1));
            FlowLayer layer = chunk == null ? null : chunk.getAttached(Flows.LAYER);
            if (layer == null) continue;
            for (FlowLayer.Entry e : layer.entries()) {
                BlockPos top = new BlockPos(chunk.getPos().getMinBlockX() + e.x(), e.maxY(), chunk.getPos().getMinBlockZ() + e.z());
                columns++;
                BlockState at = level.getBlockState(top);
                if (at.getFluidState().isEmpty()) {
                    lost++;
                    by.merge(BuiltInRegistries.BLOCK.getKey(at.getBlock()).getPath(), 1, Integer::sum);
                    continue;
                }
                for (int y = e.minY(); y <= e.maxY(); y++)
                    for (Direction d : Direction.values()) {
                        BlockPos q = top.atY(y).relative(d);
                        if (d != Direction.UP && level.getChunkSource().getChunkNow(q.getX() >> 4, q.getZ() >> 4) != null
                            && level.getBlockState(top.atY(y)).getFluidState().isSource() && level.getBlockState(q).isAir()) {
                            if (leaks++ < 4) where.append(' ').append(q.toShortString().replace(" ", ""));
                        }
                    }
            }
        }
        StringBuilder built = new StringBuilder();
        for (int i = 0; i < (2 * r + 1) * (2 * r + 1); i++) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx - r + i % (2 * r + 1), cz - r + i / (2 * r + 1));
            if (chunk == null) continue;
            chunk.getAllStarts().values().stream().forEach(st -> built.append(' ')
                .append(BuiltInRegistries.STRUCTURE_TYPE.getKey(st.getStructure().type()).getPath()).append('/').append(st.getPieces().size())
                .append('@').append(st.getBoundingBox().getCenter().toShortString().replace(" ", "")));
        }
        return "built" + built + " columns " + columns + " lost " + lost + " leaks " + leaks + " by " + by + (leaks > 0 ? " leaks at" + where : "");
    }

    /** Water animals by kind and by the biome they are in, and how many swim in planned water above sea level. */
    private static String fish(ServerLevel level) {
        Map<String, Integer> kinds = new TreeMap<>(), biomes = new TreeMap<>();
        int high = 0;
        for (var e : level.getAllEntities()) {
            var category = e.getType().getCategory();
            if (category != MobCategory.WATER_AMBIENT && category != MobCategory.WATER_CREATURE) continue;
            kinds.merge(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath(), 1, Integer::sum);
            biomes.merge(level.getBiome(e.blockPosition()).getRegisteredName(), 1, Integer::sum);
            if (e.getY() > level.getSeaLevel() && Flows.entryAt(level, e.blockPosition()) != null) high++;
        }
        return kinds + " in " + biomes + " above sea level " + high;
    }

    private static int currents(net.minecraft.world.level.Level level, int cx, int cz) {
        int n = 0;
        for (int c = 0; c < 81; c++) if (level.getChunkSource().getChunkNow(cx - 4 + c % 9, cz - 4 + c / 9) instanceof LevelChunk chunk && chunk.hasAttached(Flows.LAYER)) n++;
        return n;
    }

    @Override
    public void runTest(ClientGameTestContext ctx) {
        String shotsFile = System.getProperty("rivers.shots");
        if (shotsFile == null) return;
        String seed = System.getProperty("rivers.seed", "42");
        Path out = Path.of(System.getProperty("rivers.out", "screenshots"));
        List<String[]> shots;
        try {
            shots = Files.readAllLines(Path.of(shotsFile)).stream()
                .map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).map(l -> l.split("\\s+")).toList();
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        ctx.runOnClient(mc -> mc.options.renderDistance().set(12));
        TestWorldSave save;
        try (TestSingleplayerContext world = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(s -> {
            s.setSeed(seed);
            s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            s.setAllowCommands(true);
        }).create()) {
            visit(ctx, world, shots, out);
            // A minute of the last place with a player who counts for spawning, then what lives in our water.
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("tick sprint 1200");
            ctx.waitTicks(200);
            System.out.println("SURVEY fish " + server.computeOnServer(m -> fish(m.overworld())));
            save = world.getWorldSave();
        }
        // Places forgotten are seen again in the world as opened later, from disk.
        List<String[]> again = shots.stream().filter(s -> s[0].startsWith("forget")).map(s -> { s[0] = s[0].replace("forget", "again"); return s; }).toList();
        if (!again.isEmpty()) try (TestSingleplayerContext world = save.open()) { visit(ctx, world, again, out); }
    }

    private static void visit(ClientGameTestContext ctx, TestSingleplayerContext world, List<String[]> shots, Path out) {
        ctx.getInput().pressKey(o -> o.keyToggleGui);
        var server = world.getServer();
        server.runCommand("gamerule advance_time false");
        server.runCommand("gamerule advance_weather false");
        server.runCommand("time set 6000");
        server.runCommand("weather clear");
        server.runCommand("gamemode spectator @a");
        for (String[] s : shots) {
            if (s[0].startsWith("village")) { // the nearest village, seen from above
                BlockPos from = BlockPos.containing(Double.parseDouble(s[1]), 64, Double.parseDouble(s[3]));
                BlockPos at = server.computeOnServer(m -> m.overworld().findNearestMapStructure(
                    net.minecraft.tags.StructureTags.VILLAGE, from, 40, false));
                if (at == null) continue;
                s[1] = "" + at.getX(); s[3] = "" + at.getZ();
            }
            server.runCommand("tp @a " + s[1] + " " + s[2] + " " + s[3] + " " + s[4] + " " + s[5]);
            int x = (int) Math.floor(Double.parseDouble(s[1])), z = (int) Math.floor(Double.parseDouble(s[3]));
            ctx.waitTicks(5);
            ctx.waitFor(mc -> chunksLoaded(mc, x >> 4, z >> 4, 8), 20 * 300);
            ctx.waitFor(mc -> mc.levelRenderer.hasRenderedAllSections(), 20 * 120);
            ctx.waitTicks(40);
            ctx.takeScreenshot(TestScreenshotOptions.of(s[0]).withSize(1600, 900).withDestinationDir(out)
                .disableCounterPrefix());
            if (s[0].startsWith("again")) { // the rivers are planned after the chunks load
                long t0 = System.nanoTime();
                ctx.waitFor(mc -> currents(mc.level, x >> 4, z >> 4) > 0, 20 * 60);
                ctx.waitTicks(100);
                System.out.printf("SURVEY currents back after %.1f s%n", (System.nanoTime() - t0) / 1e9);
                ctx.takeScreenshot(TestScreenshotOptions.of(s[0]).withSize(1600, 900).withDestinationDir(out).disableCounterPrefix());
            }
            System.out.println("SURVEY " + s[0] + " chunks with a current, on the client: " + ctx.computeOnClient(mc -> currents(mc.level, x >> 4, z >> 4)));
            if (s[0].startsWith("forget")) server.runOnServer(m -> { // as if the mod had not been there when they were made
                for (int c = 0; c < 625; c++) {
                    LevelChunk chunk = m.overworld().getChunkSource().getChunkNow((x >> 4) - 12 + c % 25, (z >> 4) - 12 + c / 25);
                    if (chunk != null) chunk.removeAttached(Flows.LAYER);
                }
            });
            System.out.println("SURVEY " + s[0] + " " + server.computeOnServer(m -> survey(m.overworld(), x >> 4, z >> 4, 6)));
        }
    }
}
