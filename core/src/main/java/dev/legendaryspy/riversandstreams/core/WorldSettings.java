package dev.legendaryspy.riversandstreams.core;

/**
 * How much water a world gets, fixed when it is created. 1 is the tuned look.
 *
 * @param streams  how many streams there are
 * @param width    how wide rivers grow
 * @param maxWidth widest a river gets, in blocks
 * @param lakes    how many lakes and ponds; 0 for none
 * @param bends    how far rivers swing from side to side; 0 follows the valley line
 */
public record WorldSettings(double streams, double width, int maxWidth, double lakes, double bends) {
    public static final double MIN_STREAMS = 0.25, MAX_STREAMS = 2, MIN_WIDTH = 0.5, MAX_WIDTH = 2, MAX_LAKES = 2, MAX_BENDS = 2;
    public static final int NARROWEST = 6, WIDEST = 32;

    /** Keeps hand-edited values inside what the planner supports. */
    public WorldSettings {
        streams = Math.clamp(streams, MIN_STREAMS, MAX_STREAMS);
        width = Math.clamp(width, MIN_WIDTH, MAX_WIDTH);
        maxWidth = Math.clamp(maxWidth, NARROWEST, WIDEST);
        lakes = Math.clamp(lakes, 0, MAX_LAKES);
        bends = Math.clamp(bends, 0, MAX_BENDS);
    }

    public static WorldSettings defaults() { return new WorldSettings(1, 1, WIDEST, 1, 1); }
}
