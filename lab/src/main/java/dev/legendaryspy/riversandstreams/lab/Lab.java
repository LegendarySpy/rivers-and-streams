package dev.legendaryspy.riversandstreams.lab;

import java.nio.file.Path;
import java.util.Arrays;

/** Command line entry: lab <command> [options]. */
public final class Lab {
    private Lab() {}

    public static void main(String[] args) throws Exception { System.exit(run(args)); }

    /** Runs one command line and returns its exit code. Only {@link #main} exits, so lab serve can run commands. */
    static int run(String[] args) throws Exception {
        if (args.length == 0) { usage(); return 2; }
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        if (args[0].equals("send")) return SendCommand.run(rest);
        Options o = Options.parse(rest);
        return switch (args[0]) {
            case "synth" -> SynthCommand.run(o);
            case "region" -> RegionCommand.run(o);
            case "chunks" -> ChunksCommand.run(o);
            case "check" -> CheckCommand.run(o);
            case "scout" -> ScoutCommand.run(o);
            case "spots" -> SpotsCommand.run(o);
            case "diff" -> DiffCommand.run(o);
            case "serve" -> ServeCommand.run(o);
            default -> { usage(); yield 2; }
        };
    }

    static void usage() {
        System.err.println("usage: lab <synth|region|chunks|check|scout|spots|diff|serve|send> [--seed N] [--out DIR] [--config FILE] ...");
    }

    /** --key value options; bare flags map to "true"; positional words are arg0, arg1, ... in order. */
    public record Options(java.util.Map<String, String> map) {
        static Options parse(String[] a) {
            java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
            int positional = 0;
            for (int i = 0; i < a.length; i++) {
                if (!a[i].startsWith("--")) { m.put("arg" + positional++, a[i]); continue; }
                String k = a[i].substring(2);
                if (i + 1 < a.length && !a[i + 1].startsWith("--")) m.put(k, a[++i]); else m.put(k, "true");
            }
            return new Options(m);
        }
        public String get(String k, String def) { return map.getOrDefault(k, def); }
        public long getLong(String k, long def) { return map.containsKey(k) ? Long.parseLong(map.get(k)) : def; }
        public int getInt(String k, int def) { return map.containsKey(k) ? Integer.parseInt(map.get(k)) : def; }
        public boolean has(String k) { return map.containsKey(k); }
        public Path out(String def) { return Path.of(get("out", def)); }
    }
}
