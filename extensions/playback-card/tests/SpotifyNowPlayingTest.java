package il.kavext.media;

import java.util.Map;

/** Local-only parser tests; no Spotify credentials, network service or Android runtime needed. */
public final class SpotifyNowPlayingTest {
    private static int checks;

    private static final String TRACK = "{"
        + "\"is_playing\": true, \"progress_ms\": 45000, \"currently_playing_type\": \"track\","
        + "\"item\": {\"name\": \"Song \\\"One\\\" \\/ Two\", \"duration_ms\": 200000,"
        + " \"artists\": [{\"name\": \"First\"}, {\"name\": \"Second\\u00e9\"}, {\"bad\": 1}],"
        + " \"external_urls\": {\"spotify\": \"https://open.spotify.com/track/abc\"},"
        + " \"album\": {\"images\": [{\"url\": \"https://i.scdn.co/image/big\", \"width\": 640},"
        + " {\"url\": \"https://i.scdn.co/image/mid\", \"width\": 300},"
        + " {\"url\": \"http://insecure/image\", \"width\": 64}]}}}";

    public static void main(String[] args) {
        SpotifyNowPlaying.Snapshot s = SpotifyNowPlaying.parse(TRACK);
        check(s != null, "valid track parses");
        check("Song \"One\" / Two".equals(s.title), "title unescaped");
        check("First, Secondé".equals(s.artist), "artists joined and unescaped");
        check(s.playing, "playing flag");
        check(s.progressMs == 45000 && s.durationMs == 200000, "progress and duration");
        check("https://open.spotify.com/track/abc".equals(s.url), "track link");
        check("https://i.scdn.co/image/mid".equals(s.artUrl), "closest to 300px art chosen, http rejected");

        s = SpotifyNowPlaying.parse("{\"is_playing\": false, \"currently_playing_type\": \"episode\","
            + "\"item\": {\"name\": \"Episode 5\", \"show\": {\"name\": \"Podcast\"}, \"duration_ms\": 900000,"
            + "\"images\": [{\"url\": \"https://i.scdn.co/image/only\", \"width\": 640}],"
            + "\"external_urls\": {\"spotify\": \"https://open.spotify.com/episode/x\"}}}");
        check(s != null && !s.playing && "Episode 5".equals(s.title) && "Podcast".equals(s.artist)
            && "https://i.scdn.co/image/only".equals(s.artUrl), "episode with show name and own images");

        check(SpotifyNowPlaying.parse("") == null, "empty body");
        check(SpotifyNowPlaying.parse("not json") == null, "not json");
        check(SpotifyNowPlaying.parse("{\"is_playing\": true}") == null, "no item");
        check(SpotifyNowPlaying.parse("{\"currently_playing_type\": \"ad\", \"item\": {\"name\": \"Ad\"}}") == null,
            "ads not shown");
        check(SpotifyNowPlaying.parse("{\"item\": {\"name\": \"\"}}") == null, "empty title rejected");
        check(SpotifyNowPlaying.parse("{\"item\": null}") == null, "null item");
        check(SpotifyNowPlaying.parse("{\"item\": []}") == null, "item wrong type");
        check(SpotifyNowPlaying.parse("{\"item\": {\"name\": \"x\"}, \"item\": {\"external_urls\":{\"spotify\":\"https://open.spotify.com/track/abc\"},\"name\": \"y\"}}") != null,
            "duplicate keys keep parsing (last wins, display-only)");
        check(SpotifyNowPlaying.parse("{\"item\": {\"external_urls\":{\"spotify\":\"https://open.spotify.com/track/abc\"},\"name\": \"x\\uD83D\\uDE00\"}}").title.equals("x😀"),
            "surrogate pair unescaped");

        StringBuilder longName = new StringBuilder("{\"item\": {\"external_urls\":{\"spotify\":\"https://open.spotify.com/track/abc\"},\"name\": \"");
        for (int i = 0; i < 5000; i++) longName.append('a');
        longName.append("\"}}");
        s = SpotifyNowPlaying.parse(longName.toString());
        check(s != null && s.title.length() == SpotifyNowPlaying.MAX_TEXT, "oversized title bounded");

        s = SpotifyNowPlaying.parse("{\"is_playing\": true, \"progress_ms\": 99999999, \"item\": {\"name\": \"t\","
            + "\"duration_ms\": 10, \"external_urls\": {\"spotify\": \"https://open.spotify.com/track/abc\"},"
            + "\"artists\": [{\"name\": \"a\"}]}}");
        check(s != null && s.progressMs == 0 && s.durationMs == 10, "absurd progress clamped, not fatal");

        s = SpotifyNowPlaying.parse("{\"item\": {\"name\": \"t\", \"external_urls\": {\"spotify\": \"http://x/\"},"
            + "\"album\": {\"images\": [{\"url\": \"https://ok/\"}]}}}");
        check(s == null, "http track link rejected");

        s = SpotifyNowPlaying.parse("{\"item\": {\"external_urls\":{\"spotify\":\"https://open.spotify.com/track/abc\"},\"name\": \"t\\n\\u0007drop\"}}");
        check(s != null && "t drop".equals(s.title), "control characters stripped");

        check(SpotifyNowPlaying.imageLink("https://i.scdn.co.evil.invalid/image/a") == null, "reject untrusted image host");
        check(SpotifyNowPlaying.imageLink("https://i.scdn.co@elsewhere.invalid/image/a") == null, "reject image user info");
        check(SpotifyNowPlaying.parse(TRACK.replace("/track/abc", "/track/abc?si=tracking")).url.equals(
            "https://open.spotify.com/track/abc"), "drop link tracking parameter");

        try { SpotifyJson.parse("{\"a\":"); check(false, "truncated object rejected"); }
        catch (IllegalArgumentException e) { check(true, "truncated object rejected"); }
        try { SpotifyJson.parse("[1, 2"); check(false, "truncated list rejected"); }
        catch (IllegalArgumentException e) { check(true, "truncated list rejected"); }
        try { SpotifyJson.parse("{\"a\": 1} x"); check(false, "trailing data rejected"); }
        catch (IllegalArgumentException e) { check(true, "trailing data rejected"); }
        try { SpotifyJson.parse("\"\\q\""); check(false, "bad escape rejected"); }
        catch (IllegalArgumentException e) { check(true, "bad escape rejected"); }
        Map<String, Object> obj = SpotifyJson.object(SpotifyJson.parse("{\"a\": [null, true, 1.5, \"s\"]}"));
        check(obj != null && SpotifyJson.list(obj.get("a")).size() == 4, "mixed values parse");
        check(SpotifyJson.number(obj.get("a"), 0, 10) == -1, "list is not a number");

        System.out.println("Passed " + checks + " now-playing parser checks");
    }

    private static void check(boolean condition, String check) {
        if (!condition) throw new AssertionError(check);
        checks++;
    }
}
