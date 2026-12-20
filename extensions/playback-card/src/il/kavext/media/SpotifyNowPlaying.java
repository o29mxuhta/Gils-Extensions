package il.kavext.media;

import java.util.List;
import java.util.Map;

/** Parses GET /v1/me/player/currently-playing into a display snapshot. Pure Java and untrusted-input safe. */
final class SpotifyNowPlaying {
    static final int MAX_TEXT = 160;
    static final long MAX_DURATION_MS = 12 * 60 * 60_000L;

    static final class Snapshot {
        final String title, artist, url, artUrl;
        final boolean playing;
        final long progressMs, durationMs;

        Snapshot(String title, String artist, String url, String artUrl, boolean playing,
                long progressMs, long durationMs) {
            this.title = title;
            this.artist = artist;
            this.url = url;
            this.artUrl = artUrl;
            this.playing = playing;
            this.progressMs = progressMs;
            this.durationMs = durationMs;
        }
    }

    /** Null when nothing displayable is playing or the body is not a usable currently-playing payload. */
    static Snapshot parse(String body) {
        Object root;
        try { root = SpotifyJson.parse(body); }
        catch (RuntimeException e) { return null; }
        Map<String, Object> top = SpotifyJson.object(root);
        if (top == null) return null;
        String type = SpotifyJson.string(top.get("currently_playing_type"));
        if (type != null && !type.equals("track") && !type.equals("episode")) return null;
        Map<String, Object> item = SpotifyJson.object(top.get("item"));
        if (item == null) return null;
        String title = clean(SpotifyJson.string(item.get("name")));
        if (title.isEmpty()) return null;
        String artist = artists(item);
        String url = null;
        Map<String, Object> external = SpotifyJson.object(item.get("external_urls"));
        if (external != null) url = trackLink(SpotifyJson.string(external.get("spotify")));
        if (url == null) return null;
        String art = artUrl(item);
        long duration = SpotifyJson.number(item.get("duration_ms"), 0, MAX_DURATION_MS);
        long progress = SpotifyJson.number(top.get("progress_ms"), 0, Math.max(duration, MAX_DURATION_MS));
        if (progress < 0) progress = 0;
        boolean playing = Boolean.TRUE.equals(top.get("is_playing"));
        return new Snapshot(title, artist, url, art, playing, progress, Math.max(duration, 0));
    }

    private static String artists(Map<String, Object> item) {
        List<Object> list = SpotifyJson.list(item.get("artists"));
        StringBuilder out = new StringBuilder();
        if (list != null) {
            for (Object entry : list) {
                Map<String, Object> a = SpotifyJson.object(entry);
                if (a == null) continue;
                String name = clean(SpotifyJson.string(a.get("name")));
                if (name.isEmpty()) continue;
                if (out.length() > 0) out.append(", ");
                if (out.length() + name.length() > MAX_TEXT) break;
                out.append(name);
            }
        }
        if (out.length() == 0) {
            Map<String, Object> show = SpotifyJson.object(item.get("show"));
            if (show != null) out.append(clean(SpotifyJson.string(show.get("name"))));
        }
        return out.toString();
    }

    /** The image closest to 300px, HTTPS only. Tracks carry album.images; episodes carry images. */
    private static String artUrl(Map<String, Object> item) {
        List<Object> images = SpotifyJson.list(item.get("images"));
        if (images == null) {
            Map<String, Object> album = SpotifyJson.object(item.get("album"));
            if (album != null) images = SpotifyJson.list(album.get("images"));
        }
        if (images == null) return null;
        String best = null;
        long bestDistance = Long.MAX_VALUE;
        for (Object entry : images) {
            Map<String, Object> image = SpotifyJson.object(entry);
            if (image == null) continue;
            String url = imageLink(SpotifyJson.string(image.get("url")));
            if (url == null) continue;
            long width = SpotifyJson.number(image.get("width"), 1, 10000);
            long distance = width < 0 ? 1000 : Math.abs(width - 300);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = url;
            }
        }
        return best;
    }

    private static String trackLink(String url) {
        if (url == null || url.length() > 2048) return null;
        String canonical = url.split("[?#]", 2)[0];
        return canonical.matches("https://open[.]spotify[.]com/(track|episode)/[A-Za-z0-9]+") ? canonical : null;
    }

    static String imageLink(String url) {
        return url != null && url.length() <= 2048
            && url.matches("https://i[.]scdn[.]co/image/[A-Za-z0-9]+") ? url : null;
    }

    /** Same display cleaning as the broadcast path: bound inspected input and shown text. */
    private static String clean(String raw) {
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
