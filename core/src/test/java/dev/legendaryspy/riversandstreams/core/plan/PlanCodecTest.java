package dev.legendaryspy.riversandstreams.core.plan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.Window;

class PlanCodecTest {
    private static final long HASH = PlanCodec.configHash(Params.defaults());

    /** A window with every kind, levels across the build height, and a third of the columns not owned. */
    private static PlanLookup randomPlan(Window w, long seed) {
        Random r = new Random(seed);
        WaterPlan p = new WaterPlan(w);
        boolean[] owned = new boolean[w.size()];
        for (int i = 0; i < w.size(); i++) {
            owned[i] = r.nextInt(3) != 0;
            p.kind[i] = (byte) r.nextInt(5);
            p.level[i] = (short) (-64 + r.nextInt(384));
            p.bed[i] = (short) (p.kind[i] == WaterPlan.BANK ? 0 : p.level[i] - 1 - r.nextInt(40));
            p.flowDir[i] = (byte) r.nextInt(256);
            p.flowSpeed[i] = (byte) r.nextInt(256);
        }
        return (x, z) -> w.contains(x, z) && owned[w.index(x, z)] ? Column.of(p, w.index(x, z)) : Column.NONE;
    }

    @Test void roundTrip() throws IOException {
        Window w = new Window(-37, 1000, 50, 40);
        PlanLookup plan = randomPlan(w, 7);
        byte[] data = PlanCodec.encode(w, plan, HASH);
        PlanCodec.Decoded d = PlanCodec.decode(data, HASH);
        assertEquals(w, d.window());
        for (int z = w.z0() - 2; z < w.z1() + 2; z++)
            for (int x = w.x0() - 2; x < w.x1() + 2; x++)
                assertEquals(plan.column(x, z), d.column(x, z), "column " + x + "," + z);
        assertArrayEquals(data, PlanCodec.encode(w, d, HASH));
    }

    @Test void emptyPlan() throws IOException {
        Window w = new Window(0, 0, 16, 16);
        PlanCodec.Decoded d = PlanCodec.decode(PlanCodec.encode(w, (x, z) -> Column.NONE, HASH), HASH);
        assertArrayEquals(new long[w.size()], d.columns());
    }

    @Test void otherConfigOrVersionIsStale() throws IOException {
        Window w = new Window(0, 0, 8, 8);
        byte[] data = PlanCodec.encode(w, randomPlan(w, 1), HASH);
        assertNull(PlanCodec.decode(data, HASH + 1));
        byte[] version = data.clone();
        version[7]++;
        assertNull(PlanCodec.decode(version, HASH));
        byte[] magic = data.clone();
        magic[0] = 'X';
        assertNull(PlanCodec.decode(magic, HASH));
    }

    @Test void truncatedDataThrows() {
        Window w = new Window(0, 0, 32, 32);
        byte[] data = PlanCodec.encode(w, randomPlan(w, 2), HASH);
        assertThrows(IOException.class, () -> PlanCodec.decode(Arrays.copyOf(data, data.length / 2), HASH));
        assertThrows(IOException.class, () -> PlanCodec.decode(Arrays.copyOf(data, 10), HASH));
    }

    @Test void configHashFollowsEveryConstant() {
        Params p = Params.defaults();
        assertEquals(HASH, PlanCodec.configHash(Params.defaults()));
        assertNotEquals(HASH, PlanCodec.configHash(p.with("q0", p.q0() + 1)));
        assertNotEquals(HASH, PlanCodec.configHash(p.with("bankMargin", p.bankMargin() + 1)));
    }
}
