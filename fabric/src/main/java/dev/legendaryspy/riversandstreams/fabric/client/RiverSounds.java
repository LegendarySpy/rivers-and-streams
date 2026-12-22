package dev.legendaryspy.riversandstreams.fabric.client;

import java.util.Arrays;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/**
 * River ambience from vanilla sounds. Sampled surface columns (gentle or rapid) and waterfall feet are binned into
 * 8 block cells for a second; then each class gets a few voices at its loudest clusters, at least
 * {@link #SPACING} apart, whose volume grows by 1.5 dB per doubling of the water behind them. Voices replay short
 * positional one-shots on a jittered interval: sparse babbling for gentle water, overlapping for rapids and falls.
 */
final class RiverSounds {
    private RiverSounds() {}

    private static final int GENTLE = 0, RAPID = 1, FALL = 2, CLASSES = 3;
    private static final int WINDOW = 20; // ticks of statistics behind each voice placement
    private static final int CELL = 8, GRID = 9; // 72 blocks: the sample square and the waterfall sound reach
    private static final double SPACING = 13;

    private static final int[] VOICES = {2, 3, 2};
    /** Below this a cluster stays silent: columns for surface classes, summed fall height for falls. */
    private static final float[] MIN_AMOUNT = {4, 3, 2};
    /** Amount at which a voice plays at {@link #VOLUME}. */
    private static final float[] REFERENCE = {16, 16, 8};
    private static final float[] VOLUME = {0.2f, 0.35f, 1};
    /** Above 1 a sound is not louder but carries farther, 16 blocks per 1: a big fall is heard before it is seen. */
    private static final float[] MAX_VOLUME = {1, 1, 2.25f};
    /** 1.5 dB per doubling: gain = (amount / reference)^(1.5 / (20 log10 2)). */
    private static final double LOUDNESS = 1.5 / (20 * Math.log10(2));
    /** Clip lengths at pitch 1 in ticks: liquid/water.ogg is 2.58 s, the rain clips about 2.05 s. */
    private static final float WATER_TICKS = 52, RAIN_TICKS = 41;

    private static final int CELLS = GRID * GRID;
    private static final float[] W = new float[CLASSES * CELLS], SX = new float[CLASSES * CELLS],
        SY = new float[CLASSES * CELLS], SZ = new float[CLASSES * CELLS];
    private static final boolean[] USED = new boolean[CELLS];
    private static int originX, originZ, windowTicks, now;

    private static final int SLOTS = 3;
    private static final boolean[] ACTIVE = new boolean[CLASSES * SLOTS];
    private static final double[] VX = new double[CLASSES * SLOTS], VY = new double[CLASSES * SLOTS], VZ = new double[CLASSES * SLOTS];
    private static final float[] AMOUNT = new float[CLASSES * SLOTS];
    private static final int[] NEXT = new int[CLASSES * SLOTS];

    static void clear() {
        Arrays.fill(W, 0);
        Arrays.fill(ACTIVE, false);
        windowTicks = WINDOW; // place (nothing) and re-center on the first tick
    }

    static void addColumn(double x, double y, double z, boolean rapid) { add(rapid ? RAPID : GENTLE, x, y, z, 1); }

    static void addFall(double x, double y, double z, int height) { add(FALL, x, y, z, height); }

    private static void add(int c, double x, double y, double z, float w) {
        int gx = (int) Math.floor(x / CELL) - originX, gz = (int) Math.floor(z / CELL) - originZ;
        if (gx < 0 || gz < 0 || gx >= GRID || gz >= GRID) return;
        int i = c * CELLS + gz * GRID + gx;
        W[i] += w;
        SX[i] += (float) x * w;
        SY[i] += (float) y * w;
        SZ[i] += (float) z * w;
    }

    static void tick(SoundManager sounds, Vec3 eye) {
        now++;
        if (++windowTicks >= WINDOW) {
            for (int c = 0; c < CLASSES; c++) place(c);
            Arrays.fill(W, 0);
            Arrays.fill(SX, 0);
            Arrays.fill(SY, 0);
            Arrays.fill(SZ, 0);
            originX = (int) Math.floor(eye.x / CELL) - GRID / 2;
            originZ = (int) Math.floor(eye.z / CELL) - GRID / 2;
            windowTicks = 0;
        }
        for (int v = 0; v < CLASSES * SLOTS; v++)
            if (ACTIVE[v] && now >= NEXT[v]) play(sounds, v);
    }

