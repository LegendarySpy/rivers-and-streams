package dev.legendaryspy.riversandstreams.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SeamTest {
    private static int top(long s) { return Column.level(Seam.column(s)); }

    @Test
    void deepestCutWinsWhicheverSideAsks() {
        long a = Seam.bank(80, 70, 60), b = Seam.bank(80, 65, 50);
        assertEquals(65, top(Seam.join(a, b)));
        assertEquals(Seam.join(a, b), Seam.join(b, a));
    }

    @Test
    void neverCutsBelowWhatHoldsTheOtherWater() {
        long cut = Seam.bank(80, 60, 55), dam = Seam.pack(80, 80, 72);
        assertEquals(72, top(Seam.join(cut, dam)));
    }

    @Test
    void neverRaisesTheGround() {
        assertEquals(-20, top(Seam.join(Seam.bank(-20, -30, -40), Seam.pack(-20, -20, 5))));
    }

    @Test
    void groundNobodyCutsStaysOutOfThePlan() {
        assertEquals(Column.NONE, Seam.column(Seam.pack(80, 80, 72)));
        long a = Seam.bank(80, 70, 60);
        assertEquals(a, Seam.join(a, Seam.NONE));
        assertEquals(a, Seam.join(Seam.NONE, a));
    }
}
