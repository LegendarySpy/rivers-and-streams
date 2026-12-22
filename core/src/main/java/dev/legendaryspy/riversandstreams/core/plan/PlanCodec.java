package dev.legendaryspy.riversandstreams.core.plan;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.Window;

/**
 * Binary form of a region's column plan: {@code plan.bin} in the lab and the mod's on-disk plan cache. It stores exactly what {@link PlanLookup} answers, the packed {@link Column} the carver (kind, level,
 * bed) and the flow layer (direction, speed) read, for every column of a window, so a decoded plan carves the same
 * blocks as the planner's own lookup.
 *
 * <p>Layout, big-endian. A header that can be checked without inflating: magic {@code "WSPL"}, format version, config
 * hash, window x0, z0, width, depth. Then one Deflate stream of planes, each holding one kind of value so Deflate sees
 * long runs: kind per window column; then, for the columns whose kind is not NONE in index order, level as a zigzag
 * varint delta from the previous such column (neighbours in a row share W), level - bed as a zigzag varint, flow
 * direction bytes, flow speed bytes.
 */
public final class PlanCodec {
    private PlanCodec() {}

    public static final int MAGIC = 0x5753504C, VERSION = 1;
    /** Larger windows are corrupt data, not plans (a region window is about 1100 x 1100). */
    private static final long MAX_COLUMNS = 1L << 26;

    /** A decoded plan: the column entries of one window, NONE outside it. */
    public record Decoded(long configHash, Window window, long[] columns) implements PlanLookup {
        @Override
        public long column(int x, int z) { return window.contains(x, z) ? columns[window.index(x, z)] : Column.NONE; }
    }

    public static byte[] encode(Window w, PlanLookup plan, long configHash) {
        int n = w.size();
        byte[] kinds = new byte[n];
        ByteArrayOutputStream levels = new ByteArrayOutputStream(), beds = new ByteArrayOutputStream(),
            dirs = new ByteArrayOutputStream(), speeds = new ByteArrayOutputStream();
        int prev = 0;
        for (int i = 0; i < n; i++) {
            long c = plan.column(w.x(i), w.z(i));
            kinds[i] = (byte) Column.kind(c);
            if (kinds[i] == WaterPlan.NONE) continue;
            int level = Column.level(c);
            varint(levels, zigzag(level - prev));
            varint(beds, zigzag(level - Column.bed(c)));
            dirs.write(Column.dir(c));
            speeds.write(Column.speed(c));
            prev = level;
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + n / 16);
            DataOutputStream head = new DataOutputStream(bytes);
            head.writeInt(MAGIC);
            head.writeInt(VERSION);
            head.writeLong(configHash);
            head.writeInt(w.x0());
            head.writeInt(w.z0());
            head.writeInt(w.width());
            head.writeInt(w.depth());
            head.flush();
            Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
            try (DeflaterOutputStream body = new DeflaterOutputStream(bytes, deflater)) {
                body.write(kinds);
                levels.writeTo(body);
                beds.writeTo(body);
                dirs.writeTo(body);
                speeds.writeTo(body);
            } finally {
                deflater.end();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("in-memory stream failed", e);
        }
    }

    /**
     * Decodes a plan written for {@code configHash}. Returns null when the data is another format, another format
     * version or another configuration (the caller recomputes); throws when it is truncated or corrupt.
     */
    public static Decoded decode(byte[] data, long configHash) throws IOException {
        DataInputStream head = new DataInputStream(new ByteArrayInputStream(data));
        if (head.readInt() != MAGIC || head.readInt() != VERSION || head.readLong() != configHash) return null;
        Window w = new Window(head.readInt(), head.readInt(), head.readInt(), head.readInt());
        if (w.width() <= 0 || w.depth() <= 0 || (long) w.width() * w.depth() > MAX_COLUMNS)
            throw new IOException("bad window " + w);
        int n = w.size();
        try (DataInputStream body = new DataInputStream(new InflaterInputStream(head))) {
            byte[] kinds = new byte[n];
            body.readFully(kinds);
            int count = 0;
            for (byte k : kinds) if (k != WaterPlan.NONE) count++;
            int[] level = new int[count], bed = new int[count];
            for (int k = 0, prev = 0; k < count; k++) prev = level[k] = prev + unzigzag(varint(body));
            for (int k = 0; k < count; k++) bed[k] = level[k] - unzigzag(varint(body));
            byte[] dir = new byte[count], speed = new byte[count];
            body.readFully(dir);
            body.readFully(speed);
            long[] columns = new long[n];
            for (int i = 0, k = 0; i < n; i++) {
                if (kinds[i] == WaterPlan.NONE) continue;
                columns[i] = Column.pack(kinds[i] & 0xFF, level[k], bed[k], dir[k] & 0xFF, speed[k] & 0xFF);
                k++;
            }
            return new Decoded(configHash, w, columns);
        }
    }

    /**
     * Stable 64-bit hash of every planner constant: FNV-1a over each {@link Params} component's name and value bits,
     * in declaration order. Independent of JVM and run, so a cached plan is reused exactly when the constants match.
     */
    public static long configHash(Params p) {
        long h = 0xcbf29ce484222325L;
        try {
            for (RecordComponent c : Params.class.getRecordComponents()) {
                Object v = c.getAccessor().invoke(p);
                long bits = v instanceof Double d ? Double.doubleToLongBits(d) : ((Number) v).longValue();
                for (byte b : c.getName().getBytes(StandardCharsets.UTF_8)) h = (h ^ (b & 0xFF)) * 0x100000001b3L;
                for (int s = 56; s >= 0; s -= 8) h = (h ^ ((bits >>> s) & 0xFF)) * 0x100000001b3L;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return h;
    }

    private static int zigzag(int v) { return (v << 1) ^ (v >> 31); }

    private static int unzigzag(int v) { return (v >>> 1) ^ -(v & 1); }

    private static void varint(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) { out.write((v & 0x7F) | 0x80); v >>>= 7; }
        out.write(v);
    }

    private static int varint(InputStream in) throws IOException {
        int v = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.read();
            if (b < 0) throw new EOFException();
            v |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return v;
        }
        throw new IOException("varint too long");
    }
}
