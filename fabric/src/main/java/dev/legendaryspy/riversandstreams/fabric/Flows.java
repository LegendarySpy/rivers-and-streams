package dev.legendaryspy.riversandstreams.fabric;

import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import java.nio.ByteBuffer;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.flow.FlowCodec;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;

/** The flow layer: a chunk attachment, saved with the chunk and synced to clients, and its lookup. */
public final class Flows {
    private Flows() {}

    private static final Codec<FlowLayer> CODEC = Codec.BYTE_BUFFER.xmap(
        b -> { byte[] a = new byte[b.remaining()]; b.duplicate().get(a); return FlowCodec.decode(a); },
        l -> ByteBuffer.wrap(FlowCodec.encode(l)));
    private static final StreamCodec<ByteBuf, FlowLayer> STREAM =
        ByteBufCodecs.BYTE_ARRAY.map(FlowCodec::decode, FlowCodec::encode);

    public static final AttachmentType<FlowLayer> LAYER = AttachmentRegistry.create(RiversAndStreams.id("flow"),
        b -> b.persistent(CODEC).syncWith(STREAM, Flows::live));

    /**
     * Whether the chunk is live on the server, which it is when it is sent to a player. The layer is set once, during
     * generation, and copied while the live chunk is built: syncing then reaches clients that do not have the chunk yet.
     */
    private static boolean live(AttachmentTarget target, ServerPlayer player) {
        return target instanceof LevelChunk chunk
            && player.level().getChunkSource().getChunkNow(chunk.getPos().x(), chunk.getPos().z()) == chunk;
    }

    /** The client's level, for lookups from render threads whose block getter is a section snapshot. */
    static volatile @Nullable Supplier<@Nullable Level> clientLevel;

    static void register() {} // loads the class, registering the attachment

    /** Push at the fastest planned current, relative to vanilla's. */
    private static final double MAX_PUSH = 1.5;
    /** Planned speed from which water pushes like vanilla's; lakes and big rivers are slower. */
    static final int BRISK = 48;
    /** Push under which water is drawn with the slow texture. */
    public static final double SLOW = 0.95;

    /**
     * The planned current at a water block, or null where vanilla decides: zero in still water, otherwise a vector
     * along the flow whose length is the push relative to vanilla, up to {@link #MAX_PUSH} with the planned speed.
     * The renderer only reads its angle.
     */
    public static @Nullable Vec3 flowAt(BlockGetter getter, BlockPos pos) {
        FlowLayer.Entry e = entryAt(getter, pos);
        // Water that has joined the river, where a player opened its bank, runs with it.
        if (e == null) e = beside(getter, pos);
        if (e == null) return null;
        if (e.speed() == 0) return Vec3.ZERO;
        double a = e.radians(), push = push(e);
        return new Vec3(Math.cos(a) * push, 0, Math.sin(a) * push);
    }

    /** Blocks per tick of the water itself where it pushes like vanilla's: the pace a drifting boat settles at. */
    private static final double PACE = 0.14;

    /**
     * A river's impulse on anything but a player, from vanilla's: {@code strength} times as strong. Drifting things
     * never go faster than the water itself: vanilla's push has no end, which its eight block streams hide, so items,
     * which water hardly slows, would gain speed all the way down a river. Water outside rivers stays vanilla's.
     */
    public static Vec3 carry(Entity entity, Vec3 vanilla, double strength) {
        FlowLayer.Entry e = riverAt(entity.level(), entity.blockPosition());
        if (e == null) return vanilla;
        Vec3 impulse = vanilla.scale(strength);
        // Mobs swim and rowed boats are rowed.
        if (entity instanceof LivingEntity || entity.getControllingPassenger() != null) return impulse;
        Vec3 v = entity.getDeltaMovement(), next = v.add(impulse);
        double speed = next.horizontalDistance(), most = Math.max(PACE * push(e), v.horizontalDistance());
        if (speed <= most) return impulse;
        // Turned without gaining speed, so bends and joins don't add one current to another.
        double keep = most / speed;
        return new Vec3(next.x * keep - v.x, impulse.y, next.z * keep - v.z);
    }

    /** The river at a block, below it, where floating things bob and spilled water runs over it, or beside it. */
    private static FlowLayer.@Nullable Entry riverAt(Level level, BlockPos pos) {
        FlowLayer.Entry e = entryAt(level, pos);
        for (int k = 1; e == null && k <= 3; k++) {
            e = entryAt(level, pos.below(k));
            if (level.getFluidState(pos.below(k)).isEmpty()) break;
        }
        return e != null ? e : beside(level, pos);
    }

    private static FlowLayer.@Nullable Entry beside(BlockGetter getter, BlockPos pos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            FlowLayer.Entry e = entryAt(getter, pos.relative(d));
            if (e != null) return e;
        }
        return null;
    }

    /** Push relative to vanilla's. */
    private static double push(FlowLayer.Entry e) {
        return e.speed() < BRISK ? 0.9 * e.speed() / BRISK : 1 + (MAX_PUSH - 1) * e.speed() / 255.0;
    }

    /** Whether a block is running water above a planned surface, which vanilla would turn into a source between two others. */
    public static boolean aboveSurface(BlockGetter getter, BlockPos pos) {
        FlowLayer.Entry e = entryAt(getter, pos);
        return e != null && pos.getY() > e.level();
    }

    /** The planned flow entry covering a block, or null where there is no plan. */
    public static FlowLayer.@Nullable Entry entryAt(BlockGetter getter, BlockPos pos) {
        Level level;
        if (getter instanceof Level l) level = l;
        else if (getter instanceof ServerLevelAccessor) return null; // world generation: no entities, no rendering
        else {
            Supplier<@Nullable Level> client = clientLevel;
            level = client == null ? null : client.get();
        }
        if (level == null) return null;
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return null;
        FlowLayer layer = chunk.getAttached(LAYER);
        return layer == null ? null : layer.flowAt(pos.getX(), pos.getY(), pos.getZ());
    }
}
