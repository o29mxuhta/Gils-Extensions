package il.kavext.media;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** Login5 and client-token sign-in (API.md section 2, password route). Worker-thread only. */
final class SpotifyLogin5 {
    static final String CLIENT_ID = "65b708073fc0480ea92a077233ca87bd";
    static final String CLIENT_VERSION = "1.2.95.453";
    static final String USER_AGENT = "Spotify/129500453 Linux/0";
    static final String LOGIN5_USER_AGENT = "Spotify/129500453 Linux/0 (PC desktop)";
    private static final String CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken";
    private static final String LOGIN_URL = "https://login5.spotify.com/v3/login";
    private static final int IO_MS = 10_000;
    private static final int MAX_BODY = 256 * 1024;
    private static final int MAX_TRIES = 3;
    private static final long RETRY_MS = 3_000;

    static final class AuthError extends Exception {
        AuthError() { }
        AuthError(String m) { super(m); }
    }
    static final class ApiError extends Exception {
        final long retryAfterMs;
        ApiError(long retryAfterMs) { this(retryAfterMs, "api error"); }
        ApiError(long retryAfterMs, String m) { super(m); this.retryAfterMs = retryAfterMs; }
    }

    static final class LoginResult {
        final String username;
        final byte[] storedCredential;
        final String accessToken;
        final int expiresInSec;
        LoginResult(String username, byte[] storedCredential, String accessToken, int expiresInSec) {
            this.username = username; this.storedCredential = storedCredential;
            this.accessToken = accessToken; this.expiresInSec = expiresInSec;
        }
    }

    static final class Bearer {
        final String accessToken;
        final int expiresInSec;
        Bearer(String accessToken, int expiresInSec) {
            this.accessToken = accessToken; this.expiresInSec = expiresInSec;
        }
    }

    private SpotifyLogin5() { }

    // ---- client token ----

