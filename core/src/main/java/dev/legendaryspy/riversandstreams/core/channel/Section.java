package dev.legendaryspy.riversandstreams.core.channel;

/**
 * The channel cross section at one column: depth and speed as fractions of the reach's centerline values.
 *
 * <p>Straight reaches get a symmetric parabola. In a bend the deepest line (thalweg) shifts toward the outer bank,
 * the outer bank steepens into a cut bank and the inner bank flattens into a shallow point bar; the bend's pool is
 * deeper and the straight crossing between bends (riffle) shallower. Speed follows depth and is highest along the
 * outer thalweg.
 *
 * @param depthMul multiplies the centerline depth (about 0 at the banks, up to 1.35 in a tight bend's pool)
 * @param speedMul multiplies the centerline speed
 */
record Section(double depthMul, double speedMul) {
    /**
     * @param u    signed position across the channel, -1 and 1 at the banks, positive on the tangent's +90 side
     * @param bend signed bend strength in [-1, 1], positive turning toward the +90 side (so that side is inner)
     */
    static Section at(double u, double bend) {
        double b = Math.clamp(bend, -1, 1), ab = Math.abs(b);
        double u0 = -0.45 * b;                                  // thalweg, toward the outer bank
        double x = u >= u0 ? (u - u0) / (1 - u0) : (u - u0) / (1 + u0);
        boolean outer = Math.signum(x) == -Math.signum(b) && ab > 0;
        double e = outer ? 2 + 2.5 * ab : 2 - 0.9 * ab;       // steep cut bank, gentle bar
        double f = 1 - Math.pow(Math.min(1, Math.abs(x)), e);
        double pool = 0.8 + 0.55 * ab;                          // riffle at crossings, pool in bends
        double speed = (0.5 + 0.5 * f) * (1 - 0.25 * b * u);    // fastest on the outer thalweg
        return new Section(pool * f, Math.max(0.3, speed));
    }
}
