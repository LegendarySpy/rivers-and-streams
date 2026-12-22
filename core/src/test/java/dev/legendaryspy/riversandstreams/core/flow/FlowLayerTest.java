package dev.legendaryspy.riversandstreams.core.flow;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer.Entry;
import dev.legendaryspy.riversandstreams.core.plan.Column;
import dev.legendaryspy.riversandstreams.core.plan.WaterPlan;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

class FlowLayerTest {
    @Test void roundTrip() {
        Random r = new Random(7);
        List<Entry> entries = new ArrayList<>();
        for (int c = 0; c < 256; c++) {
            if (c == 17) continue;
            int minY = -64 + r.nextInt(380);
            entries.add(new Entry(c, minY, minY + r.nextInt(4), minY + r.nextInt(6) - 1, r.nextInt(256), r.nextInt(256)));
        }
        // Stacked, spanning the full build height: multi-byte varints for both y fields.
        entries.add(new Entry(17, 40, 319, 200, 255));
        entries.add(new Entry(17, -64, -60, 3, 0));
        FlowLayer layer = FlowLayer.of(entries);
        byte[] data = FlowCodec.encode(layer);
        assertEquals(layer.entries(), FlowCodec.decode(data).entries());
        assertArrayEquals(data, FlowCodec.encode(FlowCodec.decode(data)));
    }

    @Test void typicalEntriesTakeSixBytes() {
        List<Entry> entries = new ArrayList<>();
        for (int c = 0; c < 256; c++) entries.add(new Entry(c, 60 + (c & 3), 64, c, 90));
        // version, count (2-byte varint), base y, then 6 bytes per entry
        assertEquals(1 + 2 + 1 + 256 * 6, FlowCodec.encode(FlowLayer.of(entries)).length);
    }

    @Test void lookupHonoursYRange() {
        FlowLayer layer = FlowLayer.of(List.of(new Entry(5 << 4 | 3, 60, 64, 64, 120)));
        assertNull(layer.flowAt(3, 59, 5));
        assertEquals(64, layer.flowAt(3, 60, 5).dir());
        assertEquals(120, layer.flowAt(3, 64, 5).speed());
        assertNull(layer.flowAt(3, 65, 5));
        assertNull(layer.flowAt(4, 62, 5));
        // World coordinates: x = -13 and z = 37 are local (3, 5).
        assertEquals(64, layer.flowAt(-13, 62, 37).dir());
    }

    @Test void stackedEntries() {
        Entry low = new Entry(0, 20, 30, 10, 0), high = new Entry(0, 62, 64, 200, 77);
        FlowLayer layer = FlowCodec.decode(FlowCodec.encode(FlowLayer.of(List.of(high, low))));
        assertEquals(List.of(low, high), layer.entries());
        assertEquals(low, layer.flowAt(0, 25, 0));
        assertEquals(high, layer.flowAt(0, 63, 0));
        assertNull(layer.flowAt(0, 40, 0));
        assertThrows(IllegalArgumentException.class, () -> FlowLayer.of(List.of(low, new Entry(0, 30, 35, 0, 0))));
    }

    @Test void emptyChunk() {
        byte[] data = FlowCodec.encode(FlowLayer.EMPTY);
        assertArrayEquals(new byte[]{FlowCodec.VERSION, 0}, data);
        assertSame(FlowLayer.EMPTY, FlowCodec.decode(data));
        assertNull(FlowLayer.EMPTY.flowAt(0, 64, 0));
        assertTrue(FlowLayer.of(List.of()).isEmpty());
    }

    @Test void rejectsUnknownVersionAndTruncation() {
        assertThrows(IllegalArgumentException.class, () -> FlowCodec.decode(new byte[]{FlowCodec.VERSION + 1, 0}));
        byte[] data = FlowCodec.encode(FlowLayer.of(List.of(new Entry(1, 62, 64, 0, 0))));
        assertThrows(IllegalArgumentException.class, () -> FlowCodec.decode(java.util.Arrays.copyOf(data, data.length - 1)));
    }

    /** Chunks saved before the level was stored: the surface is taken as the top of the water. */
    @Test void readsVersionOne() {
        byte[] old = {1, 1, 122, 5, 64, 90, 1, 3}; // one entry, base y 61
        assertEquals(List.of(new Entry(5, 62, 65, 65, 64, 90)), FlowCodec.decode(old).entries());
    }

    /** One channel column over a cave lake: the entry covers the carved water from the bed up, not the cave. */
    @Test void builderCoversCarvedWaterOnly() {
        VoxelVolume v = new VoxelVolume(16, 0, 16, 16, 0, 96, Block.AIR);
        for (int z = 0; z < 16; z++)
            for (int x = 16; x < 32; x++)
                for (int y = 0; y <= 66; y++) v.set(x, y, z, Block.solid(Material.STONE));
        for (int y = 40; y <= 45; y++) v.set(18, y, 3, Block.SOURCE); // cave lake under the bed
        for (int y = 61; y <= 64; y++) v.set(18, y, 3, Block.SOURCE);
        v.set(18, 65, 3, Block.flowing(7, false)); // spill from an upstream step
        v.set(18, 66, 3, Block.AIR);
        for (int y = 61; y <= 66; y++) v.set(19, y, 3, Block.SOURCE); // terrain water, not planned
        long channel = Column.pack(WaterPlan.CHANNEL, 64, 60, 32, 100);
        FlowLayer layer = FlowBuilder.build((x, z) -> x == 18 && z == 3 ? channel : Column.NONE, v, 1, 0);
        assertEquals(List.of(new Entry(3 << 4 | 2, 61, 65, 64, 32, 100)), layer.entries());
        assertNull(layer.flowAt(18, 42, 3));
    }
}
