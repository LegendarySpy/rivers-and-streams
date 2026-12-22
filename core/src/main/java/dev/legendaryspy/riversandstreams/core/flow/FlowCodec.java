package dev.legendaryspy.riversandstreams.core.flow;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Binary form of a {@link FlowLayer}, persisted with the chunk and synced to clients, so it is versioned and small:
 * about 5 bytes per entry, a few bytes of header, 2 bytes for an empty layer.
 *
 * <pre>
 * version 2 (version 1 has no level: it reads as maxY)
 *   u8      version
 *   varint  entry count n
 *   if n > 0:
 *     zigzag varint  base y (lowest minY of all entries)
 *     n entries, sorted by column then minY:
 *       u8      column (z &lt;&lt; 4 | x)
 *       u8      direction (256ths of a turn from +x toward +z)
 *       u8      speed
 *       varint  minY - base
 *       varint  maxY - minY
 *       zigzag  maxY - level
 * </pre>
 *
 * Water in a chunk spans few heights, so both y fields fit one byte almost always; varints keep the rare tall fall or
 * deep stack exact instead of capping it.
 */
public final class FlowCodec {
    public static final int VERSION = 2;

    private FlowCodec() {}

    public static byte[] encode(FlowLayer layer) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4 + layer.size() * 5);
        out.write(VERSION);
        List<FlowLayer.Entry> entries = layer.entries();
        varint(out, entries.size());
        if (entries.isEmpty()) return out.toByteArray();
        int base = Integer.MAX_VALUE;
        for (FlowLayer.Entry e : entries) base = Math.min(base, e.minY());
        varint(out, (base << 1) ^ (base >> 31));
        for (FlowLayer.Entry e : entries) {
            out.write(e.column());
            out.write(e.dir());
            out.write(e.speed());
            varint(out, e.minY() - base);
            varint(out, e.maxY() - e.minY());
            int above = e.maxY() - e.level();
            varint(out, (above << 1) ^ (above >> 31));
        }
        return out.toByteArray();
    }

    /** @throws IllegalArgumentException on an unknown version or malformed data */
    public static FlowLayer decode(byte[] data) {
        ByteBuffer in = ByteBuffer.wrap(data);
        try {
            int version = in.get() & 0xFF;
            if (version < 1 || version > VERSION) throw new IllegalArgumentException("flow layer version " + version);
            int n = varint(in);
            if (n == 0) return FlowLayer.EMPTY;
            int zz = varint(in), base = (zz >>> 1) ^ -(zz & 1);
            List<FlowLayer.Entry> entries = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                int column = in.get() & 0xFF, dir = in.get() & 0xFF, speed = in.get() & 0xFF;
                int minY = base + varint(in), maxY = minY + varint(in), above = version == 1 ? 0 : varint(in);
                entries.add(new FlowLayer.Entry(column, minY, maxY, maxY - ((above >>> 1) ^ -(above & 1)), dir, speed));
            }
            if (in.hasRemaining()) throw new IllegalArgumentException(in.remaining() + " trailing bytes");
            return FlowLayer.of(entries);
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("truncated flow layer", e);
        }
    }

    private static void varint(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) { out.write((v & 0x7F) | 0x80); v >>>= 7; }
        out.write(v);
    }

    private static int varint(ByteBuffer in) {
        int v = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.get() & 0xFF;
            v |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return v;
        }
        throw new IllegalArgumentException("varint too long");
    }
}
