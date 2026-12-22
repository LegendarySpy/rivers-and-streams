package dev.legendaryspy.riversandstreams.fabric.client;

import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.Flows;
import dev.legendaryspy.riversandstreams.fabric.RiverParticles;

/**
 * Waterfall feet: the water or ground under a falling column of at least {@link #MIN_HEIGHT} blocks.
 * A few chunks are rescanned per tick, walking down each flow entry from its top, so the cache of feet around the
 * camera refreshes about once a second; every tick each foot sprays mist and droplets.
 */
final class Waterfalls {
    private Waterfalls() {}

    private static final int RADIUS = 5; // chunks, so feet are tracked to about 80 blocks
    private static final int SIDE = 2 * RADIUS + 1;
    private static final int CHUNKS_PER_TICK = 6; // a full sweep of the 121 chunks takes 20 ticks
    private static final int MIN_HEIGHT = 3, MAX_HEIGHT = 64;
    private static final double MAX_DISTANCE = 80;
    /** Full detail inside; beyond, fewer and larger puffs (count by (NEAR / d)^2, size by d / NEAR). */
    private static final double NEAR = 24;
    private static final float MAX_SCALE = 4;
    /** Feet closer than this feed the waterfall sound voices. */
    private static final double SOUND_DISTANCE = 36;

