package dev.legendaryspy.riversandstreams.core.terrain;

/**
 * Climate as the dimension's noise router computes it, at quart resolution (one quart = 4 x 4 columns) or a
 * multiple of it. Sample (i, j) is taken at quart (qx0 + i * stride, qz0 + j * stride). Row-major.
 */
public record ClimateGrid(int qx0, int qz0, int width, int depth, int stride, float[] temperature, float[] vegetation, float[] continents) {
    public int index(int i, int j) { return j * width + i; }
}
