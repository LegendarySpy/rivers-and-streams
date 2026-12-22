package dev.legendaryspy.riversandstreams.lab;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Writes "phase step/total, rate, ETA" to a file so long runs can be checked without guessing. */
final class Progress {
    private final Path file;

    Progress(Path file) { this.file = file; }

    void step(String phase, int done, int total, long startNanos) {
        double s = (System.nanoTime() - startNanos) / 1e9;
        double rate = done / Math.max(1e-9, s);
        String line = String.format(Locale.ROOT, "%s %d/%d  %.2f/s  ETA %.0f s%n", phase, done, total, rate, (total - done) / rate);
        try { Files.writeString(file, line); } catch (IOException ignored) { }
    }
}
