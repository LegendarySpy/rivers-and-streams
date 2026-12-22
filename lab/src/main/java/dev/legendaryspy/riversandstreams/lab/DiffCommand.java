package dev.legendaryspy.riversandstreams.lab;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import dev.legendaryspy.riversandstreams.lab.render.Png;

/**
 * lab diff a b: compares two output folders by relative path, recursively, so a
 * single run or a whole folder of runs (lab-out/check) diffs the same way. Every PNG in both gets
 * {@code diff-<name>.png} (unchanged pixels greyed, changed pixels in b's colors) and the share of pixels changed;
 * every metrics.json in both gets each numeric leaf as old, new and delta under a dotted key, as a table sorted by
 * largest relative change and as {@code metrics-diff.json}. Files on one side only are listed. Changes are findings,
 * not failures: the exit code is non-zero only for a usage error.
 */
final class DiffCommand {
    private DiffCommand() {}

    record ImageDiff(String path, long changed, long total, String problem) {
        double share() { return total == 0 ? 0 : (double) changed / total; }
    }

    record Delta(String key, Double old, Double now) {
        boolean inBoth() { return old != null && now != null; }

        double delta() { return inBoth() ? now - old : Double.NaN; }

        /** |delta| / |old|; infinite when a zero became non-zero (or a side is missing). */
        double relative() {
            if (!inBoth()) return Double.POSITIVE_INFINITY;
            double d = Math.abs(now - old);
            return d == 0 ? 0 : old == 0 ? Double.POSITIVE_INFINITY : d / Math.abs(old);
        }
    }

    static int run(Lab.Options o) throws Exception {
        if (!o.has("arg1")) { System.err.println("usage: lab diff <a> <b> [--out DIR]"); return 2; }
        Path a = Path.of(o.get("arg0", "")).toAbsolutePath().normalize(), b = Path.of(o.get("arg1", "")).toAbsolutePath().normalize();
        for (Path p : List.of(a, b)) if (!Files.isDirectory(p)) { System.err.println("lab diff: not a folder: " + p); return 2; }
        Path out = o.out("lab-out/diff/" + a.getFileName() + "_vs_" + b.getFileName()).toAbsolutePath().normalize();
        Files.createDirectories(out);
        Progress progress = new Progress(out.resolve("progress.txt"));

        TreeSet<String> inA = files(a, out), inB = files(b, out), both = new TreeSet<>(inA);
        both.retainAll(inB);
        List<String> pngs = both.stream().filter(f -> f.endsWith(".png")).toList();
        List<String> metrics = both.stream().filter(f -> Path.of(f).getFileName().toString().equals("metrics.json")).toList();
        int total = pngs.size() + metrics.size();
        AtomicInteger done = new AtomicInteger();
        long t0 = System.nanoTime();

        List<ImageDiff> images = pngs.parallelStream().map(f -> {
            ImageDiff d = image(a.resolve(f), b.resolve(f), out.resolve(f).resolveSibling("diff-" + Path.of(f).getFileName()), f);
            synchronized (progress) { progress.step("diff", done.incrementAndGet(), total, t0); }
            return d;
        }).sorted(Comparator.comparingDouble(ImageDiff::share).reversed().thenComparing(ImageDiff::path)).toList();
        System.out.printf(Locale.ROOT, "diff %s vs %s%n%d images, %d changed%n", a, b, images.size(),
            images.stream().filter(d -> d.changed > 0 || d.problem != null).count());
        for (ImageDiff d : images)
            System.out.println(d.problem != null ? String.format(Locale.ROOT, "  %-24s %s", d.problem, d.path)
                : String.format(Locale.ROOT, "  %8.3f%% %10d px  %s", 100 * d.share(), d.changed, d.path));

        for (String f : metrics) {
            System.out.println();
            try {
                List<Delta> rows = deltas(a.resolve(f), b.resolve(f));
                Path target = out.resolve(f).resolveSibling("metrics-diff.json");
                Files.createDirectories(target.getParent());
                Files.writeString(target, json(a.resolve(f), b.resolve(f), rows));
                printTable(f, rows);
            } catch (IllegalArgumentException | IOException e) {
                System.out.println("metrics " + f + ": unreadable (" + e.getMessage() + ")");
            }
            progress.step("diff", done.incrementAndGet(), total, t0);
        }

        listOnly("only in " + a, inA, inB);
        listOnly("only in " + b, inB, inA);
        System.out.println("wrote " + out);
        return 0;
    }

