package il.kavext.media;

import java.net.URLEncoder;
import java.net.URLDecoder;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** OAuth values only. The authorization session and its single-use verifier stay in memory. */
final class SpotifyOAuth {
    static final String SCOPE = "user-read-currently-playing";
    static final String CALLBACK = "/spotify/callback";
    static final String AUTHORIZE = "https://accounts.spotify.com/authorize";
    static final String TOKEN = "https://accounts.spotify.com/api/token";
    private static final SecureRandom RANDOM = new SecureRandom();

    static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return base64(bytes);
    }

    static String challenge(String verifier) {
        try {
            return base64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String redirect(int port) { return "http://127.0.0.1:" + port + CALLBACK; }

    static String authorize(String client, int port, String verifier, String state) {
        return AUTHORIZE + "?" + form("response_type", "code", "client_id", client,
            "scope", SCOPE, "redirect_uri", redirect(port), "code_challenge_method", "S256",
            "code_challenge", challenge(verifier), "state", state);
    }

    static String form(String... pairs) {
        if (pairs.length % 2 != 0) throw new IllegalArgumentException();
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (i > 0) body.append('&');
            body.append(encode(pairs[i])).append('=').append(encode(pairs[i + 1]));
        }
        return body.toString();
    }

    /** Only a callback to the exact registered route, with one matching state, can resolve the flow. */
    static Result callback(String target, String expectedState) {
        if (target == null || target.length() > 8192 || !target.startsWith(CALLBACK + "?")) return null;
        Map<String, String> fields = new LinkedHashMap<>();
        for (String field : target.substring(CALLBACK.length() + 1).split("&")) {
            int equals = field.indexOf('=');
            if (equals < 1) return null;
            try {
                String key = decode(field.substring(0, equals));
                if (fields.put(key, decode(field.substring(equals + 1))) != null) return null;
            } catch (IllegalArgumentException badEncoding) {
                return null;
            }
        }
        String state = fields.get("state");
        if (state == null || !MessageDigest.isEqual(expectedState.getBytes(StandardCharsets.UTF_8),
                state.getBytes(StandardCharsets.UTF_8))) return null;
        String code = fields.get("code"), error = fields.get("error");
        if (error != null) return code == null ? new Result(null) : null;
        return code == null || !code.matches("[A-Za-z0-9._~-]{1,4096}") ? null : new Result(code);
    }

    private static String base64(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
    private static String decode(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    static final class Result {
        final String code;
        Result(String code) { this.code = code; }
    }
}
