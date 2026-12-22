package dev.legendaryspy.riversandstreams.fabric.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.RiverParticles;
import dev.legendaryspy.riversandstreams.fabric.Flows;

/**
 * Client-side life on planned rivers: particles driven by the flow layer, waterfall spray and ambient sound. Each tick
 * samples random surface columns near the camera instead of scanning, so the cost is fixed whatever the river size.
 */
public final class RiverLife {
    private RiverLife() {}

    static final RandomSource RANDOM = new XoroshiroRandomSource(System.nanoTime());

    /** Random columns sampled per tick, in a square of {@link #RADIUS} around the camera. */
    static final int SAMPLES = 600;
    static final int RADIUS = 16;
    /** Expected samples per surface column per tick, to turn sample hits back into column counts. */
    static final float HITS_PER_COLUMN = SAMPLES / (float) ((2 * RADIUS + 1) * (2 * RADIUS + 1));
    private static final int MAX_PARTICLES = 1000;
    /** Share of the particle budget the waterfall spray may take before the surface sampler runs. */
    private static final float SPRAY_SHARE = 0.6f;
    /** Full rain halves everything: rain already splashes the surface. */
    private static final float RAIN_CUT = 0.5f;

    // Particles per sample hit (a column is hit about HITS_PER_COLUMN = 0.55 times a tick); v is speed / 255.
    /** Slower water, lakes and big old rivers, makes no sound and no foam. */
    private static final float QUIET = 0.12f;
    private static final float BUBBLE_RATE = 1.2f; // bubbles: BUBBLE_RATE * v^2 / 24 (about 0.14 per column per second at half speed)
    private static final float DRIFT_RATE = 0.03f; // surface flecks on slow water (v < 0.5)
    private static final float WHITE_RATE = 0.3f;  // white water: WHITE_RATE * (2v - 1)^2 for v > 0.5
    private static final float EDGE_RATE = 0.5f;      // per bank beside it: EDGE_RATE * v^2 / 8
    private static final float OBSTACLE_RATE = 0.25f; // downstream block solid: OBSTACLE_RATE * v
    /** Share of white water that throws up a blue drop as well. */
    private static final float DROP_SHARE = 0.2f;
    /** Above this v a column counts as rapid for sound, as does a bend, shear or obstacle downstream. */
    static final float RAPID_SPEED = 0.6f;

    /** Unit flow vectors by direction, in 256ths of a turn from +x toward +z. */
    static final float[] COS = new float[256], SIN = new float[256];
    static {
        for (int d = 0; d < 256; d++) {
            COS[d] = (float) Math.cos(d * Math.PI / 128);
            SIN[d] = (float) Math.sin(d * Math.PI / 128);
        }
    }

    private static final int[] SIDE_X = {1, -1, 0, 0}, SIDE_Z = {0, 0, 1, -1};
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    /** The up to 3x3 chunks the sample square covers, with their flow layers (null where there is no plan). */
    private static final LevelChunk[] CHUNKS = new LevelChunk[9];
    private static final FlowLayer[] LAYERS = new FlowLayer[9];

    private static @Nullable ClientLevel lastLevel;
    private static Minecraft mc;
    /** Particles still allowed this tick, and the multiplier on every spawn chance (settings and rain). */
    private static int budget;
    static float rate;

