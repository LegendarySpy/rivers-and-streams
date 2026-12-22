package dev.legendaryspy.riversandstreams.core.plan;

/**
 * A stream crossing a region border. The crossing is between column {@code (ax, az)} on the
 * upstream region's side and {@code (bx, bz)} on the downstream side, 4-adjacent. Both regions compute the same pin
 * from exact heights in a narrow band, so neither needs the other's plan.
 *
 * @param tx, tz  unit tangent along the border (the cross-section direction), one of the axes
 * @param halfWidth cross-section half width r: the pin section covers offsets -r..r along the tangent
 * @param level   W_pin, the water surface both sides use at the crossing
 * @param discharge Q at the crossing, from the coarse level
 */
public record Pin(int ax, int az, int bx, int bz, int tx, int tz, int halfWidth, int level, double discharge,
                  long upstreamRegion, long downstreamRegion) {
    public int nx() { return bx - ax; }
    public int nz() { return bz - az; }
}
