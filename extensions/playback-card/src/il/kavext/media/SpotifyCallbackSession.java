package il.kavext.media;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/** Single OAuth callback on the loopback interface, with no persistent HTTP state. */
final class SpotifyCallbackSession implements AutoCloseable {
    final String verifier = SpotifyOAuth.random();
    final String state = SpotifyOAuth.random();
    final ServerSocket listener;
    final long deadline;
    final int port;
    volatile Socket active;
    SpotifyCallbackSession(long timeoutMs) throws IOException {
        deadline = nowMs() + timeoutMs;
        listener = new ServerSocket();
        try { listener.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), 0), 4); }
        catch (IOException e) { close(); throw e; }
        port = listener.getLocalPort();
    }
    int port() { return port; }
    boolean isClosed() { return listener.isClosed(); }
    private static long nowMs() { return System.nanoTime() / 1_000_000L; }
    SpotifyOAuth.Result receive() throws IOException {
        while (!listener.isClosed()) {
            long left = deadline - nowMs();
            if (left <= 0) return null;
            listener.setSoTimeout((int) Math.min(left, Integer.MAX_VALUE));
            Socket socket;
            try { socket = listener.accept(); }
            catch (SocketTimeoutException e) { return null; }
            catch (SocketException e) { if (isClosed()) return null; throw e; }
            try (Socket peer = socket) {
                active = socket;
                if (listener.isClosed()) return null;
                peer.setSoTimeout(2000);
                InputStream in = new BufferedInputStream(peer.getInputStream());
                String line = readLine(in, deadline);
                int remaining = 16384;
                while (true) {
                    String header = readLine(in, deadline);
                    if (header.isEmpty()) break;
                    remaining -= header.length() + 2;
                    if (remaining < 0) throw new IOException();
                }
                String[] fields = line.split(" ", -1);
                SpotifyOAuth.Result result = fields.length == 3 && "GET".equals(fields[0]) &&
                        ("HTTP/1.1".equals(fields[2]) || "HTTP/1.0".equals(fields[2]))
                    ? SpotifyOAuth.callback(fields[1], state) : null;
                try { reply(peer, result != null); } catch (IOException ignored) { }
                if (result != null) return result;
            } catch (IOException malformed) { /* Ignore unrelated local requests. */ }
            finally { active = null; }
        }
        return null;
    }
    private static String readLine(InputStream in, long deadline) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 8192 && nowMs() < deadline) {
            int c = in.read();
            if (c == '\n') return line.toString();
            if (c != '\r' && (c < 32 || c > 126)) throw new IOException();
            if (c != '\r') line.append((char)c);
        }
        throw new IOException();
    }
    private static void reply(Socket peer, boolean callback) throws IOException {
        String body = callback ? "Return to Kav to check whether Spotify connected." : "Not found.";
        String response = (callback ? "HTTP/1.1 200 OK" : "HTTP/1.1 404 Not Found") +
            "\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer" +
            "\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\nContent-Length: " + body.length() +
            "\r\n\r\n" + body;
        peer.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
    }
    @Override public void close() {
        try { listener.close(); } catch (IOException ignored) { }
        Socket peer = active;
        if (peer != null) try { peer.close(); } catch (IOException ignored) { }
    }
}
