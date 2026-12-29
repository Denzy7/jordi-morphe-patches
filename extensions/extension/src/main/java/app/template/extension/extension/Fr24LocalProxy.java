package app.template.extension.extension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relays one plain http server through 127.0.0.1. The app's network security config blocks
 * cleartext everywhere else, and a receiver on the home network rarely has https. Only the
 * server the user typed is reachable, and only while its stream plays.
 */
final class Fr24LocalProxy {
    private final ServerSocket server;
    private final String host;
    private final int port;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();

    Fr24LocalProxy(URI target) throws IOException {
        host = target.getHost();
        port = target.getPort() == -1 ? 80 : target.getPort();
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        start(this::accept);
    }

    /** The same path on the relay, so relative HLS segment addresses keep working. */
    String urlFor(URI target) {
        String path = target.getRawPath() == null || target.getRawPath().isEmpty() ? "/" : target.getRawPath();
        String query = target.getRawQuery() == null ? "" : "?" + target.getRawQuery();
        return "http://127.0.0.1:" + server.getLocalPort() + path + query;
    }

    void close() {
        closeQuietly(server);
        for (Socket socket : open) {
            closeQuietly(socket);
        }
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                open.add(client);
                start(() -> relay(client));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void relay(Socket client) {
        Socket remote = new Socket();
        open.add(remote);
        try {
            String request = readHead(client.getInputStream());
            remote.connect(new InetSocketAddress(host, port), 10_000);
            StringBuilder head = new StringBuilder();
            for (String line : request.split("\r\n")) {
                String lower = line.toLowerCase(java.util.Locale.ROOT);
                if (!line.isEmpty() && !lower.startsWith("host:") && !lower.startsWith("connection:")) {
                    head.append(line).append("\r\n");
                }
            }
            head.append("Host: ").append(host).append(port == 80 ? "" : ":" + port).append("\r\n");
            head.append("Connection: close\r\n\r\n");
            remote.getOutputStream().write(head.toString().getBytes(StandardCharsets.ISO_8859_1));

            InputStream in = remote.getInputStream();
            OutputStream out = client.getOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) {
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // The player reports a stream that cannot be reached.
        } finally {
            open.remove(client);
            open.remove(remote);
            closeQuietly(client);
            closeQuietly(remote);
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int b = in.read();
            if (b == -1 || head.size() > 16_384) {
                throw new IOException("Bad request");
            }
            head.write(b);
            matched = b == (matched % 2 == 0 ? '\r' : '\n') ? matched + 1 : (b == '\r' ? 1 : 0);
        }
        return head.toString("ISO-8859-1");
    }

    private static void start(Runnable work) {
        Thread thread = new Thread(work, "fr24-audio-relay");
        thread.setDaemon(true);
        thread.start();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Already closed.
        }
    }
}
