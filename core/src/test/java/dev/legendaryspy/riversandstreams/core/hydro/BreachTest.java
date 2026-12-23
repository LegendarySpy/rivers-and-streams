package dev.legendaryspy.riversandstreams.core.hydro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import org.junit.jupiter.api.Test;

class BreachTest {
    /** A pit on a level plain, with the only way out diagonally across from it. */
    @Test
    void cutsAcrossEvenGroundInsteadOfAlongTheGrid() {
        Window w = new Window(0, 0, 72, 72);
        short[] h = new short[w.size()];
        Arrays.fill(h, (short) 65);
        int low = w.index(10, 10), out = w.index(60, 60);
        h[low] = 60;
        int[] seed = new int[w.size()];
        Arrays.fill(seed, Flood.NOT_SEED);
        seed[out] = 60;
        boolean[] routable = new boolean[w.size()], gate = new boolean[w.size()];
        Arrays.fill(routable, true);
        routable[out] = false;
        gate[out] = true;

        short[] route = Breach.route(w, h, Flood.run(w, h, seed, 0, 100, routable, gate), seed, routable);

        assertEquals(60, Flood.run(w, route, seed, 0, 100, routable, gate).fill[low], "the pit drains");
        for (int i = 0; i < route.length; i++)
            if (route[i] < h[i]) assertTrue(Math.abs(w.x(i) - w.z(i)) <= 16, "cut strays to " + w.x(i) + ", " + w.z(i));
    }
}
