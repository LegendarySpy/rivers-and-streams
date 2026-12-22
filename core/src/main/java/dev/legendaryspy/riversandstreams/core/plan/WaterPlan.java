package dev.legendaryspy.riversandstreams.core.plan;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * The per-column index the carver reads: for every column the mod touches,
 * what it is and the levels that define it. Window-sized arrays; only columns owned by the region are meaningful.
 */
public final class WaterPlan {
    public static final byte NONE = 0, CHANNEL = 1, LAKE = 2, POOL = 3, BANK = 4;
    /** Water the world already had, given a current and nothing else. */
    public static final byte CURRENT = 5;

    public final Window window;
    public final byte[] kind;
    /** CHANNEL/LAKE/POOL: water surface W (topmost water block). BANK: the cut top (highest solid kept). */
    public final short[] level;
    /** Water columns: y of the bed (highest solid below the water). */
    public final short[] bed;
    /** Feature id: reach id for channels, lake id for lakes and pools, -1 otherwise. */
    public final int[] feature;
    /** Sample index along the reach for channel columns. */
    public final int[] sample;
    /** Flow layer: direction (angle / 256 turns), speed 0..255. */
    public final byte[] flowDir, flowSpeed;

    public WaterPlan(Window window) {
        this.window = window;
        int n = window.size();
        kind = new byte[n];
        level = new short[n];
        bed = new short[n];
        feature = new int[n];
        sample = new int[n];
        flowDir = new byte[n];
        flowSpeed = new byte[n];
        Arrays.fill(feature, -1);
        Arrays.fill(sample, -1);
    }

    public boolean isWater(int i) { return kind[i] == CHANNEL || kind[i] == LAKE || kind[i] == POOL; }
}
