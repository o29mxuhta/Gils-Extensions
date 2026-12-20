package il.kavext.media;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** HTTPS calls to Spotify's Web API. Worker-thread only; every read is bounded. */
final class SpotifyApi {
    static final String NOW_PLAYING = "https://api.spotify.com/v1/me/player/currently-playing";
    private static final int IO_MS = 10_000;
    private static final int MAX_BODY = 128 * 1024;
    private static final int MAX_IMAGE = 512 * 1024;

    /** Access is revoked or the token is no longer accepted; the local connection must be cleared. */
    static final class AuthError extends Exception { }

    /** A call failed in a way worth retrying later. retryAfterMs is 0 when the server gave no hint. */
    static final class ApiError extends Exception {
        final long retryAfterMs;
        ApiError(long retryAfterMs) { this.retryAfterMs = retryAfterMs; }
    }

    static final class Tokens {
        final String access, refresh;
        final long expiresInSec;
        Tokens(String access, String refresh, long expiresInSec) {
            this.access = access;
            this.refresh = refresh;
            this.expiresInSec = expiresInSec;
        }
    }

    static final class Response {
        final int status;
        final String body;
        final long retryAfterMs;
        Response(int status, String body, long retryAfterMs) {
            this.status = status;
            this.body = body;
            this.retryAfterMs = retryAfterMs;
        }
    }

    /** Trades a refresh token for an access token; Spotify may rotate the refresh token. */
    static Tokens refreshAccess(String clientId, String refreshToken) throws IOException, ApiError, AuthError {
        byte[] request = SpotifyOAuth.form("grant_type", "refresh_token", "refresh_token", refreshToken,
            "client_id", clientId).getBytes(StandardCharsets.US_ASCII);
        HttpsURLConnection connection = (HttpsURLConnection) new URL(SpotifyOAuth.TOKEN).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(IO_MS);
            connection.setReadTimeout(IO_MS);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            connection.setFixedLengthStreamingMode(request.length);
            try (java.io.OutputStream stream = connection.getOutputStream()) { stream.write(request); }
            int status = connection.getResponseCode();
            // invalid_grant or a rejected client: the grant is gone; the local connection must be cleared.
            if (status == 400 || status == 401) throw new AuthError();
            if (status != 200) throw new ApiError(retryAfter(connection));
            String body = read(connection.getInputStream(), MAX_BODY);
            Map<String, Object> token = SpotifyJson.object(SpotifyJson.parse(body));
            if (token == null) throw new IOException();
            String access = SpotifyJson.string(token.get("access_token"));
            if (access == null || !access.matches("[A-Za-z0-9._~+/=-]{1,4096}")
                    || !"bearer".equalsIgnoreCase(SpotifyJson.string(token.get("token_type")))) throw new IOException();
            String rotated = SpotifyJson.string(token.get("refresh_token"));
            if (rotated != null && (rotated.isEmpty() || rotated.length() > 4096)) rotated = null;
            long expires = SpotifyJson.number(token.get("expires_in"), 60, 86400);
            return new Tokens(access, rotated, expires < 0 ? 3600 : expires);
        } finally { connection.disconnect(); }
    }

    /** GET with a bearer token. status 204 or a null body means no content; check status before body. */
    static Response get(String url, String bearer) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(IO_MS);
            connection.setReadTimeout(IO_MS);
            connection.setUseCaches(false);
            connection.setRequestProperty("Authorization", "Bearer " + bearer);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String body = stream == null ? "" : read(stream, MAX_BODY);
            return new Response(status, body == null ? "" : body, retryAfter(connection));
        } finally { connection.disconnect(); }
    }

    /** Bounded image download for cover art; display-only, never persisted. */
    static byte[] downloadImage(String url) throws IOException {
        if (SpotifyNowPlaying.imageLink(url) == null) throw new IOException();
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(IO_MS);
            connection.setReadTimeout(IO_MS);
            connection.setUseCaches(false);
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException();
            String type = connection.getContentType();
            if (type == null || !type.toLowerCase(java.util.Locale.US).startsWith("image/")) throw new IOException();
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = stream.read(buf)) != -1;) {
                    if (data.size() + n > MAX_IMAGE) throw new IOException();
                    data.write(buf, 0, n);
                }
                return data.toByteArray();
            }
        } finally { connection.disconnect(); }
    }

    private static long retryAfter(HttpsURLConnection connection) {
        try {
            String header = connection.getHeaderField("Retry-After");
            if (header == null) return 0;
            long seconds = Long.parseLong(header.trim());
            return seconds < 0 ? 0 : Math.min(seconds, 7 * 86400L) * 1000L;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String read(InputStream stream, int max) throws IOException {
        if (stream == null) return null;
        try (InputStream in = stream) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if (data.size() + n > max) throw new IOException();
                data.write(buf, 0, n);
            }
            return data.toString("UTF-8");
        }
    }
}
