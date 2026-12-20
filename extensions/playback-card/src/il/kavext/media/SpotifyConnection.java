package il.kavext.media;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Login5 sign-in and Connect cluster polling (API.md sections 2 and 8). */
final class SpotifyConnection {
    enum Status { NOT_CONFIGURED, CHECKING, DISCONNECTED, CONNECTING, CONNECTED, FAILED }
    interface Listener { void changed(Status status); }

    static final class Poll {
        final SpotifyCluster.Snapshot now;
        final boolean failed;
        final long retryAfterMs;
        Poll(SpotifyCluster.Snapshot now, boolean failed, long retryAfterMs) {
            this.now = now; this.failed = failed; this.retryAfterMs = retryAfterMs;
        }
    }

    private static final long ACCESS_EARLY_MS = 60_000;
    private static final long CLIENT_TOKEN_TTL_MS = 600_000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Kav Spotify sign-in");
        t.setDaemon(true);
        return t;
    });
    private final SpotifyCredentialStore store;
    private final String deviceId;
    private volatile Status status = Status.CHECKING;
    private volatile String lastError = "";
    private int revision;
    private final java.util.Set<Listener> observers = new java.util.HashSet<>();
    private final Object tokenLock = new Object();
    private String bearerToken;
    private long bearerExpiresAt;
    private String cachedClientToken;
    private long cachedClientTokenUntil;
    private volatile String country = "";

    SpotifyConnection(Context app) {
        this.store = new SpotifyCredentialStore(app);
        this.deviceId = deviceId(app);
        worker.execute(() -> {
            synchronized (this) {
                try { status = store.read() == null ? Status.DISCONNECTED : Status.CONNECTED; }
                catch (Exception e) { status = Status.FAILED; }
                notifyObserver();
            }
        });
    }

    Status status() { return status; }
    String lastError() { return lastError; }
    boolean isConnected() { return status == Status.CONNECTED; }
    void setCountry(String country) { this.country = country == null ? "" : country; }

    synchronized void observe(Listener listener) { observers.add(listener); notifyObserver(); }
    synchronized void unobserve(Listener listener) { observers.remove(listener); }

    synchronized void connect(String email, String password) {
        if (status == Status.CONNECTING || status == Status.CONNECTED || status == Status.CHECKING) return;
        int attempt = ++revision;
        status = Status.CONNECTING;
        lastError = "";
        notifyObserver();
        worker.execute(() -> signIn(email, password, attempt));
    }

    synchronized void disconnect() {
        int attempt = ++revision;
        status = Status.CHECKING;
        lastError = "";
        notifyObserver();
        worker.execute(() -> {
            synchronized (this) {
                if (attempt != revision) return;
                try {
                    store.clear();
                    synchronized (tokenLock) { bearerToken = null; }
                    status = Status.DISCONNECTED;
                } catch (Exception e) { status = Status.FAILED; }
                notifyObserver();
            }
        });
    }

    private void signIn(String email, String password, int attempt) {
        lastError = "";
        String stage = "client token";
        try {
            String clientToken = clientToken();
            stage = "password login";
            SpotifyLogin5.LoginResult result = SpotifyLogin5.login(email, password, deviceId, clientToken);
            synchronized (this) { if (attempt != revision) return; }
            stage = "store";
            store.write(result.username, result.storedCredential);
            synchronized (tokenLock) {
                bearerToken = result.accessToken;
                bearerExpiresAt = expiry(result.expiresInSec);
            }
            finish(attempt, Status.CONNECTED);
        } catch (Exception e) {
            String msg = stage + ": " + e.getClass().getSimpleName();
            if (e.getMessage() != null && !e.getMessage().isEmpty()) msg += " — " + e.getMessage();
            lastError = msg;
            android.util.Log.w("KavSpotify", "sign-in failed: " + msg, e);
            finish(attempt, Status.FAILED);
        }
    }

    private synchronized void finish(int attempt, Status result) {
        if (attempt != revision) return;
        status = result;
        notifyObserver();
    }

    private void notifyObserver() {
        ui.post(() -> {
            Listener[] latest;
            synchronized (this) { latest = observers.toArray(new Listener[0]); }
            for (Listener o : latest) o.changed(status);
        });
    }

    Poll pollNowPlaying() {
        if (!isConnected()) return new Poll(null, false, 0);
        try {
            SpotifyCluster.Snapshot now = SpotifyCluster.fetch(
                SpotifyCluster.spclientBase(), country, bearer(), clientToken());
            return new Poll(now, false, 0);
        } catch (SpotifyLogin5.AuthError | SpotifyCluster.AuthError e) {
            revoke();
            return new Poll(null, true, 0);
        } catch (SpotifyLogin5.ApiError e) {
            return new Poll(null, true, e.retryAfterMs);
        } catch (SpotifyCluster.ApiError e) {
            return new Poll(null, true, e.retryAfterMs);
        } catch (Exception e) {
            return new Poll(null, true, 0);
        }
    }

    private String bearer() throws Exception {
        synchronized (tokenLock) {
            long now = SystemClock.elapsedRealtime();
            if (bearerToken != null && now < bearerExpiresAt) return bearerToken;
            SpotifyCredentialStore.Credential c = store.read();
            if (c == null) throw new SpotifyLogin5.AuthError("no stored credential");
            SpotifyLogin5.Bearer token = SpotifyLogin5.tokenFor(c.username, c.stored, deviceId, clientToken());
            bearerToken = token.accessToken;
            bearerExpiresAt = expiry(token.expiresInSec);
            return bearerToken;
        }
    }

    private long expiry(int expiresInSec) {
        long ms = Math.max(60, expiresInSec) * 1000L;
        return SystemClock.elapsedRealtime() + ms - Math.min(ACCESS_EARLY_MS, ms / 2);
    }

    private synchronized String clientToken() throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (cachedClientToken != null && now < cachedClientTokenUntil) return cachedClientToken;
        String token = SpotifyLogin5.fetchClientToken(deviceId);
        cachedClientToken = token;
        cachedClientTokenUntil = now + CLIENT_TOKEN_TTL_MS;
        return token;
    }

    private void revoke() {
        synchronized (tokenLock) {
            try { store.clear(); } catch (Exception ignored) { }
            bearerToken = null;
        }
        synchronized (this) {
            if (status != Status.CONNECTED) return;
            status = Status.DISCONNECTED;
            notifyObserver();
        }
    }

    private static String deviceId(Context app) {
        android.content.SharedPreferences p =
            app.getSharedPreferences("kavext.spotify-card-private.device", Context.MODE_PRIVATE);
        String id = p.getString("id", null);
        if (id != null && id.length() >= 16) return id;
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(java.util.Locale.US, "%02x", x));
        id = sb.toString();
        p.edit().putString("id", id).commit();
        return id;
    }
}