    public static void register() {
        mc = Minecraft.getInstance();
        CurrentParticle.register();
        MistParticle.register();
        ClientTickEvents.END_CLIENT_TICK.register(RiverLife::tick);
        // A current given to an old chunk after it was drawn shows once its water is drawn again.
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> chunk.onAttachedSet(Flows.LAYER).register((before, now) -> {
            int cx = chunk.getPos().x(), cz = chunk.getPos().z();
            if (before == null && now != null) level.setSectionRangeDirty(cx, level.getMinSectionY(), cz, cx, level.getMaxSectionY(), cz);
        }));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> Waterfalls.forget(chunk.getPos().x(), chunk.getPos().z()));
    }

    private static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level != lastLevel) {
            lastLevel = level;
            Waterfalls.clear();
            RiverSounds.clear();
        }
        if (level == null || client.isPaused()) return;
        Camera camera = client.gameRenderer.mainCamera();
        if (!camera.isInitialized()) return;
        Vec3 eye = camera.position();

        ParticleStatus particles = client.options.particles().get();
        float setting = particles == ParticleStatus.ALL ? 1 : particles == ParticleStatus.DECREASED ? 0.5f : 0;
        rate = setting * (1 - RAIN_CUT * level.getRainLevel(1));
        int total = (int) (MAX_PARTICLES * rate), surfaceShare = total - (int) (total * SPRAY_SHARE);
        budget = total - surfaceShare;
        Waterfalls.tick(level, eye);
        budget += surfaceShare; // plus whatever the spray left
        sample(level, eye);
        RiverSounds.tick(client.getSoundManager(), eye);
    }

    /** Samples surface columns around the camera; skips everything when no chunk in reach has a plan. */
    private static void sample(ClientLevel level, Vec3 eye) {
        int ex = (int) Math.floor(eye.x), ey = (int) Math.floor(eye.y), ez = (int) Math.floor(eye.z);
        int c0x = (ex - RADIUS) >> 4, c0z = (ez - RADIUS) >> 4;
        boolean any = false;
        for (int i = 0; i < 9; i++) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(c0x + i % 3, c0z + i / 3);
            FlowLayer layer = chunk == null ? null : chunk.getAttached(Flows.LAYER);
            if (layer != null && layer.isEmpty()) layer = null;
            CHUNKS[i] = chunk;
            LAYERS[i] = layer;
            any |= layer != null;
        }
        if (!any) return;

        int span = 2 * RADIUS + 1;
        for (int s = 0; s < SAMPLES; s++) {
            int x = ex - RADIUS + RANDOM.nextInt(span), z = ez - RADIUS + RANDOM.nextInt(span);
            int i = ((x >> 4) - c0x) + 3 * ((z >> 4) - c0z);
            FlowLayer layer = LAYERS[i];
            if (layer == null) continue;
            // The topmost water or motion-blocking block, seeing through leaves: open water has nothing above it.
            int y = CHUNKS[i].getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (y < ey - RADIUS || y > ey + RADIUS) continue;
            FluidState fluid = CHUNKS[i].getFluidState(x, y, z);
            if (!fluid.is(Fluids.WATER) || fluid.isFalling()) continue;
            FlowLayer.Entry e = layer.flowAt(x, y, z);
            if (e == null || e.speed() == 0) continue;
            surface(level, x, y, z, y + fluid.getOwnHeight(), e);
        }
    }

    /** One sampled surface column with a planned current: sound statistics, then particles. */
    private static void surface(ClientLevel level, int x, int y, int z, double top, FlowLayer.Entry e) {
        float v = e.speed() / 255f;
        if (v < QUIET) return;
        int d = e.dir();
        float dx = COS[d], dz = SIN[d];

        // The block the current runs into: a solid one is an obstacle, a planned one turning away is a bend.
        int sx = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 1 : -1) : 0, sz = sx == 0 ? (dz > 0 ? 1 : -1) : 0;
        POS.set(x + sx, y, z + sz);
        BlockState ahead = level.getBlockState(POS);
        boolean obstacle = isBank(level, ahead);
        boolean bend = !obstacle && diverges(level, d, 0.5f);
        RiverSounds.addColumn(x + 0.5, top, z + 0.5, obstacle || bend || v >= RAPID_SPEED);

        if (budget <= 0) return;

        // Bubbles and foam ride the current themselves (CurrentParticle); the velocity given here is ignored.
        for (int n = count(BUBBLE_RATE * v * v / 24); n > 0; n--)
            add(RiverParticles.BUBBLE, x + RANDOM.nextDouble(), top - 0.2 - RANDOM.nextDouble() * 0.5, z + RANDOM.nextDouble(),
                0, 0, 0);
        if (v < 0.5f && RANDOM.nextFloat() < DRIFT_RATE * rate)
            add(RiverParticles.FOAM, x + RANDOM.nextDouble(), top + 0.02, z + RANDOM.nextDouble(), 0, 0, 0);
        if (v > 0.5f) {
            float w = 2 * v - 1;
            for (int n = count(WHITE_RATE * w * w); n > 0; n--) {
                double px = x + RANDOM.nextDouble(), pz = z + RANDOM.nextDouble();
                add(RiverParticles.FOAM, px, top + 0.02, pz, 0, 0, 0);
                if (RANDOM.nextFloat() >= DROP_SHARE) continue;
                // A splash with no vertical speed hops 0.1 up and keeps the horizontal speed given.
                add(ParticleTypes.SPLASH, px, top, pz,
                    dx * 0.08 * v + RANDOM.nextGaussian() * 0.03, 0, dz * 0.08 * v + RANDOM.nextGaussian() * 0.03);
            }
        }

        // Banks: roll first, so the neighbour lookup only happens for the rare spawn.
        float edge = EDGE_RATE * v * v / 8 * rate;
        for (int k = 0; k < 4; k++) {
            if (RANDOM.nextFloat() >= edge) continue;
            int ox = SIDE_X[k], oz = SIDE_Z[k];
            POS.set(x + ox, y, z + oz);
            if (!isBank(level, level.getBlockState(POS))) continue;
            double along = RANDOM.nextDouble();
            double fx = x + 0.5 + ox * 0.48 + (ox == 0 ? along - 0.5 : 0), fz = z + 0.5 + oz * 0.48 + (oz == 0 ? along - 0.5 : 0);
            add(ParticleTypes.SPLASH, fx, top, fz, -ox * 0.04 + dx * 0.04 * v, 0, -oz * 0.04 + dz * 0.04 * v);
        }

        if (obstacle && RANDOM.nextFloat() < OBSTACLE_RATE * v * rate) {
            for (int n = 2 + RANDOM.nextInt(2); n > 0; n--) {
                double along = RANDOM.nextDouble() - 0.5;
                add(ParticleTypes.SPLASH, x + 0.5 + sx * 0.45 + (sx == 0 ? along : 0), top, z + 0.5 + sz * 0.45 + (sz == 0 ? along : 0),
                    -sx * 0.06 + RANDOM.nextGaussian() * 0.03, 0, -sz * 0.06 + RANDOM.nextGaussian() * 0.03);
            }
        }
    }

    /** A dry block with collision, which the current breaks against. */
    private static boolean isBank(ClientLevel level, BlockState state) {
        return state.getFluidState().isEmpty() && !state.getCollisionShape(level, POS).isEmpty();
    }

    /** Whether the planned water at {@link #POS} flows at an angle whose cosine to {@code dir} is below {@code cos}. */
    private static boolean diverges(ClientLevel level, int dir, float cos) {
        if (!level.getFluidState(POS).is(Fluids.WATER)) return false;
        FlowLayer.Entry n = Flows.entryAt(level, POS);
        return n != null && n.speed() > 0 && COS[(n.dir() - dir) & 255] < cos;
    }

    /** A whole number of spawns with the given expectation, scaled by {@link #rate}. */
    static int count(float expected) {
        float c = expected * rate;
        int n = (int) c;
        return RANDOM.nextFloat() < c - n ? n + 1 : n;
    }

    /** Spawns a particle directly in the engine (no 32 block cull) while the tick's budget lasts. */
    static @Nullable Particle add(ParticleOptions type, double x, double y, double z, double xa, double ya, double za) {
        if (budget <= 0) return null;
        budget--;
        return mc.particleEngine.createParticle(type, x, y, z, xa, ya, za);
    }
}