    static String fetchClientToken(String deviceId) throws IOException, ApiError {
        Proto.Writer linux = new Proto.Writer()
            .string(1, "Linux")
            .string(2, System.getProperty("os.version", ""))
            .string(3, android.os.Build.VERSION.RELEASE)
            .string(4, System.getProperty("os.arch", ""));
        Proto.Writer platform = new Proto.Writer().message(5, linux);
        Proto.Writer connectivity = new Proto.Writer().message(1, platform).string(2, deviceId);
        Proto.Writer clientData = new Proto.Writer()
            .string(1, CLIENT_VERSION)
            .string(2, CLIENT_ID)
            .message(3, connectivity);
        Proto.Writer req = new Proto.Writer()
            .varint(1, 1)
            .message(2, clientData);

        int tries = 0;
        while (true) {
            tries++;
            if (tries > MAX_TRIES) throw new ApiError(0, "client-token tries exhausted");
            Response resp = post(CLIENT_TOKEN_URL, req.toByteArray(), null, USER_AGENT, null);
            if (resp.status != 200)
                throw new ApiError(resp.retryAfterMs, "client-token HTTP " + resp.status + " " + preview(resp.body));
            TokenResponse tr;
            try {
                tr = parseTokenResponse(resp.body);
            } catch (RuntimeException e) {
                throw new ApiError(0, "client-token parse " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")")
                    + " body=" + preview(resp.body));
            }
            if (tr.responseType == 1) {
                if (tr.token == null || tr.token.isEmpty())
                    throw new ApiError(0, "client-token granted without token body=" + preview(resp.body));
                return tr.token;
            }
            if (tr.responseType != 2 || tr.challengePrefix == null)
                throw new ApiError(0, "client-token response " + tr.responseType + " body=" + preview(resp.body));
            byte[] prefix;
            try {
                prefix = SpotifyHashcash.hexDecode(tr.challengePrefix);
            } catch (IllegalArgumentException e) {
                throw new ApiError(0, "client-token prefix not hex, len=" + tr.challengePrefix.length()
                    + " [" + truncate(tr.challengePrefix, 48) + "]");
            }
            byte[] suffix = SpotifyHashcash.solve(new byte[0], prefix, tr.challengeLength);
            if (suffix == null) throw new ApiError(0, "client-token hashcash timeout len=" + tr.challengeLength);
            Proto.Writer hashCash = new Proto.Writer().string(1, SpotifyHashcash.hexUpper(suffix));
            Proto.Writer answer = new Proto.Writer().varint(1, 3).message(4, hashCash);
            Proto.Writer challengeAnswers = new Proto.Writer().string(1, tr.state).message(2, answer);
            req = new Proto.Writer().varint(1, 2).message(3, challengeAnswers);
        }
    }

    // ---- password login / stored credential ----

    static LoginResult login(String email, String password, String deviceId, String clientToken)
            throws IOException, AuthError, ApiError {
        LoginResponse resp = runLogin(
            (ctx, solutions) -> buildPasswordRequest(deviceId, email, password, ctx, solutions),
            clientToken);
        return new LoginResult(resp.username, resp.storedCredential, resp.accessToken, resp.expiresIn);
    }

    static Bearer tokenFor(String username, byte[] storedCredential, String deviceId, String clientToken)
            throws IOException, AuthError, ApiError {
        LoginResponse resp = runLogin(
            (ctx, solutions) -> buildStoredCredentialRequest(deviceId, username, storedCredential, ctx, solutions),
            clientToken);
        return new Bearer(resp.accessToken, resp.expiresIn);
    }

    private interface Builder { byte[] build(byte[] loginContext, byte[] challengeSolutions); }

    private static LoginResponse runLogin(Builder builder, String clientToken)
            throws IOException, AuthError, ApiError {
        byte[] loginContext = null, challengeSolutions = null;
        int tries = 0;
        while (true) {
            tries++;
            if (tries > MAX_TRIES) throw new ApiError(0, "login5 tries exhausted");
            Response resp = post(LOGIN_URL, builder.build(loginContext, challengeSolutions), clientToken,
                LOGIN5_USER_AGENT, "application/x-protobuf");
            if (resp.status == 400 || resp.status == 401)
                throw new AuthError("login5 HTTP " + resp.status + " " + preview(resp.body));
            if (resp.status != 200)
                throw new ApiError(resp.retryAfterMs, "login5 HTTP " + resp.status + " " + preview(resp.body));
            LoginResponse parsed = parseLoginResponse(resp.body);
            if (parsed.hasOk) return parsed;
            if (parsed.error == 1) throw new AuthError("invalid credentials");
            if (parsed.error == 5) throw new AuthError("unknown identifier");
            if (parsed.error == 4 || parsed.error == 6 || parsed.error == 8) {
                sleep(RETRY_MS);
                continue;
            }
            if (parsed.error >= 0) throw new ApiError(0, "login5 error " + parsed.error);
            if (!parsed.hasChallenges) throw new ApiError(0, "login5 no challenges body=" + preview(resp.body));
            if (parsed.hasCodeChallenge) throw new ApiError(0, "code challenge required (email code)");
            if (parsed.hashcashPrefix == null) throw new ApiError(0, "hashcash missing prefix");
            long t0 = System.nanoTime();
            byte[] suffix = SpotifyHashcash.solve(
                parsed.loginContext == null ? new byte[0] : parsed.loginContext,
                parsed.hashcashPrefix, parsed.hashcashLength);
            long elapsed = System.nanoTime() - t0;
            if (suffix == null) throw new ApiError(0, "login5 hashcash timeout len=" + parsed.hashcashLength);
            Proto.Writer duration = new Proto.Writer()
                .varint(1, elapsed / 1_000_000_000L)
                .varint(2, (int) (elapsed % 1_000_000_000L));
            Proto.Writer solution = new Proto.Writer().message(1,
                new Proto.Writer().bytes(1, suffix).message(2, duration));
            Proto.Writer solutions = new Proto.Writer().message(1, solution);
            loginContext = parsed.loginContext;
            challengeSolutions = solutions.toByteArray();
        }
    }

    private static byte[] buildPasswordRequest(String deviceId, String email, String password,
            byte[] loginContext, byte[] challengeSolutions) {
        Proto.Writer clientInfo = new Proto.Writer().string(1, CLIENT_ID).string(2, deviceId);
        Proto.Writer passwordMsg = new Proto.Writer().string(1, email).string(2, password);
        Proto.Writer req = new Proto.Writer().message(1, clientInfo);
        if (loginContext != null) req.bytes(2, loginContext);
        if (challengeSolutions != null) req.bytes(3, challengeSolutions);
        req.message(101, passwordMsg);
        return req.toByteArray();
    }

    private static byte[] buildStoredCredentialRequest(String deviceId, String username, byte[] stored,
            byte[] loginContext, byte[] challengeSolutions) {
        Proto.Writer clientInfo = new Proto.Writer().string(1, CLIENT_ID).string(2, deviceId);
        Proto.Writer storedMsg = new Proto.Writer().string(1, username).bytes(2, stored);
        Proto.Writer req = new Proto.Writer().message(1, clientInfo);
        if (loginContext != null) req.bytes(2, loginContext);
        if (challengeSolutions != null) req.bytes(3, challengeSolutions);
        req.message(100, storedMsg);
        return req.toByteArray();
    }

    // ---- HTTP ----

    private static final class Response {
        final int status;
        final byte[] body;
        final long retryAfterMs;
        Response(int status, byte[] body, long retryAfterMs) {
            this.status = status; this.body = body; this.retryAfterMs = retryAfterMs;
        }
    }

    private static Response post(String url, byte[] body, String clientToken,
            String userAgent, String contentType) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(IO_MS);
            c.setReadTimeout(IO_MS);
            c.setUseCaches(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Accept", "application/x-protobuf");
            if (contentType != null) c.setRequestProperty("Content-Type", contentType);
            c.setRequestProperty("User-Agent", userAgent);
            if (clientToken != null) c.setRequestProperty("client-token", clientToken);
            c.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream out = c.getOutputStream()) { out.write(body); }
            int status = c.getResponseCode();
            InputStream in = status >= 200 && status < 300 ? c.getInputStream() : c.getErrorStream();
            return new Response(status, in == null ? new byte[0] : read(in, MAX_BODY), retryAfter(c));
        } finally { c.disconnect(); }
    }

    private static long retryAfter(HttpsURLConnection c) {
        try {
            String h = c.getHeaderField("Retry-After");
            if (h == null) return 0;
            long s = Long.parseLong(h.trim());
            return s < 0 ? 0 : Math.min(s, 7 * 86400L) * 1000L;
        } catch (RuntimeException e) { return 0; }
    }

    private static byte[] read(InputStream stream, int max) throws IOException {
        try (InputStream in = stream) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if (data.size() + n > max) throw new IOException();
                data.write(buf, 0, n);
            }
            return data.toByteArray();
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---- diagnostics ----

    private static String preview(byte[] body) {
        if (body == null || body.length == 0) return "(empty)";
        int n = Math.min(body.length, 64);
        StringBuilder hex = new StringBuilder();
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int b = body[i] & 0xFF;
            hex.append(String.format(java.util.Locale.US, "%02x", b));
            ascii.append(b >= 0x20 && b <= 0x7E ? (char) b : '.');
        }
        return body.length + "B " + hex + " \"" + ascii + "\"";
    }

    private static String truncate(String s, int max) {
        if (s == null) return "null";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    // ---- parsing ----

    private static final class TokenResponse {
        int responseType;
        String token, state, challengePrefix;
        int challengeLength;
    }

    private static TokenResponse parseTokenResponse(byte[] body) {
        TokenResponse out = new TokenResponse();
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: out.responseType = (int) r.readVarint(); break;
                case 2: out.token = tokenFromGranted(r.bytes()); break;
                case 3: parseChallenges(r.bytes(), out); break;
                default: r.skip(wire);
            }
        }
        return out;
    }

    /**
     * GrantedTokenResponse { string token = 1; int32 expires_after_seconds = 2;
     * int32 refresh_after_seconds = 3; repeated TokenDomain domains = 4; }
     * Only the token is needed; stop as soon as it is read.
     */
    private static String tokenFromGranted(byte[] body) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            if (field == 1 && wire == 2) return new String(r.bytes(), StandardCharsets.UTF_8);
            r.skip(wire);
        }
        return null;
    }

    private static void parseChallenges(byte[] body, TokenResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: out.state = new String(r.bytes(), StandardCharsets.UTF_8); break;
                case 2: parseChallenge(r.bytes(), out); break;
                default: r.skip(wire);
            }
        }
    }

    private static void parseChallenge(byte[] body, TokenResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 4: parseHashCashParams(r.bytes(), out); break;
                default: r.skip(wire);
            }
        }
    }

    private static void parseHashCashParams(byte[] body, TokenResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: out.challengeLength = r.int32(); break;
                case 2: out.challengePrefix = new String(r.bytes(), StandardCharsets.UTF_8); break;
                default: r.skip(wire);
            }
        }
    }

    private static final class LoginResponse {
        boolean hasOk, hasChallenges, hasCodeChallenge;
        String username, accessToken;
        byte[] storedCredential, loginContext, hashcashPrefix;
        int expiresIn = 3600, error = -1, hashcashLength;
    }

    /** Lenient: keep whatever could be read; an unexpected trailing field must not lose a valid answer. */
    private static LoginResponse parseLoginResponse(byte[] body) {
        LoginResponse out = new LoginResponse();
        Proto.Reader r = new Proto.Reader(body);
        try {
            while (r.more()) {
                int tag = r.tag();
                int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
                switch (field) {
                    case 1: parseOk(r.bytes(), out); out.hasOk = true; break;
                    case 2: out.error = r.int32(); break;
                    case 3: parseLoginChallenges(r.bytes(), out); out.hasChallenges = true; break;
                    case 5: out.loginContext = r.bytes(); break;
                    default: r.skip(wire);
                }
            }
        } catch (RuntimeException ignored) {
            // Keep what was parsed; the caller decides from the fields it did get.
        }
        return out;
    }

    private static void parseOk(byte[] body, LoginResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: out.username = new String(r.bytes(), StandardCharsets.UTF_8); break;
                case 2: out.accessToken = new String(r.bytes(), StandardCharsets.UTF_8); break;
                case 3: out.storedCredential = r.bytes(); break;
                case 4: out.expiresIn = r.int32(); break;
                default: r.skip(wire);
            }
        }
    }

    private static void parseLoginChallenges(byte[] body, LoginResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: parseLoginChallenge(r.bytes(), out); break;
                default: r.skip(wire);
            }
        }
    }

    private static void parseLoginChallenge(byte[] body, LoginResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: parseLoginHashcash(r.bytes(), out); break;
                case 2: out.hasCodeChallenge = true; r.skip(wire); break;
                default: r.skip(wire);
            }
        }
    }

    private static void parseLoginHashcash(byte[] body, LoginResponse out) {
        Proto.Reader r = new Proto.Reader(body);
        while (r.more()) {
            int tag = r.tag();
            int field = Proto.Reader.field(tag), wire = Proto.Reader.wire(tag);
            switch (field) {
                case 1: out.hashcashPrefix = r.bytes(); break;
                case 2: out.hashcashLength = r.int32(); break;
                default: r.skip(wire);
            }
        }
    }
}
