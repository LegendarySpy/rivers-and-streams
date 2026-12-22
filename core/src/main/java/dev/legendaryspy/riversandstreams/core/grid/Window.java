package dev.legendaryspy.riversandstreams.core.grid;

/** A rectangle of block columns, row-major indexing: i = (z - z0) * width + (x - x0). */
public record Window(int x0, int z0, int width, int depth) {
    public int size() { return width * depth; }
    public int index(int x, int z) { return (z - z0) * width + (x - x0); }
    public int x(int i) { return x0 + i % width; }
    public int z(int i) { return z0 + i / width; }
    public boolean contains(int x, int z) { return x >= x0 && x < x0 + width && z >= z0 && z < z0 + depth; }
    public boolean isEdge(int i) {
        int lx = i % width, lz = i / width;
        return lx == 0 || lz == 0 || lx == width - 1 || lz == depth - 1;
    }
    public int x1() { return x0 + width; }
    public int z1() { return z0 + depth; }
}
