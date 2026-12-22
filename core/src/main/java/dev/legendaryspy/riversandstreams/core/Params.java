package dev.legendaryspy.riversandstreams.core;

/**
 * Every internal constant of the planner, in one place, tuned in the lab.
 * World settings scale a few of them; see {@link #scaled}.
 */
public record Params(
    // Regions
    int regionSpacing, double regionJitter, int halo, int coarseCell, int coarseTile, int coarseWindowTiles,
    int regionFlowSteps, int borderMargin,
    // Hydrology
    double q0, double wetDry, double lMin, int capThin, int capRun,
    // Lakes
    int lakeMinArea, int lakeMinDepth, double qLakeFactor, double evaporation, int poolMinDepth, int maxLakeArea,
    // Channels
    double aW, double wMin, double wMax, double aD, int dMin, int dMax, double aV, double kS, double vMin, double vMax,
    double meanderK, double meanderAvailFrac, double meanderSlopeCut, int smoothPasses,
    int bankCutLimit, int bankMargin, double pinQFactor
) {
    public static Params defaults() {
        return new Params(
            1024, 0.5, 16, 32, 64, 2,
            8, 4,
            1500, 0.15, 48, 4, 6,
            64, 2, 2.0, 30, 2, 200_000,
            0.035, 3, 32, 0.28, 2, 7, 0.35, 8, 0.3, 1.6,
            2.0, 0.6, 0.15, 2,
            14, 3, 1.0
        );
    }

    /** Apply the world settings to the internal constants. */
    public Params scaled(WorldSettings s) {
        return new Params(
            regionSpacing, regionJitter, halo, coarseCell, coarseTile, coarseWindowTiles, regionFlowSteps, borderMargin,
            q0 / s.streams(), wetDry, lMin, capThin, capRun,
            s.lakes() <= 0 ? Integer.MAX_VALUE : (int) Math.round(lakeMinArea / s.lakes()), lakeMinDepth,
            s.lakes() <= 0 ? Double.MAX_VALUE : qLakeFactor / s.lakes(), evaporation, poolMinDepth, maxLakeArea,
            aW * s.width(), wMin, s.maxWidth(), aD, dMin, dMax, aV, kS, vMin, vMax,
            meanderK * s.bends(), meanderAvailFrac, meanderSlopeCut, smoothPasses,
            bankCutLimit, bankMargin, pinQFactor
        );
    }

    public double qLake() { return qLakeFactor * q0; }

    /** Copy with one constant changed by name (lab config files and sweeps). */
    public Params with(String name, double value) {
        var comps = Params.class.getRecordComponents();
        Object[] args = new Object[comps.length];
        boolean found = false;
        try {
            for (int k = 0; k < comps.length; k++) {
                Object v = comps[k].getAccessor().invoke(this);
                if (comps[k].getName().equals(name)) {
                    found = true;
                    v = comps[k].getType() == int.class ? (Object) (int) Math.round(value) : (Object) value;
                }
                args[k] = v;
            }
            if (!found) throw new IllegalArgumentException("unknown parameter " + name);
            Class<?>[] types = java.util.Arrays.stream(comps).map(java.lang.reflect.RecordComponent::getType).toArray(Class<?>[]::new);
            return Params.class.getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Apply "name = value" lines (blank lines and # comments ignored). */
    public Params withAll(java.util.Map<String, Double> overrides) {
        Params p = this;
        for (var e : new java.util.TreeMap<>(overrides).entrySet()) p = p.with(e.getKey(), e.getValue());
        return p;
    }
}
