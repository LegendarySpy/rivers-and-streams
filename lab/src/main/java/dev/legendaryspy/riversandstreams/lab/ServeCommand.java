package dev.legendaryspy.riversandstreams.lab;

import java.io.BufferedReader;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import dev.legendaryspy.riversandstreams.terrain.Headless;

/**
 * lab serve: one warm JVM that runs lab commands sent over a loopback socket, so repeated runs skip the
 * terrain boot and JIT warmup and reuse the worlds and planners in {@link Sources}.
 *
 * <p>Protocol: the client sends one line, a command line as words ({@link #join}); the server runs it in-process,
 * streams everything the command prints (stdout and stderr), then a last line {@code exit <code>}, and closes.
 * Requests run one at a time: runs stay deterministic, and each request can own System.out and System.err while it
 * runs. Relative paths resolve against the server's working directory. The server keeps running the classes it
 * started with, so it warns on every request once the jars on its class path change: restart it after a rebuild.
 */
final class ServeCommand {
    private ServeCommand() {}

    static final int PORT = 7531;

    static int run(Lab.Options o) throws Exception {
        int port = o.getInt("port", PORT);
        // Bind before booting: clients that connect early wait in the backlog instead of being refused.
        try (ServerSocket server = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))) {
            double boot = Headless.bootMillis();
            PrintStream log = System.out;
            long built = classPathModified();
            log.printf(Locale.ROOT, "lab serve on 127.0.0.1:%d, boot %.0f ms, working directory %s%n", port, boot,
                Path.of("").toAbsolutePath());
            while (true) {
                try (Socket s = server.accept()) {
                    handle(s, log, built);
                } catch (IOException e) {
                    log.println("lab serve: " + e);
                }
            }
        }
    }

    private static void handle(Socket s, PrintStream log, long built) throws IOException {
        String line = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
        if (line == null) return;
        String[] args = split(line);
        LineEnd end = new LineEnd(s.getOutputStream());
        PrintStream out = new PrintStream(end, true, StandardCharsets.UTF_8);
        PrintStream stdout = System.out, stderr = System.err;
        long t0 = System.nanoTime();
        int code;
        System.setOut(out);
        System.setErr(out);
        try {
            if (classPathModified() != built)
                out.println("warning: the lab jars changed since this server started; restart lab serve to run the new code");
            if (args.length > 0 && (args[0].equals("serve") || args[0].equals("send"))) {
                out.println("lab serve: cannot run " + args[0] + " inside the server");
                code = 2;
            } else {
                code = Lab.run(args);
            }
        } catch (Throwable t) {
            t.printStackTrace(out);
            code = 1; // what the JVM exits with when main throws
        } finally {
            System.setOut(stdout);
            System.setErr(stderr);
        }
        if (!end.atLineStart) out.println();
        out.println("exit " + code);
        out.flush();
        log.printf(Locale.ROOT, "%s -> exit %d  %.2f s%n", line, code, (System.nanoTime() - t0) / 1e9);
    }

    /** Newest modification time on the class path; a change means the server is running stale code. */
    private static long classPathModified() {
        long t = 0;
        for (String e : System.getProperty("java.class.path").split(File.pathSeparator)) t = Math.max(t, new File(e).lastModified());
        return t;
    }

    /** Words of a request line: whitespace separates, double quotes group, a backslash takes the next character. */
    static String[] split(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        boolean inWord = false, quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) { w.append(line.charAt(++i)); inWord = true; }
            else if (c == '"') { quoted = !quoted; inWord = true; }
            else if (Character.isWhitespace(c) && !quoted) {
                if (inWord) words.add(w.toString());
                w.setLength(0);
                inWord = false;
            } else { w.append(c); inWord = true; }
        }
        if (inWord) words.add(w.toString());
        return words.toArray(String[]::new);
    }

    /** The request line for these words, quoting any that {@link #split} would otherwise break up. */
    static String join(String[] words) {
        StringJoiner j = new StringJoiner(" ");
        for (String a : words)
            j.add(a.isEmpty() || a.chars().anyMatch(c -> Character.isWhitespace(c) || c == '"' || c == '\\')
                ? '"' + a.replace("\\", "\\\\").replace("\"", "\\\"") + '"' : a);
        return j.toString();
    }

    /** Tracks whether the output so far ends a line, so the exit line always starts one. */
    private static final class LineEnd extends FilterOutputStream {
        boolean atLineStart = true;

        LineEnd(OutputStream out) { super(out); }

        @Override public void write(int b) throws IOException { out.write(b); atLineStart = b == '\n'; }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            if (len > 0) atLineStart = b[off + len - 1] == '\n';
        }
    }
}
