package il.kavext.media;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Private preview: explicit authorization, plus read-only now-playing polls while connected. */
final class SpotifyConnection {
    // Set only to the public client ID of the approved Spotify developer app. Never put a secret here.
    private static final String CLIENT_ID = "";
    private static final long LOGIN_TIMEOUT_MS = 120_000;
    private static final int IO_MS = 10_000;
    private static final long ACCESS_EARLY_MS = 60_000;
    enum Status { NOT_CONFIGURED, CHECKING, DISCONNECTED, CONNECTING, CONNECTED, FAILED }
    interface Listener { void changed(Status status); }
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Kav Spotify sign-in");
        t.setDaemon(true);
        return t;
    });
    private final SpotifyTokenStore store;
    private volatile Status status;
    private SpotifyCallbackSession current; // guarded by this
    private int revision;
    private final java.util.Set<Listener> observers = new java.util.HashSet<>(); // guarded by this
    private final Object tokenLock = new Object();
    private String accessToken; // guarded by tokenLock
    private long accessExpiresAt; // guarded by tokenLock
    private String cachedRefresh; // guarded by tokenLock

    /** now is null when nothing displayable is playing; failed marks a transient error worth retrying. */
    static final class Poll {
        final SpotifyNowPlaying.Snapshot now;
        final boolean failed;
        final long retryAfterMs;
        Poll(SpotifyNowPlaying.Snapshot now, boolean failed, long retryAfterMs) {
            this.now = now;
            this.failed = failed;
            this.retryAfterMs = retryAfterMs;
        }
    }

    SpotifyConnection(Context app) {
        store = new SpotifyTokenStore(app);
        status = CLIENT_ID.isEmpty() ? Status.NOT_CONFIGURED : Status.CHECKING;
        if (!CLIENT_ID.isEmpty()) worker.execute(() -> {
            synchronized (this) {
                try { status = store.read() == null ? Status.DISCONNECTED : Status.CONNECTED; }
                catch (Exception e) { status = Status.FAILED; }
                notifyObserver();
            }
        });
    }

    Status status() { return status; }

    boolean isConnected() { return status == Status.CONNECTED; }

    /** Worker-thread only. Polls the Web API while connected; clears the local connection when access is gone. */
    Poll pollNowPlaying() {
        if (!isConnected()) return new Poll(null, false, 0);
        try {
            String access = accessToken();
            SpotifyApi.Response response = SpotifyApi.get(SpotifyApi.NOW_PLAYING, access);
            if (response.status == 401) {
                synchronized (tokenLock) { accessToken = null; }
                access = accessToken();
                response = SpotifyApi.get(SpotifyApi.NOW_PLAYING, access);
                if (response.status == 401) throw new SpotifyApi.AuthError();
            }
            if (response.status == 204) return new Poll(null, false, 0);
            if (response.status == 403) throw new SpotifyApi.AuthError();
            if (response.status != 200) return new Poll(null, true, response.retryAfterMs);
            if (response.body.isEmpty()) return new Poll(null, false, 0);
            return new Poll(SpotifyNowPlaying.parse(response.body), false, 0);
        } catch (SpotifyApi.AuthError e) {
            revoke();
            return new Poll(null, true, 0);
        } catch (SpotifyApi.ApiError e) {
            return new Poll(null, true, e.retryAfterMs);
        } catch (Exception e) {
            return new Poll(null, true, 0);
        }
    }

    private String accessToken() throws Exception {
        synchronized (tokenLock) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (accessToken != null && now < accessExpiresAt) return accessToken;
            if (cachedRefresh == null) cachedRefresh = store.read();
            if (cachedRefresh == null) throw new SpotifyApi.AuthError();
            SpotifyApi.Tokens tokens = SpotifyApi.refreshAccess(CLIENT_ID, cachedRefresh);
            if (tokens.refresh != null && !tokens.refresh.equals(cachedRefresh)) {
                store.write(tokens.refresh);
                cachedRefresh = tokens.refresh;
            }
            accessToken = tokens.access;
            accessExpiresAt = now + tokens.expiresInSec * 1000L - Math.min(ACCESS_EARLY_MS, tokens.expiresInSec * 500L);
            return accessToken;
        }
    }

    private void revoke() {
        synchronized (tokenLock) {
            try { store.clear(); } catch (Exception ignored) { }
            accessToken = null;
            cachedRefresh = null;
        }
        synchronized (this) {
            if (status != Status.CONNECTED) return;
            status = Status.DISCONNECTED;
            notifyObserver();
        }
    }

    synchronized void observe(Listener listener) { observers.add(listener); notifyObserver(); }
    synchronized void unobserve(Listener listener) { observers.remove(listener); }

    synchronized void connect(Context context) {
        if (CLIENT_ID.isEmpty() || status == Status.CONNECTING || status == Status.CONNECTED || status == Status.CHECKING) return;
        int attempt = ++revision;
        status = Status.CONNECTING;
        notifyObserver();
        Context app = context.getApplicationContext();
        worker.execute(() -> authorize(app, attempt));
    }

    synchronized void disconnect() {
        if (CLIENT_ID.isEmpty()) return;
        int attempt = ++revision;
        if (current != null) current.close();
        current = null;
        status = Status.CHECKING;
        notifyObserver();
        worker.execute(() -> {
            synchronized (this) {
                if (attempt != revision) return;
                try {
                    synchronized (tokenLock) {
                        store.clear();
                        accessToken = null;
                        cachedRefresh = null;
                    }
                    status = Status.DISCONNECTED;
                } catch (Exception e) { status = Status.FAILED; }
                notifyObserver();
            }
        });
    }

    private void authorize(Context app, int attempt) {
        try (SpotifyCallbackSession session = new SpotifyCallbackSession(LOGIN_TIMEOUT_MS)) {
            synchronized (this) {
                if (attempt != revision) return;
                current = session;
            }
            ui.post(() -> {
                synchronized (this) {
                    if (attempt != revision || current != session || session.isClosed()) return;
                    try {
                        Intent open = new Intent(Intent.ACTION_VIEW,
                            Uri.parse(SpotifyOAuth.authorize(CLIENT_ID, session.port(), session.verifier, session.state)));
                        open.addCategory(Intent.CATEGORY_BROWSABLE);
                        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        app.startActivity(open);
                    } catch (RuntimeException e) { session.close(); }
                }
            });
            SpotifyOAuth.Result callback = session.receive();
            if (callback == null || callback.code == null) {
                finish(attempt, Status.DISCONNECTED);
                return;
            }
            synchronized (this) { if (attempt != revision) return; }
            String refresh = exchange(callback.code, session.port(), session.verifier);
            synchronized (this) {
                if (attempt != revision) return;
                store.write(refresh);
            }
            finish(attempt, Status.CONNECTED);
        } catch (Exception e) {
            finish(attempt, Status.FAILED);
        }
    }

    private synchronized void finish(int attempt, Status result) {
        if (attempt != revision) return;
        current = null;
        status = result;
        notifyObserver();
    }

    private void notifyObserver() {
        ui.post(() -> {
            Listener[] latest;
            synchronized (this) { latest = observers.toArray(new Listener[0]); }
            for (Listener observer : latest) observer.changed(status);
        });
    }

    private static String exchange(String code, int port, String verifier) throws Exception {
        byte[] request = SpotifyOAuth.form("grant_type", "authorization_code", "code", code,
            "redirect_uri", SpotifyOAuth.redirect(port), "client_id", CLIENT_ID, "code_verifier", verifier)
            .getBytes(StandardCharsets.US_ASCII);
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
            if (connection.getResponseCode() != 200) throw new IOException();
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = stream.read(buf)) != -1;) {
                    if (data.size() + n > 16384) throw new IOException();
                    data.write(buf, 0, n);
                }
                JSONObject token = new JSONObject(data.toString("UTF-8"));
                if (!SpotifyOAuth.SCOPE.equals(token.optString("scope").trim())
                        || !"bearer".equalsIgnoreCase(token.optString("token_type"))) throw new IOException();
                String refresh = token.optString("refresh_token", "");
                if (refresh.isEmpty() || refresh.length() > 4096) throw new IOException();
                return refresh;
            }
        } finally { connection.disconnect(); }
    }

}