    /** Greedy clustering: the heaviest unused cell seeds a voice and absorbs its class's cells within SPACING. */
    private static void place(int c) {
        float toAmount = c == FALL ? 1f / WINDOW : 1f / (WINDOW * RiverLife.HITS_PER_COLUMN);
        Arrays.fill(USED, false);
        int base = c * CELLS, voices = 0;
        while (voices < VOICES[c]) {
            int seed = -1;
            for (int k = 0; k < CELLS; k++)
                if (!USED[k] && W[base + k] > 0 && (seed < 0 || W[base + k] > W[base + seed])) seed = k;
            if (seed < 0) break;
            float w = W[base + seed];
            double ax = SX[base + seed] / w, az = SZ[base + seed] / w;
            float sum = 0, sx = 0, sy = 0, sz = 0;
            for (int k = 0; k < CELLS; k++) {
                int i = base + k;
                if (USED[k] || W[i] <= 0) continue;
                double dx = SX[i] / W[i] - ax, dz = SZ[i] / W[i] - az;
                if (dx * dx + dz * dz > SPACING * SPACING) continue;
                USED[k] = true;
                sum += W[i];
                sx += SX[i];
                sy += SY[i];
                sz += SZ[i];
            }
            float amount = sum * toAmount;
            if (amount < MIN_AMOUNT[c]) continue;
            double x = sx / sum, y = sy / sum, z = sz / sum;
            // A cluster that ended up too close to an earlier voice makes that one louder instead.
            int near = -1;
            for (int v = 0; v < voices; v++) {
                int s = c * SLOTS + v;
                if ((VX[s] - x) * (VX[s] - x) + (VZ[s] - z) * (VZ[s] - z) < SPACING * SPACING) near = s;
            }
            if (near >= 0) {
                AMOUNT[near] += amount;
                continue;
            }
            int s = c * SLOTS + voices++;
            if (!ACTIVE[s]) NEXT[s] = now + RiverLife.RANDOM.nextInt(WINDOW); // desynchronize fresh voices
            ACTIVE[s] = true;
            VX[s] = x;
            VY[s] = y;
            VZ[s] = z;
            AMOUNT[s] = amount;
        }
        for (int v = voices; v < SLOTS; v++) ACTIVE[c * SLOTS + v] = false;
    }

    private static void play(SoundManager sounds, int s) {
        int c = s / SLOTS;
        float volume = (float) Math.min(MAX_VOLUME[c], VOLUME[c] * Math.pow(AMOUNT[s] / REFERENCE[c], LOUDNESS));
        float r = RiverLife.RANDOM.nextFloat(), pitch, ticks;
        SoundEvent sound;
        if (c == FALL) {
            // Low-pitched rain reads as the roar of falling water; bigger falls sit lower.
            sound = SoundEvents.WEATHER_RAIN;
            pitch = 0.75f - 0.2f * Math.min(1, AMOUNT[s] / 32) + 0.08f * r;
            ticks = RAIN_TICKS / pitch * (0.5f + 0.2f * RiverLife.RANDOM.nextFloat());
        } else if (c == RAPID) {
            sound = SoundEvents.WATER_AMBIENT;
            pitch = 0.75f + 0.2f * r;
            ticks = WATER_TICKS / pitch * (0.55f + 0.25f * RiverLife.RANDOM.nextFloat());
        } else {
            sound = SoundEvents.WATER_AMBIENT;
            pitch = 1 + 0.4f * r;
            ticks = WATER_TICKS / pitch * (1.2f + 1.3f * RiverLife.RANDOM.nextFloat());
        }
        sounds.play(new SimpleSoundInstance(sound, SoundSource.AMBIENT, volume, pitch, RiverLife.RANDOM, VX[s], VY[s], VZ[s]));
        NEXT[s] = now + Math.max(1, (int) ticks);
    }
}