    // A toroidal cache: chunk (x, z) lives in slot (x mod SIDE, z mod SIDE), so the chunks in reach never collide.
    private static final int[] CX = new int[SIDE * SIDE], CZ = new int[SIDE * SIDE], COUNTS = new int[SIDE * SIDE];
    private static final boolean[] VALID = new boolean[SIDE * SIDE];
    /** Per slot, x, y, z of the foot block, the fall height h and its open sides (a bit per {@link #SIDES}), {@link #INTS} per foot. */
    private static final int[][] FEET = new int[SIDE * SIDE][];
    private static final int INTS = 5;
    private static final Direction[] SIDES = {Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static int cursor;

    static void clear() {
        Arrays.fill(VALID, false);
        Arrays.fill(COUNTS, 0);
    }

    static void forget(int cx, int cz) {
        int s = slot(cx, cz);
        if (CX[s] == cx && CZ[s] == cz) VALID[s] = false;
    }

    private static int slot(int cx, int cz) { return Math.floorMod(cx, SIDE) * SIDE + Math.floorMod(cz, SIDE); }

    static void tick(ClientLevel level, Vec3 eye) {
        int ccx = (int) Math.floor(eye.x) >> 4, ccz = (int) Math.floor(eye.z) >> 4;
        for (int k = 0; k < CHUNKS_PER_TICK; k++) {
            int i = cursor;
            cursor = (cursor + 1) % (SIDE * SIDE);
            scan(level, ccx - RADIUS + i % SIDE, ccz - RADIUS + i / SIDE);
        }

        for (int s = 0; s < SIDE * SIDE; s++) {
            if (!VALID[s] || COUNTS[s] == 0 || Math.abs(CX[s] - ccx) > RADIUS || Math.abs(CZ[s] - ccz) > RADIUS) continue;
            int[] feet = FEET[s];
            for (int f = 0; f < COUNTS[s] * INTS; f += INTS) {
                double x = feet[f] + 0.5, top = feet[f + 1] + 1, z = feet[f + 2] + 0.5;
                int h = feet[f + 3];
                double dist = Math.sqrt((x - eye.x) * (x - eye.x) + (top - eye.y) * (top - eye.y) + (z - eye.z) * (z - eye.z));
                if (dist > MAX_DISTANCE) continue;
                if (dist < SOUND_DISTANCE) RiverSounds.addFall(x, top, z, h);
                if (feet[f + 4] != 0) spray(x, top, z, h, feet[f + 4], dist);
            }
        }
    }

    private static void scan(ClientLevel level, int cx, int cz) {
        int s = slot(cx, cz);
        CX[s] = cx;
        CZ[s] = cz;
        COUNTS[s] = 0;
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        VALID[s] = chunk != null;
        FlowLayer layer = chunk == null ? null : chunk.getAttached(Flows.LAYER);
        if (layer == null || layer.isEmpty()) return;
        List<FlowLayer.Entry> entries = layer.entries();
        for (int k = 0; k < entries.size(); k++) {
            FlowLayer.Entry e = entries.get(k);
            int x = cx << 4 | e.x(), z = cz << 4 | e.z();
            // Down from just above the entry, which reaches up through water falling into it: a foot is where the falling ends.
            boolean falling = false;
            for (int y = e.maxY() + 1; y >= e.minY() - 1; y--) {
                FluidState f = chunk.getFluidState(x, y, z);
                boolean falls = f.is(Fluids.WATER) && f.isFalling();
                if (falling && !falls) record(s, level, chunk, x, y, z);
                falling = falls;
            }
        }
    }

    private static void record(int s, ClientLevel level, LevelChunk chunk, int x, int y, int z) {
        int h = 0;
        while (h < MAX_HEIGHT) {
            FluidState f = chunk.getFluidState(x, y + h + 1, z);
            if (!f.is(Fluids.WATER) || !f.isFalling()) break;
            h++;
        }
        if (h < MIN_HEIGHT) return;
        int n = COUNTS[s] * INTS;
        int[] feet = FEET[s];
        if (feet == null || feet.length < n + INTS) FEET[s] = feet = feet == null ? new int[8 * INTS] : Arrays.copyOf(feet, feet.length * 2);
        feet[n] = x;
        feet[n + 1] = y;
        feet[n + 2] = z;
        feet[n + 3] = h;
        int open = 0; // sides with neither rock nor more falling water, where the spray comes out
        for (int d = 0; d < SIDES.length; d++) {
            BlockState side = level.getBlockState(POS.set(x, y + 1, z).move(SIDES[d]));
            if (!side.getFluidState().isFalling() && side.getCollisionShape(level, POS).isEmpty()) open |= 1 << d;
        }
        feet[n + 4] = open;
        COUNTS[s]++;
    }

    private static void spray(double x, double top, double z, int h, int open, double dist) {
        float lod = dist <= NEAR ? 1 : (float) (NEAR * NEAR / (dist * dist));
        float scale = dist <= NEAR ? 1 : Math.min((float) (dist / NEAR), MAX_SCALE);
        boolean droplets = dist < 2 * NEAR; // splash drops are too small to see farther out
        double push = 0.02 + 0.002 * Math.min(h, 16);
        for (int n = RiverLife.count(Math.clamp(0.25F + 0.05F * h, 0.25F, 1.2F) * lod); n > 0; n--) {
            int d = RiverLife.RANDOM.nextInt(SIDES.length);
            while ((open >> d & 1) == 0) d = (d + 1) % SIDES.length;
            int ox = SIDES[d].getStepX(), oz = SIDES[d].getStepZ();
            double out = 0.6 + 0.4 * RiverLife.RANDOM.nextDouble(), along = 1.2 * (RiverLife.RANDOM.nextDouble() - 0.5);
            double px = x + ox * out + oz * along, pz = z + oz * out + ox * along;
            if (droplets && RiverLife.RANDOM.nextInt(3) == 0)
                RiverLife.add(ParticleTypes.SPLASH, px, top, pz, ox * 0.1 + RiverLife.RANDOM.nextGaussian() * 0.05, 0, oz * 0.1 + RiverLife.RANDOM.nextGaussian() * 0.05);
            double speed = push * (0.5 + RiverLife.RANDOM.nextDouble()), slip = push * (RiverLife.RANDOM.nextDouble() - 0.5);
            Particle p = RiverLife.add(RiverParticles.MIST, px, top + 0.1, pz,
                ox * speed + oz * slip, push * (1 + RiverLife.RANDOM.nextDouble()), oz * speed + ox * slip);
            if (p == null) return;
            if (scale > 1) p.scale(scale);
        }
    }
}
