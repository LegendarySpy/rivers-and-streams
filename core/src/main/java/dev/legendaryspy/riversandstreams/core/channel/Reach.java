package dev.legendaryspy.riversandstreams.core.channel;

import dev.legendaryspy.riversandstreams.core.grid.IntList;

/**
 * One edge of the stream graph: routing cells from one node to the next, upstream first.
 * Geometry (centerline, width, W) is attached later by {@link ChannelBuilder}.
 */
public final class Reach {
    public enum Start { HEAD, JUNCTION, LAKE_OUTLET, PIN_INFLOW }

    /** How a stream ends (V10 classes). */
    public enum End { JUNCTION, LAKE, SINK, SEA, WATER, PIN }

    public final int id;
    public final int[] cells;
    public final float[] discharge;
    public Start start;
    /** Fixed start level for lake outlets (L) and pin inflows (W_pin); otherwise unused. */
    public int startLevel;
    public End end;
    /** Terminal level for LAKE, SEA, WATER, PIN ends. */
    public int endLevel;
    /** Downstream reach id (JUNCTION), lake id (LAKE, SINK), or pin index (PIN); -1 otherwise. */
    public int endTarget = -1;
    /** Lake id for LAKE_OUTLET starts, pin index for PIN_INFLOW starts; -1 otherwise. */
    public int startTarget = -1;
    public final IntList upstream = new IntList(4);

    // Geometry, filled by ChannelBuilder.
    public Centerline line;

    public Reach(int id, int[] cells, float[] discharge) { this.id = id; this.cells = cells; this.discharge = discharge; }

    public int first() { return cells[0]; }
    public int last() { return cells[cells.length - 1]; }
}
