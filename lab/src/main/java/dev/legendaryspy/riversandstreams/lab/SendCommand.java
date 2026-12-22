package dev.legendaryspy.riversandstreams.lab;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * lab send [--port N] command [options]: the client of {@link ServeCommand}. Forwards the command line, prints what
 * the server streams back and exits with the command's code, so a warm run is a drop-in for the plain CLI. Loads no
 * Minecraft classes, so it starts in a fraction of a second.
 */
final class SendCommand {
    private SendCommand() {}

    static int run(String[] args) throws IOException {
        int port = ServeCommand.PORT;
        if (args.length >= 2 && args[0].equals("--port")) {
            port = Integer.parseInt(args[1]);
            args = Arrays.copyOfRange(args, 2, args.length);
        }
        if (args.length == 0) { Lab.usage(); return 2; }
        try (Socket s = new Socket(InetAddress.getByName("127.0.0.1"), port)) {
            OutputStream out = s.getOutputStream();
            out.write((ServeCommand.join(args) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            // Print each line once the next arrives: the last line is the exit code, not output.
            String held = null;
            for (String line; (line = in.readLine()) != null; held = line) if (held != null) System.out.println(held);
            if (held == null || !held.startsWith("exit ")) {
                if (held != null) System.out.println(held);
                System.err.println("lab send: the server closed the connection without an exit code");
                return 1;
            }
            return Integer.parseInt(held.substring(5).trim());
        } catch (ConnectException e) {
            System.err.println("lab send: no lab serve on 127.0.0.1:" + port + " (start one with: lab serve)");
            return 1;
        }
    }
}
