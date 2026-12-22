package dev.legendaryspy.riversandstreams.core.lake;

/**
 * A filled depression of the flood that became water (or a dry sink). Cell ids are window indices.
 *
 * <p>{@code cells} and {@code entry} describe the whole depression (the flood candidate): {@code entry[k]} is the
 * minimax ground height on the best 4-connected path from the lowest cell to {@code cells[k]}, so the footprint at
 * any level z is exactly {cells[k] : entry[k] < z}.
 */
public final class Lake {
    public enum Kind { OPEN, CLOSED, POOL, SINK }

    public final int id;
    public Kind kind;
    /** Spill level P (the flood level of the depression). */
    public final int spill;
    /** Water level L (y of the topmost water block); L <= P always. */
    public int level;
    public final int lowest, exit, pour;
    public final int[] cells;
    public final short[] entry;
    public final double inflow;

    public Lake(int id, Kind kind, int spill, int level, int lowest, int exit, int pour, int[] cells, short[] entry,
                double inflow) {
        this.id = id; this.kind = kind; this.spill = spill; this.level = level; this.lowest = lowest; this.exit = exit;
        this.pour = pour; this.cells = cells; this.entry = entry; this.inflow = inflow;
    }

    public boolean holdsWater() { return kind != Kind.SINK; }

    public boolean hasOutlet() { return kind == Kind.OPEN || kind == Kind.POOL; }

    public boolean inFootprint(int k) { return entry[k] < level; }

    public int area() {
        int a = 0;
        for (short e : entry) if (e < level) a++;
        return a;
    }
}
