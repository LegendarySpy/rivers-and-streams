package dev.legendaryspy.riversandstreams.core.fluid;

/**
 * Outcome of {@link WaterSim#simulate}.
 *
 * @param changed        patch cells whose block differs from the start
 * @param steps          tick batches run (one batch is one vanilla water tick delay, 5 game ticks)
 * @param ticks          water ticks run
 * @param converged      no tick was pending when the run stopped
 * @param outsideSpreads times water tried to spread into a cell outside the patch (never written). Non-zero means
 *                       the patch was too small or the water is not contained; check with
 *                       {@link WaterSim#countUnstable}.
 */
public record SimResult(int changed, int steps, int ticks, boolean converged, int outsideSpreads) {}
