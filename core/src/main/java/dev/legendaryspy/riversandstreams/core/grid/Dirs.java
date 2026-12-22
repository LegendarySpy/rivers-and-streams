package dev.legendaryspy.riversandstreams.core.grid;

/** Neighbour offsets. Indices 0..3 are the 4-neighbours (E, W, S, N), 4..7 the diagonals. */
public final class Dirs {
    private Dirs() {}

    public static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    public static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    public static final double[] LEN = {1, 1, 1, 1, Math.sqrt(2), Math.sqrt(2), Math.sqrt(2), Math.sqrt(2)};
    public static final byte NONE = -1;

    public static int opposite(int d) { return d < 4 ? d ^ 1 : 11 - d; }
}
