package dev.legendaryspy.riversandstreams.core.plan;

/** Packed per-column plan entry: kind (8 bits), level (16), bed (16), flow direction (8), flow speed (8). */
public final class Column {
    private Column() {}

    public static final long NONE = 0;

    public static long pack(int kind, int level, int bed, int dir, int speed) {
        return (kind & 0xFFL) | ((level & 0xFFFFL) << 8) | ((bed & 0xFFFFL) << 24) | ((dir & 0xFFL) << 40)
            | ((speed & 0xFFL) << 48);
    }

    public static int kind(long c) { return (int) (c & 0xFF); }
    public static int level(long c) { return (short) ((c >>> 8) & 0xFFFF); }
    public static int bed(long c) { return (short) ((c >>> 24) & 0xFFFF); }
    public static int dir(long c) { return (int) ((c >>> 40) & 0xFF); }
    public static int speed(long c) { return (int) ((c >>> 48) & 0xFF); }

    public static boolean isWater(long c) {
        int k = kind(c);
        return k == WaterPlan.CHANNEL || k == WaterPlan.LAKE || k == WaterPlan.POOL;
    }

    /** Planned water without still water of its own: the bed is at the level and the river runs over it. */
    public static boolean isShallow(long c) { return isWater(c) && level(c) == bed(c); }

    /** Highest block the planned water needs held in: its level, or the running water over a shallow. */
    public static int top(long c) { return isShallow(c) ? level(c) + 1 : level(c); }

    public static long of(WaterPlan p, int i) {
        if (p.kind[i] == WaterPlan.NONE) return NONE;
        return pack(p.kind[i], p.level[i], p.bed[i], p.flowDir[i] & 0xFF, p.flowSpeed[i] & 0xFF);
    }
}
