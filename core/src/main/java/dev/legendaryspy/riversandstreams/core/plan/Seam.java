package dev.legendaryspy.riversandstreams.core.plan;

/**
 * What one region's water asks of a dry column near a region border: how low its bank is cut there, and how low the
 * ground may be before that water runs out. Every region says this for both sides of its border, so the regions that
 * meet at a column agree on its ground: the deepest cut any of them wants that still holds everyone's water.
 */
public final class Seam {
    private Seam() {}

    public static final long NONE = 0;
    /** Blocks past its border a region shapes the ground; no more than the halo it reads. */
    public static final int REACH = 16;

    private static final long SAID = 1, BANK = 2;

    /** Ground left as it is. */
    public static long pack(int ground, int cut, int floor) {
        return SAID | (ground & 0xFFFFL) << 8 | (cut & 0xFFFFL) << 24 | (Math.max(floor, Short.MIN_VALUE) & 0xFFFFL) << 40;
    }

    /** Ground that is a bank: cut, or only kept closed when {@code cut} is the ground. */
    public static long bank(int ground, int cut, int floor) { return pack(ground, cut, floor) | BANK; }

    /** Two regions' wishes as one. */
    public static long join(long a, long b) {
        if (a == NONE || b == NONE) return a | b;
        return pack(ground(a), Math.min(cut(a), cut(b)), Math.max(floor(a), floor(b))) | (a | b) & BANK;
    }

    /** The plan column of dry ground. */
    public static long column(long s) {
        return (s & BANK) == 0 ? Column.NONE : Column.pack(WaterPlan.BANK, Math.min(ground(s), Math.max(cut(s), floor(s))), 0, 0, 0);
    }

    private static int ground(long s) { return (short) (s >>> 8); }
    private static int cut(long s) { return (short) (s >>> 24); }
    private static int floor(long s) { return (short) (s >>> 40); }
}
