package dev.legendaryspy.riversandstreams.fabric.test;

import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.Flows;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import dev.legendaryspy.riversandstreams.fabric.RiversAndStreams;
import net.fabricmc.fabric.impl.attachment.AttachmentRegistryImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * A long winter over the streams and lakes of seed 42, with {@code rivers.ice=true}: how much of each speed of water
 * freezes, whether ice from another mod melts, and how fast the streams carry items.
 */
public final class RiverIce implements FabricClientGameTest {
    /** Two streams join here, near a lake. */
    private static final int X = 7829, Z = 5409, R = 4;

    @Override
    public void runTest(ClientGameTestContext ctx) {
        if (!Boolean.getBoolean("rivers.ice")) return;
        try (var world = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(w -> w.setSeed("42")).create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("tp @a " + X + " 150 " + Z);
            int n = 2 * R + 1;
            ctx.waitFor(mc -> {
                for (int i = 0; mc.level != null && i < n * n; i++)
                    if (!mc.level.getChunkSource().hasChunk((X >> 4) - R + i % n, (Z >> 4) - R + i / n)) return false;
                return mc.level != null;
            }, 20 * 120);
            for (int i = 0; i < n * n; i++) {
                int x = (X >> 4) - R + i % n << 4, z = (Z >> 4) - R + i / n << 4;
                server.runCommand("fillbiome " + x + " 60 " + z + " " + (x + 15) + " 180 " + (z + 15) + " snowy_plains");
            }
            server.runCommand("weather rain");
            ctx.waitTicks(20);
            List<BlockPos> water = server.computeOnServer(m -> surface(m.overworld()));
            // Spread over many ticks: a mod may only place so much ice in each.
            for (int t = 0; t < 300; t++) {
                server.runOnServer(m -> {
                    ServerLevel l = m.overworld();
                    for (int i = 0; i < 1500; i++)
                        l.tickPrecipitation(new BlockPos(X + l.getRandom().nextInt(R * 32) - R * 16, 0, Z + l.getRandom().nextInt(R * 32) - R * 16));
                });
                ctx.waitTick();
            }
            String report = server.computeOnServer(m -> winter(m.overworld(), water));
            System.out.println(report);
            oldIce(ctx, server, water);
            server.runCommand("weather clear");
            double[] ride = ride(ctx, server);
            System.out.printf("RIDE fastest %.1f, average %.1f blocks/s, farthest %.1f blocks, too fast %.2f%%%n", ride[0] * 20, ride[1] * 20, ride[2], ride[3] * 100);
            // Vanilla shoves an item stuck in a block, so a rare fast one is not the current's doing.
            if (ride[3] > 0.005 || ride[2] < 5) throw new AssertionError("items");
        }
    }

