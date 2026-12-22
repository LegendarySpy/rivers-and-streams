package dev.legendaryspy.riversandstreams.core.channel;

/**
 * A reach's channel axis resampled at 1-block spacing, with per-sample hydraulics.
 * Coordinates are block-space floats (column centers at +0.5).
 */
public final class Centerline {
    public final int size;
    public final float[] x, z, tx, tz;
    /** Discharge, width, bed depth (blocks), velocity (blocks per tick scale), and water surface W per sample. */
    public final float[] q, width, velocity;
    /**
     * Signed bend strength in [-1, 1]: curvature times width, smoothed. Positive turns toward the +90 degree side of
     * the tangent (the side that is then the inner bank).
     */
    public final float[] bend;
    public final int[] depth, level, ceiling;
    /** Window cell each sample came from (nearest routing cell). */
    public final int[] cell;

    public Centerline(int size) {
        this.size = size;
        x = new float[size]; z = new float[size]; tx = new float[size]; tz = new float[size];
        q = new float[size]; width = new float[size]; velocity = new float[size]; bend = new float[size];
        depth = new int[size]; level = new int[size]; ceiling = new int[size]; cell = new int[size];
    }
}
