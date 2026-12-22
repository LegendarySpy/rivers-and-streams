package dev.legendaryspy.riversandstreams.fabric.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import dev.legendaryspy.riversandstreams.core.flow.FlowCodec;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/**
 * Multiplayer, with {@code riversandstreams.dedicated=true}: a dedicated server and a connected client. The client must hold
 * the server's flow layer for freshly generated chunks and for the same chunks after leaving and coming back, and an
 * item dropped in a river must be carried downstream.
 */
public final class DedicatedServer implements FabricClientGameTest {
    private static final int X = 7338, Z = 5512, R = 4; // the wide river of region 7,5 on seed 42

    @Override
    public void runTest(ClientGameTestContext ctx) {
        if (!Boolean.getBoolean("rivers.dedicated")) return;
        Properties p = new Properties();
        p.setProperty("level-seed", "42");
        p.setProperty("view-distance", "8");
        try (TestDedicatedServerContext server = ctx.worldBuilder().setUseConsistentSettings(false)
            .adjustSettings(w -> w.setSeed("42")).createServer(p); var connection = server.connect()) {
            server.runCommand("gamemode spectator @a");
            visit(ctx, server, X, Z);
            compare(ctx, server, "generated");
            server.runCommand("tp @a 0 120 0");
            ctx.waitFor(mc -> mc.level != null && !mc.level.getChunkSource().hasChunk(X >> 4, Z >> 4), 20 * 60);
            visit(ctx, server, X, Z);
            compare(ctx, server, "revisited");
            drift(ctx, server);
        }
    }

    private static void visit(ClientGameTestContext ctx, TestDedicatedServerContext server, int x, int z) {
        server.runCommand("tp @a " + x + " 120 " + z);
        ctx.waitFor(mc -> {
            if (mc.level == null) return false;
            for (int i = 0; i < (2 * R + 1) * (2 * R + 1); i++)
                if (!mc.level.getChunkSource().hasChunk((x >> 4) - R + i % (2 * R + 1), (z >> 4) - R + i / (2 * R + 1))) return false;
            return true;
        }, 20 * 120);
        ctx.waitTicks(20);
    }

    /** Encoded layers of the chunks around the river, null where there is none. */
    private static List<byte[]> layers(Level level) {
        List<byte[]> out = new ArrayList<>();
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow((X >> 4) + dx, (Z >> 4) + dz);
                FlowLayer layer = chunk == null ? null : chunk.getAttached(Flows.LAYER);
                out.add(layer == null ? null : FlowCodec.encode(layer));
            }
        return out;
    }

    private static void compare(ClientGameTestContext ctx, TestDedicatedServerContext server, String when) {
        List<byte[]> s = server.computeOnServer(m -> layers(m.overworld())), c = ctx.computeOnClient(mc -> layers(mc.level));
        int planned = 0, differ = 0;
        for (int i = 0; i < s.size(); i++) {
            if (s.get(i) != null) planned++;
            if (!Arrays.equals(s.get(i), c.get(i))) differ++;
        }
        System.out.println("DEDICATED " + when + ": " + planned + " chunks with flow, " + differ + " differ on the client");
        if (planned == 0 || differ > 0) throw new AssertionError("flow layer not synced (" + when + ")");
    }

    private static void drift(ClientGameTestContext ctx, TestDedicatedServerContext server) {
        double[] flow = new double[2];
        Vec3 from = server.computeOnServer(m -> {
            ServerLevel level = m.overworld();
            for (int x = X - 48; x < X + 48; x++)
                for (int z = Z - 48; z < Z + 48; z++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    FlowLayer layer = chunk == null ? null : chunk.getAttached(Flows.LAYER);
                    if (layer == null) continue;
                    for (FlowLayer.Entry e : layer.entries()) {
                        if (e.x() != (x & 15) || e.z() != (z & 15) || e.speed() < 60) continue;
                        BlockPos at = new BlockPos(x, e.maxY(), z);
                        boolean open = true; // 5 x 5 of source water around, so the item has room to move
                        for (BlockPos q : BlockPos.betweenClosed(at.offset(-2, 0, -2), at.offset(2, 0, 2)))
                            open &= level.getFluidState(q).is(Fluids.WATER) && level.getFluidState(q).isSource();
                        if (!open) continue;
                        flow[0] = Math.cos(e.radians());
                        flow[1] = Math.sin(e.radians());
                        ItemEntity item = new ItemEntity(level, x + 0.5, at.getY() + 0.6, z + 0.5, new ItemStack(Items.STICK), 0, 0, 0);
                        level.addFreshEntity(item);
                        return item.position();
                    }
                }
            throw new AssertionError("no open river water found");
        });
        ctx.waitTicks(40);
        Vec3 to = server.computeOnServer(m -> m.overworld().getEntities(EntityTypes.ITEM, e -> e.getItem().is(Items.STICK)).stream()
            .map(e -> e.position()).min((a, b) -> Double.compare(a.distanceToSqr(from), b.distanceToSqr(from))).orElseThrow());
        double along = (to.x - from.x) * flow[0] + (to.z - from.z) * flow[1];
        System.out.printf("DEDICATED item moved %.2f blocks downstream in 40 ticks%n", along);
        if (along < 0.3) throw new AssertionError("item was not carried by the current");
    }
}
