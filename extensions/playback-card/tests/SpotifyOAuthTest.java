package il.kavext.media;

import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Local-only tests; no Spotify credentials, network service or Android runtime needed. */
public final class SpotifyOAuthTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        check(SpotifyOAuth.challenge(verifier).equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"), "PKCE RFC example");
        check(SpotifyOAuth.random().matches("[A-Za-z0-9_-]{43}"), "random output format");
        check(!SpotifyOAuth.random().equals(SpotifyOAuth.random()), "independent random values");
        String url = SpotifyOAuth.authorize("test-client", 34123, verifier, "state");
        check(url.startsWith("https://accounts.spotify.com/authorize?"), "known HTTPS endpoint");
        check(url.contains("&scope=user-read-currently-playing&") && !url.contains("client_secret")
            && !url.contains(verifier) && url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A34123%2Fspotify%2Fcallback"), "least scope and loopback");
        String root = SpotifyOAuth.CALLBACK;
        for (String invalid : new String[] {root, root + "?state=wrong&code=ok", root + "?code=ok", root + "?state=s&state=s&code=ok",
             root + "?state=s&code=ok&code=ok", root + "?%73tate=s&state=s&code=ok", root + "?state=%ZZ&code=ok", root + "?state=s&code=a+b",
             root + "?state=s&code=ok&error=access_denied", root + "/extra?state=s&code=ok", root + "?state=s&code=" + "a".repeat(9000)}) {
            check(SpotifyOAuth.callback(invalid,"s") == null, "reject malformed callback");
        }
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            try (SpotifyCallbackSession s = new SpotifyCallbackSession(3000)) {
                check(s.listener.getInetAddress().isLoopbackAddress(), "loopback-only listener");
                Future<SpotifyOAuth.Result> result = worker.submit(s::receive);
                check(request(s, "HEAD", root + "?state=" + s.state + "&code=right").startsWith("HTTP/1.1 404"), "wrong method");
                check(request(s, "GET", root + "?state=wrong&code=no").startsWith("HTTP/1.1 404"), "wrong state ignored");
                String accepted = request(s, "GET", root + "?state=" + s.state + "&code=right");
                check(accepted.startsWith("HTTP/1.1 200") && accepted.contains("Cache-Control: no-store")
                    && !accepted.contains(s.state) && !accepted.contains("code=right"), "accepted response is non-cacheable and doesn't echo credentials");
                check(result.get(2, TimeUnit.SECONDS).code.equals("right"), "correct state accepted after other requests");
            }
            try (SpotifyCallbackSession s = new SpotifyCallbackSession(3000)) {
                Future<SpotifyOAuth.Result> result = worker.submit(s::receive);
                check(request(s, "GET", root + "?state=" + s.state + "&error=access_denied").startsWith("HTTP/1.1 200"), "denial handled");
                check(result.get(2, TimeUnit.SECONDS).code == null, "denial has no code");
            }
            try (SpotifyCallbackSession s = new SpotifyCallbackSession(100)) {
                check(worker.submit(s::receive).get(2, TimeUnit.SECONDS) == null, "timed-out session");
            }
            try (SpotifyCallbackSession s = new SpotifyCallbackSession(3000)) {
                Future<SpotifyOAuth.Result> result = worker.submit(s::receive);
                s.close();
                check(result.get(2, TimeUnit.SECONDS) == null, "cancelled session");
            }
        } finally { worker.shutdownNow(); }
        System.out.println("Passed " + checks + " OAuth and callback checks");
    }

    private static String request(SpotifyCallbackSession s, String method, String target) throws Exception {
        try (Socket socket = new Socket(InetAddress.getByAddress(new byte[]{127,0,0,1}), s.port())) {
            socket.setSoTimeout(2000);
            socket.getOutputStream().write((method + " " + target + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
        }
    }
    private static void check(boolean condition, String check) {
        if (!condition) throw new AssertionError(check);
        checks++;
    }
}