    /** Every open water block at the surface. */
    private static List<BlockPos> surface(ServerLevel l) {
        List<BlockPos> water = new ArrayList<>();
        for (int x = X - R * 16; x < X + R * 16; x++)
            for (int z = Z - R * 16; z < Z + R * 16; z++) {
                BlockPos p = l.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(x, 0, z)).below();
                if (!l.getFluidState(p).isEmpty()) water.add(p);
            }
        return water;
    }

    private static String winter(ServerLevel l, List<BlockPos> water) {
        int[][] seen = new int[5][3];
        for (BlockPos p : water) {
            FlowLayer.Entry e = Flows.entryAt(l, p);
            int k = e == null ? 0 : e.speed() < 8 ? 1 : e.speed() < 30 ? 2 : e.speed() < 48 ? 3 : 4;
            seen[k][0]++;
            if (l.getBlockState(p).is(Blocks.ICE)) seen[k][1]++;
            if (l.getBlockState(p).is(Blocks.FROSTED_ICE)) seen[k][2]++;
        }
        StringBuilder out = new StringBuilder();
        String[] names = {"unplanned", "still", "8 to 29", "30 to 47", "48 and up"};
        for (int k = 0; k < 5; k++) out.append(String.format("ICE %-10s water %5d, ice %5d, thin ice %5d%n", names[k], seen[k][0], seen[k][1], seen[k][2]));
        if (seen[4][0] < 500 || seen[4][1] + seen[4][2] + seen[3][1] + seen[2][1] > 0) throw new AssertionError("streams froze\n" + out);
        return out.toString();
    }

    /** Ice another mod left melts off the streams once, off the lake never, and ice placed after that stays. */
    private static void oldIce(ClientGameTestContext ctx, TestServerContext server, List<BlockPos> water) {
        List<BlockPos> moving = server.computeOnServer(m -> water.stream().filter(p -> {
            FlowLayer.Entry e = Flows.entryAt(m.overworld(), p);
            return e != null && e.speed() >= 8 && m.overworld().getFluidState(p).isSource();
        }).toList());
        int lake = ice(server, water);
        server.runOnServer(m -> {
            for (BlockPos p : moving) {
                m.overworld().setBlock(p, Blocks.ICE.defaultBlockState(), 2);
                m.overworld().getChunkAt(p).removeAttached(AttachmentRegistryImpl.get(RiversAndStreams.id("ice_cleared")));
            }
        });
        snow(ctx, server, water, 150);
        int left = ice(server, moving), after = ice(server, water);
        server.runOnServer(m -> moving.forEach(p -> m.overworld().setBlock(p, Blocks.ICE.defaultBlockState(), 2)));
        snow(ctx, server, water, 20);
        int kept = ice(server, moving);
        System.out.printf("ICE old ice on %d moving blocks, %d left; lake ice %d before, %d after; placed later, %d kept%n", moving.size(), left, lake, after, kept);
        if (left > 0 || after < lake || kept != moving.size()) throw new AssertionError("old ice");
        server.runOnServer(m -> moving.forEach(p -> m.overworld().setBlock(p, Blocks.WATER.defaultBlockState(), 2)));
    }

    private static void snow(ClientGameTestContext ctx, TestServerContext server, List<BlockPos> water, int ticks) {
        for (int t = 0; t < ticks; t++) {
            int from = t;
            server.runOnServer(m -> { for (int i = from % 7; i < water.size(); i += 7) m.overworld().tickPrecipitation(water.get(i)); });
            ctx.waitTick();
        }
    }

    private static int ice(TestServerContext server, List<BlockPos> water) {
        return server.computeOnServer(m -> (int) water.stream().filter(p -> m.overworld().getBlockState(p).is(Blocks.ICE)).count());
    }

    /** Drops items all over the streams: fastest and average speed in blocks per tick, how far one got, and the share over 4.5 blocks/s. */
    private static double[] ride(ClientGameTestContext ctx, TestServerContext server) {
        record Drop(ItemEntity item, Vec3 from) {}
        List<Drop> drops = server.computeOnServer(m -> {
            ServerLevel l = m.overworld();
            List<BlockPos> streams = new ArrayList<>();
            for (int x = X - R * 16; x < X + R * 16; x++)
                for (int z = Z - R * 16; z < Z + R * 16; z++) {
                    BlockPos p = l.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(x, 0, z)).below();
                    FlowLayer.Entry e = Flows.entryAt(l, p);
                    if (e != null && e.speed() >= 48 && l.getFluidState(p).isSource()) streams.add(p);
                }
            List<Drop> out = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                Vec3 at = Vec3.atCenterOf(streams.get(i * streams.size() / 120));
                ItemEntity item = new ItemEntity(l, at.x, at.y, at.z, new ItemStack(BuiltInRegistries.ITEM.byId(i + 1)), 0, 0, 0); // all different, so none merge
                l.addFreshEntity(item);
                out.add(new Drop(item, at));
            }
            return out;
        });
        double fastest = 0, sum = 0;
        int n = 0, over = 0;
        for (int t = 0; t < 200; t++) {
            ctx.waitTick();
            double[] speeds = server.computeOnServer(m -> drops.stream().filter(d -> d.item.isAlive() && d.item.isInWater())
                .mapToDouble(d -> d.item.getDeltaMovement().horizontalDistance()).toArray());
            for (double v : speeds) { fastest = Math.max(fastest, v); sum += v; n++; if (v * 20 > 4.5) over++; }
        }
        double far = server.computeOnServer(m -> drops.stream().mapToDouble(d -> d.item.position().distanceTo(d.from)).max().orElse(0));
        return new double[] {fastest, sum / Math.max(1, n), far, over / (double) Math.max(1, n)};
    }
}
