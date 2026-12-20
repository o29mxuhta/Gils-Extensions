package il.kavext.media;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** The Connect cluster (API.md section 8). Worker-thread only; every read is bounded. */
final class SpotifyCluster {
    private static final int IO_MS = 10_000;
    private static final int MAX_BODY = 512 * 1024;
    private static final String APRESOLVE =
        "https://apresolve.spotify.com/?type=accesspoint&type=dealer&type=spclient";
    private static final String USER_AGENT = "Spotify/129500453 Linux/0";
    private static final long MAX_DURATION_MS = 12 * 60 * 60_000L;
    private static final int MAX_TEXT = 160;

    static final class AuthError extends Exception { }
    static final class ApiError extends Exception {
        final long retryAfterMs;
        ApiError(long retryAfterMs) { this.retryAfterMs = retryAfterMs; }
    }

    static final class Snapshot {
        final String title, artist;
        final long positionMs, durationMs;
        final boolean playing;
        Snapshot(String title, String artist, long positionMs, long durationMs, boolean playing) {
            this.title = title; this.artist = artist;
            this.positionMs = positionMs; this.durationMs = durationMs; this.playing = playing;
        }
    }

    private SpotifyCluster() { }

    static String spclientBase() throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(APRESOLVE).openConnection();
        try {
            c.setConnectTimeout(IO_MS);
            c.setReadTimeout(IO_MS);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) throw new IOException();
            Map<String, Object> top = SpotifyJson.object(SpotifyJson.parse(read(c.getInputStream(), 64 * 1024)));
            List<Object> list = top == null ? null : SpotifyJson.list(top.get("spclient"));
            if (list != null && !list.isEmpty()) {
                String host = SpotifyJson.string(list.get(0));
                if (host != null && host.matches("[A-Za-z0-9.-]+:[0-9]{1,5}")) return "https://" + host;
            }
        } finally { c.disconnect(); }
        return "https://spclient.wg.spotify.com:443";
    }

    static Snapshot fetch(String base, String country, String bearer, String clientToken)
            throws IOException, AuthError, ApiError {
        String url = base + "/connect-state/v1/cluster?product=0&country="
            + (country == null ? "" : country) + "&salt=" + (long) (Math.random() * 1_000_000_000L);
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(IO_MS);
            c.setReadTimeout(IO_MS);
            c.setUseCaches(false);
            c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (clientToken != null) c.setRequestProperty("client-token", clientToken);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", USER_AGENT);
            int status = c.getResponseCode();
            if (status == 401 || status == 403) throw new AuthError();
            if (status != 200) throw new ApiError(retryAfter(c));
            return parse(read(c.getInputStream(), MAX_BODY));
        } finally { c.disconnect(); }
    }

    static Snapshot parse(String body) {
        Object root;
        try { root = SpotifyJson.parse(body, MAX_BODY); }
        catch (RuntimeException e) { return null; }
        Map<String, Object> top = SpotifyJson.object(root);
        if (top == null) return null;
        Map<String, Object> player = SpotifyJson.object(top.get("player_state"));
        if (player == null) return null;
        Map<String, Object> track = SpotifyJson.object(player.get("track"));
        if (track == null) return null;
        Map<String, Object> md = SpotifyJson.object(track.get("metadata"));
        String title = md == null ? null : SpotifyJson.string(first(md, "title", "name"));
        if (title == null || title.trim().isEmpty()) return null;
        String artist = md == null ? "" : artistOf(md);
        long dur = Math.max(0, SpotifyJson.number(player.get("duration"), 0, MAX_DURATION_MS));
        long pos = Math.max(0, SpotifyJson.number(player.get("position_as_of_timestamp"), 0, MAX_DURATION_MS));
        long ts = SpotifyJson.number(player.get("timestamp"), 0, Long.MAX_VALUE);
        long server = SpotifyJson.number(top.get("server_timestamp_ms"), 0, Long.MAX_VALUE);
        long speed = SpotifyJson.number(player.get("playback_speed"), 0, 8);
        boolean playing = Boolean.TRUE.equals(player.get("is_playing"));
        boolean buffering = Boolean.TRUE.equals(player.get("is_buffering"));
        if (playing && !buffering && speed > 0 && ts > 0 && server > ts) {
            pos += (server - ts) * speed;
        }
        if (dur > 0 && pos > dur) pos = dur;
        return new Snapshot(clean(title), clean(artist), pos, dur, playing);
    }

    private static Object first(Map<String, Object> md, String... keys) {
        for (String key : keys) {
            Object value = md.get(key);
            if (value instanceof String && !((String) value).isEmpty()) return value;
        }
        return null;
    }

    private static String artistOf(Map<String, Object> md) {
        String s = SpotifyJson.string(first(md, "artist_name", "artist", "album_artist_name"));
        if (s != null && !s.isEmpty()) return s;
        List<Object> list = SpotifyJson.list(md.get("artists"));
        if (list == null) return "";
        StringBuilder out = new StringBuilder();
        for (Object entry : list) {
            Map<String, Object> a = SpotifyJson.object(entry);
            String name = a == null ? null : SpotifyJson.string(a.get("name"));
            if (name == null || name.isEmpty()) continue;
            if (out.length() > 0) out.append(", ");
            out.append(name);
        }
        return out.toString();
    }

    private static long retryAfter(HttpsURLConnection connection) {
        try {
            String header = connection.getHeaderField("Retry-After");
            if (header == null) return 0;
            long seconds = Long.parseLong(header.trim());
            return seconds < 0 ? 0 : Math.min(seconds, 7 * 86400L) * 1000L;
        } catch (RuntimeException e) { return 0; }
    }

    private static String read(InputStream stream, int max) throws IOException {
        if (stream == null) return "";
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

    /** Same display cleaning as before: bound inspected input and shown text. */
    static String clean(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(Math.min(raw.length(), MAX_TEXT));
        final int limit = Math.min(raw.length(), 4 * MAX_TEXT);
        for (int i = 0; i < limit && out.length() < MAX_TEXT;) {
            int cp = raw.codePointAt(i);
            int width = Character.charCount(cp);
            i += width;
            if (i > limit || out.length() + width > MAX_TEXT) break;
            int type = Character.getType(cp);
            if (type == Character.FORMAT || type == Character.SURROGATE) continue;
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != ' ') out.append(' ');
            } else if (!Character.isISOControl(cp)) {
                out.appendCodePoint(cp);
            }
        }
        return out.toString().trim();
    }
}