    /** Relative paths ('/' separated) of every file under root, skipping the output folder when it is inside. */
    private static TreeSet<String> files(Path root, Path skip) throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            TreeSet<String> out = new TreeSet<>();
            s.filter(Files::isRegularFile).filter(p -> !p.startsWith(skip))
                .forEach(p -> out.add(root.relativize(p).toString().replace('\\', '/')));
            return out;
        }
    }

    private static void listOnly(String title, TreeSet<String> side, TreeSet<String> other) {
        List<String> only = side.stream().filter(f -> !other.contains(f)).toList();
        if (only.isEmpty()) return;
        System.out.println();
        System.out.println(title + " (" + only.size() + "):");
        only.forEach(f -> System.out.println("  " + f));
    }

    private static ImageDiff image(Path a, Path b, Path target, String name) {
        try {
            BufferedImage ia = ImageIO.read(a.toFile()), ib = ImageIO.read(b.toFile());
            if (ia == null || ib == null) return new ImageDiff(name, 0, 0, "unreadable");
            int w = ib.getWidth(), h = ib.getHeight();
            if (ia.getWidth() != w || ia.getHeight() != h)
                return new ImageDiff(name, 0, 0, "size " + ia.getWidth() + "x" + ia.getHeight() + " -> " + w + "x" + h);
            int[] pa = ia.getRGB(0, 0, w, h, null, 0, w), pb = ib.getRGB(0, 0, w, h, null, 0, w);
            Png diff = new Png(w, h);
            long changed = 0;
            for (int k = 0; k < pb.length; k++) {
                boolean same = pa[k] == pb[k];
                if (!same) changed++;
                diff.rgb[k] = same ? ghost(pb[k]) : pb[k] & 0xffffff;
            }
            diff.write(target, 1);
            return new ImageDiff(name, changed, pb.length, null);
        } catch (IOException e) {
            return new ImageDiff(name, 0, 0, "unreadable");
        }
    }

    /**
     * An unchanged pixel as a dim, low-contrast grey of its brightness: the picture stays readable for orientation
     * while every changed pixel, drawn at full color, stands out against it.
     */
    private static int ghost(int argb) {
        double lum = 0.299 * ((argb >> 16) & 255) + 0.587 * ((argb >> 8) & 255) + 0.114 * (argb & 255);
        double g = 40 + 0.3 * lum;
        return Png.rgb(g, g, g);
    }

    /** Every numeric (or boolean, as 0 and 1) leaf of both files, sorted by largest relative change; keys on one side last. */
    static List<Delta> deltas(Path a, Path b) throws IOException {
        Map<String, Double> old = new TreeMap<>(), now = new TreeMap<>();
        flatten("", Json.parse(Files.readString(a)), old);
        flatten("", Json.parse(Files.readString(b)), now);
        TreeSet<String> keys = new TreeSet<>(old.keySet());
        keys.addAll(now.keySet());
        List<Delta> rows = new ArrayList<>();
        for (String k : keys) rows.add(new Delta(k, old.get(k), now.get(k)));
        rows.sort(Comparator.comparing((Delta d) -> !d.inBoth())
            .thenComparing(Comparator.comparingDouble(Delta::relative).reversed())
            .thenComparing(Comparator.comparingDouble((Delta d) -> Math.abs(d.delta())).reversed())
            .thenComparing(Delta::key));
        return rows;
    }

    /**
     * Dotted keys. An array element that names itself ("name" or "case", as lab synth's cases do) is keyed by that name,
     * so reordering or adding cases does not misalign the comparison; other elements are keyed by index.
     */
    private static void flatten(String prefix, Object v, Map<String, Double> out) {
        switch (v) {
            case Double d -> out.put(prefix, d);
            case Boolean t -> out.put(prefix, t ? 1.0 : 0.0);
            case Map<?, ?> m -> m.forEach((k, x) -> flatten(join(prefix, String.valueOf(k)), x, out));
            case List<?> l -> { for (int k = 0; k < l.size(); k++) flatten(join(prefix, label(l.get(k), k)), l.get(k), out); }
            case null, default -> { }
        }
    }

    private static String label(Object element, int index) {
        if (element instanceof Map<?, ?> m)
            for (String k : List.of("name", "case")) if (m.get(k) instanceof String n) return n;
        return String.valueOf(index);
    }

    private static String join(String prefix, String k) { return prefix.isEmpty() ? k : prefix + "." + k; }

    /** Keys in both files as a table; keys on one side only as lists, since they have no change to rank. */
    private static void printTable(String file, List<Delta> rows) {
        List<Delta> both = rows.stream().filter(Delta::inBoth).toList();
        System.out.printf(Locale.ROOT, "metrics %s: %d keys, %d changed%n", file, both.size(),
            both.stream().filter(d -> d.relative() != 0).count());
        int w = Math.max(3, both.stream().mapToInt(d -> d.key.length()).max().orElse(0));
        String fmt = "  %-" + w + "s %12s %12s %12s %9s%n";
        System.out.printf(Locale.ROOT, fmt, "key", "old", "new", "delta", "change");
        for (Delta d : both) {
            double rel = d.relative();
            String change = rel == 0 ? "" : Double.isInfinite(rel) ? "from 0"
                : String.format(Locale.ROOT, "%+.1f%%", 100 * Math.signum(d.delta()) * rel);
            System.out.printf(Locale.ROOT, fmt, d.key, num(d.old), num(d.now), num(d.delta()), change);
        }
        listKeys("removed", rows.stream().filter(d -> d.now == null).toList());
        listKeys("added", rows.stream().filter(d -> d.old == null).toList());
    }

    private static void listKeys(String title, List<Delta> rows) {
        if (rows.isEmpty()) return;
        System.out.println("  " + title + " (" + rows.size() + "): " + String.join(", ", rows.stream().map(Delta::key).toList()));
    }

    private static String json(Path a, Path b, List<Delta> rows) {
        StringBuilder s = new StringBuilder("{\"a\":" + Json.quote(a.toString()) + ",\"b\":" + Json.quote(b.toString()) + ",\"metrics\":{");
        for (int k = 0; k < rows.size(); k++) {
            Delta d = rows.get(k);
            double rel = d.relative();
            s.append(k == 0 ? "\n" : ",\n").append(' ').append(Json.quote(d.key)).append(String.format(Locale.ROOT,
                ":{\"old\":%s,\"new\":%s,\"delta\":%s,\"relative\":%s}", jsonNum(d.old), jsonNum(d.now), jsonNum(d.delta()),
                Double.isInfinite(rel) ? "null" : jsonNum(rel)));
        }
        return s.append("\n}}\n").toString();
    }

    /** Integers without a decimal point, other values with up to four decimals. */
    private static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        String s = String.format(Locale.ROOT, "%.4f", v);
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }

    /** Full precision up to ten significant digits, so tiny relative changes survive; null when missing. */
    private static String jsonNum(Double v) {
        if (v == null || v.isNaN() || v.isInfinite()) return "null";
        return new BigDecimal(v).round(new MathContext(10)).stripTrailingZeros().toPlainString();
    }
}
