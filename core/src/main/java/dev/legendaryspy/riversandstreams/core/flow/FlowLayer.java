package dev.legendaryspy.riversandstreams.core.flow;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The flow layer of one chunk: for each column with mod water, the plan's current direction
 * and speed, and the y range of the water it applies to, so a cave lake below a stream or an aquifer under its bed
 * keeps vanilla behavior. A column may hold several entries with disjoint ranges (stacked water bodies). Immutable;
 * the loader hooks call {@link #flowAt} on every fluid flow query, so lookup allocates nothing.
 */
public final class FlowLayer {
    /**
     * One water body in one column.
     *
     * @param column local column index, {@code z << 4 | x} with x and z in 0..15
     * @param minY lowest water block the entry applies to, inclusive
     * @param maxY highest water block the entry applies to, inclusive
     * @param level the planned water surface: above it the river's running water never turns into still water
     * @param dir direction in 256ths of a turn from +x toward +z (0 east, 64 south, 128 west, 192 north)
     * @param speed 0..255, the plan's velocity scaled so 255 is the fastest current; 0 is still water
     */
    public record Entry(int column, int minY, int maxY, int level, int dir, int speed) {
        public Entry {
            if (column < 0 || column > 255) throw new IllegalArgumentException("column " + column);
            if (maxY < minY) throw new IllegalArgumentException("y range " + minY + ".." + maxY);
            if (dir < 0 || dir > 255) throw new IllegalArgumentException("dir " + dir);
            if (speed < 0 || speed > 255) throw new IllegalArgumentException("speed " + speed);
        }

        /** Water no higher than its surface. */
        public Entry(int column, int minY, int maxY, int dir, int speed) { this(column, minY, maxY, maxY, dir, speed); }

        public int x() { return column & 15; }
        public int z() { return column >> 4; }
        public boolean contains(int y) { return y >= minY && y <= maxY; }
        public double radians() { return dir * (Math.PI / 128); }
    }

    public static final FlowLayer EMPTY = new FlowLayer(new Entry[0]);

    private static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::column).thenComparingInt(Entry::minY);

    /** Sorted by column, then minY; ranges within a column are disjoint. */
    private final Entry[] entries;

    private FlowLayer(Entry[] sorted) { this.entries = sorted; }

    /** Builds a layer from entries in any order. Overlapping ranges in one column are ambiguous and rejected. */
    public static FlowLayer of(List<Entry> entries) {
        if (entries.isEmpty()) return EMPTY;
        Entry[] a = entries.toArray(Entry[]::new);
        Arrays.sort(a, ORDER);
        for (int k = 1; k < a.length; k++)
            if (a[k].column == a[k - 1].column && a[k].minY <= a[k - 1].maxY)
                throw new IllegalArgumentException("overlapping entries in column " + a[k].column);
        return new FlowLayer(a);
    }

    public List<Entry> entries() { return List.of(entries); }

    public int size() { return entries.length; }

    public boolean isEmpty() { return entries.length == 0; }

    /**
     * The entry whose y range contains the block, or null when vanilla behavior applies. x and z may be world
     * coordinates: only their position within the chunk is used.
     */
    public Entry flowAt(int x, int y, int z) {
        int c = (z & 15) << 4 | (x & 15);
        int lo = 0, hi = entries.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (entries[mid].column < c) lo = mid + 1; else hi = mid;
        }
        for (int k = lo; k < entries.length && entries[k].column == c; k++)
            if (entries[k].contains(y)) return entries[k];
        return null;
    }
}
