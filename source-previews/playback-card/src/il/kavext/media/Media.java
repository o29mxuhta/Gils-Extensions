package il.kavext.media;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.provider.Settings;
import android.database.ContentObserver;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import kav.kavapp.api.Kav;
import kav.kavapp.api.KavExtension;

// Shows what is playing in navigation, under the row of step dots, over the map. Any app with a media session is
// picked up, not a fixed list: the name shown is the app's own name, or a readable form of its package when Android
// hides the app from Kav. When several sessions exist, a playing one wins over a paused one.
// Reads the phone's media sessions through Kav dev's notification-listener service (MediaListener, in the fork):
// Android only lets an app with notification access list other apps' sessions. Without that access, Spotify
// can opt in to sending local display-only events. Otherwise there is no banner.
// Only the already-granted media-session mode scans. Spotify-only mode processes bounded display events;
// frequent events cannot trigger session scans. Publish only visible changes to the map UI thread.
public class Media implements KavExtension {
    private static final String LISTENER = "uk.noammm.kav.MediaListener";
    private static final String SPOTIFY_METADATA = "com.spotify.music.metadatachanged";
    private static final String SPOTIFY_PLAYBACK = "com.spotify.music.playbackstatechanged";
    private static final String LISTENER_SETTING = "enabled_notification_listeners";
    private static final int POLL_SECONDS = 2;
    private static final int SPOTIFY_COALESCE_MS = 500;
    private static final int MAX_ART_LOOKUPS = 6; // Initial lookup plus up to five retries per track.

    // Display names for common players, so they read the same as before. This is not a filter: any app with a media
    // session shows; these only keep the familiar names where the app's own name is hidden from Kav or reads oddly.
    private static final String[][] NAMES = {
        {"com.spotify.music", "Spotify"},
        {"com.google.android.youtube", "YouTube"},
        {"app.morphe.android.youtube", "YouTube Morphe"},
        {"com.google.android.apps.youtube.music", "YouTube Music"},
        {"com.soundcloud.android", "SoundCloud"},
        {"com.apple.android.music", "Apple Music"},
        {"deezer.android.app", "Deezer"},
        {"com.aspiro.tidal", "Tidal"},
        {"com.audible.application", "Audible"},
        {"com.kshirsagar.musicolet", "Musicolet"},
    };

    static final class NowPlaying {
        final String title, sub, track;
        final boolean playing;
        final Bitmap art;
        final MediaController controller;
        final String link; // Spotify Web API path only: the track's own page, opened on tap.

        NowPlaying(String title, String sub, String track, boolean playing, Bitmap art,
                MediaController controller, String link) {
            this.title = title;
            this.sub = sub;
            this.track = track;
            this.playing = playing;
            this.art = art;
            this.controller = controller;
            this.link = link;
        }

        boolean sameBanner(NowPlaying other) {
            return other != null && title.equals(other.title) && sub.equals(other.sub)
                && playing == other.playing && art == other.art
                && (controller == null) == (other.controller == null)
                && Objects.equals(link, other.link);
        }
    }

    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "Kav media");
        t.setDaemon(true);
        return t;
    });
    { worker.setRemoveOnCancelPolicy(true); }
    private volatile NowPlaying latest;
    private volatile boolean accessGranted;
    private ScheduledFuture<?> sessionScan, spotifyExpiry, apiPoll;
    // The connected-account path, worker thread only.
    private SpotifyNowPlaying.Snapshot apiNow;
    private long apiAt = Long.MIN_VALUE;
    private String apiArtUrl;
    private Bitmap apiArt;
    private long apiBackoffMs;
    private long apiNextAt;
    private final java.util.Set<View> visibleBanners = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private volatile boolean navVisible;
    private final Runnable syncVisibility = () -> {
        navVisible = !visibleBanners.isEmpty();
        worker.execute(() -> {
            if (navVisible) startApiPolling();
            else if (apiPoll != null) {
                apiPoll.cancel(false);
                apiPoll = null;
                clearApiSnapshot();
                publish(fallbackBanner());
            }
        });
    };
    private NowPlaying sessionNow;
    private static final long API_TRACK_EXTRA_MS = 2_000;
    private static final long API_PLAYING_MAX_MS = 15_000;
    private static final long API_IDLE_MS = 45_000;
    private static final long API_BACKOFF_MAX_MS = 120_000;
    private final AtomicBoolean accessCheckPending = new AtomicBoolean();
    private boolean receiverRegistered;
    private final ContentObserver accessObserver = new ContentObserver(null) {
        @Override public void onChange(boolean selfChange) {
            if (accessCheckPending.compareAndSet(false, true)) worker.execute(() -> {
                accessCheckPending.set(false);
                updateAccess();
            });
        }
    };
    private final AtomicBoolean redrawPending = new AtomicBoolean();
    // Only accessed on the UI thread. Tracks the snapshot for which a redraw was actually requested.
    private NowPlaying shown;

    private Kav kav;
    private Context app;
    private SpotifyConnection connection;
    private Handler ui;
    private Kav.Card banner;
    private int artPx;
    private MediaSessionManager manager;
    private ComponentName listenerComponent;
    private final Map<String, String> labels = new HashMap<>();
    private int artLookups;
    private boolean localeHe;
    private final SpotifyBroadcastState spotify = new SpotifyBroadcastState();
    private static final class Signal implements SpotifyMailbox.Timed {
        final String title, artist;
        final long wall, elapsed, sent;
        final boolean playing;

        Signal(String title, String artist, boolean playing, long wall, long elapsed, long sent) {
            this.title = title;
            this.artist = artist;
            this.playing = playing;
            this.wall = wall;
            this.elapsed = elapsed;
            this.sent = sent;
        }
        @Override public long sent() { return sent; }
    }
    private final SpotifyMailbox<Signal> spotifyMailbox = new SpotifyMailbox<>(
        job -> worker.schedule(job, SPOTIFY_COALESCE_MS, TimeUnit.MILLISECONDS), this::acceptSpotify);

    private void acceptSpotify(Signal metadata, Signal state) {
        if (accessGranted) return;
        boolean changed = false;
        if (metadata != null) changed |= spotify.metadata(metadata.title, metadata.artist, false,
            metadata.sent, metadata.wall, metadata.elapsed);
        if (state != null) changed |= spotify.playback(state.playing, false, state.sent, state.wall, state.elapsed);
        if (changed) refreshSpotify();
    }

    private final BroadcastReceiver spotifyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (accessGranted || intent == null || isInitialStickyBroadcast()) return;
            try {
                String action = intent.getAction();
                long wall = System.currentTimeMillis(), sent = intent.getLongExtra("timeSent", -1);
                if (sent <= 0 || sent < wall - SpotifyBroadcastState.MAX_EVENT_AGE_MS
                        || sent - wall > SpotifyBroadcastState.MAX_CLOCK_SKEW_MS) return;
                long elapsed = SystemClock.elapsedRealtime();
                if (SPOTIFY_METADATA.equals(action)) {
                    spotifyMailbox.offer(true, new Signal(bounded(intent.getStringExtra("track")),
                        bounded(intent.getStringExtra("artist")), false, wall, elapsed, sent));
                } else if (SPOTIFY_PLAYBACK.equals(action)) {
                    android.os.Bundle extras = intent.getExtras();
                    Object value = extras == null ? null : extras.get("playing");
                    if (!(value instanceof Boolean)) return;
                    spotifyMailbox.offer(false, new Signal(null, null, (Boolean) value, wall, elapsed, sent));
                }
            } catch (RuntimeException ignored) {
                // Exported broadcast data is untrusted. Never use it for actions, controls, storage or network.
            }
        }
    };

    private static String bounded(String value) {
        if (value == null || value.length() <= SpotifyBroadcastState.MAX_TEXT * 4) return value;
        return value.substring(0, SpotifyBroadcastState.MAX_TEXT * 4);
    }

    private void subscribeSpotify() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter(SPOTIFY_METADATA);
        filter.addAction(SPOTIFY_PLAYBACK);
        try {
            // These cross-app events need an exported runtime receiver on newer Android. Kav's extension API has
            // no stop callback. Like the existing scan worker, the receiver lasts until Kav's process closes.
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(spotifyReceiver, filter, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(spotifyReceiver, filter);
            receiverRegistered = true;
        } catch (RuntimeException ignored) {
            // Device/runtime may reject registration. The existing permission-on path is unaffected.
        }
    }

    private void unsubscribeSpotify() {
        if (!receiverRegistered) return;
        receiverRegistered = false;
        try { app.unregisterReceiver(spotifyReceiver); }
        catch (RuntimeException ignored) { /* Receiver already unavailable. */ }
    }

    private void refreshSpotify() {
        publish(displayBanner());
        if (spotifyExpiry != null) spotifyExpiry.cancel(false);
        spotifyExpiry = null;
        long expiresIn = spotify.untilNextExpiry(SystemClock.elapsedRealtime());
        if (expiresIn > 0) spotifyExpiry = worker.schedule(this::refreshSpotify, expiresIn, TimeUnit.MILLISECONDS);
    }

    // The connected account replaces the broadcast path; while it has nothing fresh, the broadcast still shows.
    private NowPlaying displayBanner() {
        if (connection != null && connection.isConnected() && apiNow != null
                && SystemClock.elapsedRealtime() - apiAt < SpotifyBroadcastState.TRACK_TTL_MS) {
            return new NowPlaying(apiNow.title, apiNow.artist, "", apiNow.playing, apiArt, null, apiNow.url);
        }
        return fallbackBanner();
    }

    private NowPlaying fallbackBanner() { return accessGranted ? sessionNow : spotifyBanner(); }

    private final SpotifyConnection.Listener connectionListener = state -> worker.execute(() -> {
        if (state == SpotifyConnection.Status.CONNECTED) startApiPolling();
        else stopApiPolling();
        publish(displayBanner());
        ui.post(() -> kav.part("nav.banner", "replace", banner));
    });

    private void startApiPolling() {
        if (apiPoll != null || !navVisible || !connection.isConnected()) return;
        apiPoll = worker.schedule(this::pollApi, Math.max(0, apiNextAt - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
    }

    private void stopApiPolling() {
        if (apiPoll != null) apiPoll.cancel(false);
        apiPoll = null;
        clearApiSnapshot();
    }

    private void clearApiSnapshot() {
        apiNow = null;
        apiAt = Long.MIN_VALUE;
        apiArt = null;
        apiArtUrl = null;
    }

    // Polls the Web API while connected: soon enough to catch the next track while playing, rarely while idle,
    // and backing off on errors and rate limits. Art is fetched once per track and kept only in memory.
    private void pollApi() {
        apiPoll = null;
        if (!navVisible || !connection.isConnected()) return;
        SpotifyConnection.Poll poll = connection.pollNowPlaying();
        long delay;
        if (!poll.failed) {
            apiBackoffMs = 0;
            apiNow = poll.now;
            apiAt = SystemClock.elapsedRealtime();
            if (navVisible && connection.isConnected()) fetchApiArt();
            if (apiNow != null && apiNow.playing && apiNow.durationMs > apiNow.progressMs) {
                delay = Math.min(apiNow.durationMs - apiNow.progressMs + API_TRACK_EXTRA_MS, API_PLAYING_MAX_MS);
            } else {
                delay = API_IDLE_MS;
            }
        } else {
            clearApiSnapshot();
            delay = poll.retryAfterMs > 0 ? poll.retryAfterMs
                : (apiBackoffMs = apiBackoffMs == 0 ? API_IDLE_MS : Math.min(apiBackoffMs * 2, API_BACKOFF_MAX_MS));
        }
        apiNextAt = SystemClock.elapsedRealtime() + delay;
        if (!navVisible || !connection.isConnected()) clearApiSnapshot();
        publish(displayBanner());
        startApiPolling();
    }

    private void fetchApiArt() {
        if (apiNow == null) {
            apiArt = null;
            apiArtUrl = null;
            return;
        }
        String url = apiNow.artUrl;
        if (url != null && url.equals(apiArtUrl) && apiArt != null) return;
        apiArt = null;
        apiArtUrl = null;
        if (url == null) return;
        try {
            byte[] data = SpotifyApi.downloadImage(url);
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 1024 || bounds.outHeight > 1024) return;
            apiArt = smallArt(android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length), artPx);
            apiArtUrl = url;
        } catch (RuntimeException | java.io.IOException ignored) {
            // No art this time; the banner still shows title and artist, and the next poll retries.
        }
    }

    private void observeAccess() {
        try {
            app.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(LISTENER_SETTING), false, accessObserver);
        } catch (RuntimeException ignored) {
            // Restarting Kav re-checks the grant even if the device refuses this observer.
        }
        updateAccess();
    }

    private void updateAccess() {
        boolean grant = false;
        try { grant = hasAccess(app, listenerComponent); }
        catch (RuntimeException ignored) { /* Missing or unavailable access. */ }
        accessGranted = grant;
        if (grant) {
            unsubscribeSpotify();
            spotifyMailbox.clear();
            spotify.clear();
            if (spotifyExpiry != null) spotifyExpiry.cancel(false);
            spotifyExpiry = null;
            if (sessionScan == null) {
                publish(displayBanner());
                sessionScan = worker.scheduleWithFixedDelay(this::refreshSessions, 0, POLL_SECONDS, TimeUnit.SECONDS);
            }
        } else {
            if (sessionScan != null) {
                sessionScan.cancel(false);
                sessionScan = null;
                sessionNow = null;
                publish(displayBanner());
            }
            subscribeSpotify();
            startApiPolling();
        }
    }

    private NowPlaying spotifyBanner() {
        SpotifyBroadcastState.Snapshot now = spotify.snapshot(SystemClock.elapsedRealtime());
        if (now == null) return null;
        return new NowPlaying(now.title, now.artist, "", false, null, null, null);
    }

    @Override public void start(final Kav kav) {
        this.kav = kav;
        this.localeHe = "he".equals(kav.locale());
        this.app = kav.context();
        this.connection = new SpotifyConnection(app);
        kav.settingsScreen((c, ignored) -> setup(c));
        this.ui = new Handler(Looper.getMainLooper());
        this.artPx = Math.max(1, Math.round(48 * app.getResources().getDisplayMetrics().density));
        this.banner = (c, about) -> {
            final NowPlaying now = shown;
            if (now == null && !connection.isConnected()) return null;
            View content = now == null ? null : now.controller == null ? spotifyView(c, now) : kav.ui().card(c, view(c, now));
            return trackVisibility(c, content);
        };
        kav.part("nav.banner", "replace", banner);
        manager = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
        listenerComponent = new ComponentName(app.getPackageName(), LISTENER);
        worker.execute(this::observeAccess);
        connection.observe(connectionListener);
    }

    private View trackVisibility(Context c, View content) {
        FrameLayout root = new FrameLayout(c) {
            private void update() {
                if (isAttachedToWindow() && getWindowVisibility() == View.VISIBLE && isShown()) visibleBanners.add(this);
                else visibleBanners.remove(this);
                ui.removeCallbacks(syncVisibility);
                ui.post(syncVisibility);
            }
            @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); update(); }
            @Override protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                visibleBanners.remove(this);
                ui.removeCallbacks(syncVisibility);
                ui.post(syncVisibility);
            }
            @Override protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                if (isAttachedToWindow()) update();
            }
            @Override protected void onVisibilityChanged(View changedView, int visibility) {
                super.onVisibilityChanged(changedView, visibility);
                if (isAttachedToWindow()) update();
            }
        };
        if (content == null) root.setMinimumHeight(1);
        else root.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void refreshSessions() {
        NowPlaying next = null;
        try {
            if (manager != null) next = describe(pick(manager.getActiveSessions(listenerComponent)), sessionNow);
        } catch (RuntimeException e) {
            // Access may have changed, or Android did not return a usable session list.
            updateAccess();
            if (!accessGranted) return;
        }
        sessionNow = next;
        publish(displayBanner());
    }

    private void publish(NowPlaying next) {
        final NowPlaying previous = latest;
        latest = next;
        if (!sameDisplay(previous, next) && redrawPending.compareAndSet(false, true)) {
            if (!ui.post(this::redraw)) redrawPending.set(false);
        }
    }

    private void redraw() {
        // Release the slot before reading latest, so a concurrent change is either seen now or queues the next check.
        redrawPending.set(false);
        final NowPlaying next = latest;
        if (sameDisplay(shown, next)) return;
        shown = next;
        kav.part("nav.banner", "replace", banner);
    }

    static boolean sameDisplay(NowPlaying first, NowPlaying second) {
        return first == null ? second == null : first.sameBanner(second);
    }

    // How active a playback state is: 2 playing, 1 moving between tracks (buffering, seeking, skipping), 0 paused,
    // -1 anything else (stopped, idle, error, connecting): nothing playing, nothing to show.
    static int rankOf(int state) {
        switch (state) {
            case PlaybackState.STATE_PLAYING: return 2;
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM: return 1;
            case PlaybackState.STATE_PAUSED: return 0;
            default: return -1;
        }
    }

    // The session most worth showing: playing beats buffering/skipping, which beats paused; ties go to the session
    // whose playback position moved most recently. A session without a playback state gives no evidence of playback
    // and is left out; one with an active state but no metadata still counts and shows the app's name. Null when no
    // session qualifies.
    private static final class Player {
        final MediaController controller;
        final int state;

        Player(MediaController controller, int state) {
            this.controller = controller;
            this.state = state;
        }
    }

    private static Player pick(List<MediaController> sessions) {
        if (sessions == null) return null;
        MediaController best = null;
        int bestRank = -1;
        int bestState = PlaybackState.STATE_NONE;
        long bestTime = Long.MIN_VALUE;
        for (MediaController mc : sessions) {
            if (mc == null) continue;
            final PlaybackState ps;
            try {
                ps = mc.getPlaybackState();
            } catch (RuntimeException e) {
                continue;
            }
            if (ps == null) continue;
            int state = ps.getState();
            int rank = rankOf(state);
            if (rank < 0) continue;
            long moved = ps.getLastPositionUpdateTime();
            if (rank > bestRank || (rank == bestRank && moved > bestTime)) {
                best = mc;
                bestRank = rank;
                bestState = state;
                bestTime = moved;
            }
        }
        return best == null ? null : new Player(best, bestState);
    }

    // The banner's snapshot of one session, reusing the previous artwork while the same track is on.
    private NowPlaying describe(Player player, NowPlaying previous) {
        if (player == null) return null;
        try {
            MediaController mc = player.controller;
            // A player can report an active state with no metadata at all: show the app's name.
            MediaMetadata md = mc.getMetadata();
            String pkg = mc.getPackageName();
            String label = labelFor(pkg);
            // Some players report no title: take the display title or album, then the app's name, so every active
            // session can show something.
            String title = null;
            String artist = "";
            String id = "";
            if (md != null) {
                title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (title == null || title.isEmpty()) title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                if (title == null || title.isEmpty()) title = md.getString(MediaMetadata.METADATA_KEY_ALBUM);
                artist = Objects.toString(md.getString(MediaMetadata.METADATA_KEY_ARTIST), "");
                id = Objects.toString(md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID), "");
            }
            // Only the song and its artist show. The player's name is the fallback for a session with no title.
            String sub;
            if (title == null || title.isEmpty()) {
                title = label;
                sub = artist;
            } else {
                sub = artist;
            }
            String track = pkg + "\n" + id + "\n" + title + "\n" + artist;
            final boolean sameTrack = previous != null && track.equals(previous.track);
            if (!sameTrack) artLookups = 0;
            Bitmap art = sameTrack ? previous.art : null;
            // Retry missing artwork a bounded number of times; scale each cover only once for the current track.
            if (art == null && md != null && artLookups < MAX_ART_LOOKUPS) {
                artLookups++;
                Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                art = smallArt(b, artPx);
            }
            return new NowPlaying(title, sub, track, player.state == PlaybackState.STATE_PLAYING, art, mc, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // The player app's name, once per package: the familiar name for a common player, else the app's own name,
    // else a readable form of its package when Android hides the app from Kav.
    private String labelFor(String pkg) {
        String label = labels.get(pkg);
        if (label != null) return label;
        for (String[] n : NAMES) {
            if (n[0].equals(pkg)) label = n[1];
        }
        if (label == null) {
            try {
                CharSequence l = app.getPackageManager().getApplicationLabel(app.getPackageManager().getApplicationInfo(pkg, 0));
                if (l != null && l.length() > 0) label = l.toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
                // Android 11+ can hide other apps from Kav; fall through to the package name.
            }
        }
        if (label == null) label = packageLabel(pkg);
        labels.put(pkg, label);
        return label;
    }

    // "com.google.android.apps.pocketcasts" -> "Pocketcasts": the first segment that is not a company or store prefix.
    static String packageLabel(String pkg) {
        for (String part : pkg.split("\\.")) {
            if (part.isEmpty() || part.equals("com") || part.equals("org") || part.equals("net")
                || part.equals("app") || part.equals("apps") || part.equals("android") || part.equals("google")
                || part.equals("il") || part.equals("co") || part.equals("me") || part.equals("io") || part.equals("uk") || part.equals("fm") || part.equals("tv")) {
                continue;
            }
            return Character.toUpperCase(part.charAt(0)) + part.substring(1);
        }
        return pkg;
    }

    private static Bitmap smallArt(Bitmap b, int size) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int max = Math.max(w, h);
        if (max <= size) return b;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * (float) size / max)),
            Math.max(1, Math.round(h * (float) size / max)), true);
    }

    // Match the title's first strong character; use the artist, then Kav's locale for neutral text.
    static boolean bannerRtl(String title, String artist, boolean localeHe) {
        int dir = strongDirection(title);
        if (dir == 0) dir = strongDirection(artist);
        return dir == 0 ? localeHe : dir > 0;
    }

    private static int strongDirection(String text) {
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            switch (Character.getDirectionality(cp)) {
                case Character.DIRECTIONALITY_LEFT_TO_RIGHT: return -1;
                case Character.DIRECTIONALITY_RIGHT_TO_LEFT:
                case Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC: return 1;
                default: break;
            }
        }
        return 0;
    }

    private View view(Context c, NowPlaying n) {
        float d = c.getResources().getDisplayMetrics().density;
        boolean rtl = bannerRtl(n.title, n.sub, localeHe);
        int side = dp(c, 48);
        int gap = dp(c, 10);
        // The art sits at the start edge (a Hebrew banner is the mirror), and the song's text is centred in the
        // rest. No controls: the card is display-only.
        FrameLayout box = new FrameLayout(c);
        box.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        box.setMinimumHeight(side + 2 * gap);
        // Kav's card wraps its view, and a card in a right-to-left screen puts a narrow view at the right: take the whole
        // width, so the art sits at the box's own edge.
        box.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setMinimumWidth(c.getResources().getDisplayMetrics().widthPixels - (int) (80 * d));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(rtl ? android.view.Gravity.RIGHT : android.view.Gravity.LEFT);
        TextView title = new TextView(c);
        title.setText(n.title);
        title.setTextSize(16);
        title.setSingleLine(true);
        // A title too long for the card scrolls sideways (marquee); one that fits stays put.
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        title.setGravity(android.view.Gravity.CENTER);
        title.setTextColor(0xFFFFFFFF);
        title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        TextView sub = new TextView(c);
        sub.setText(n.sub);
        sub.setTextSize(13);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setGravity(android.view.Gravity.CENTER);
        sub.setTextColor(0xFFB0B0B8);
        sub.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        col.addView(title, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(sub, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        cp.setMarginStart(side + gap);
        box.addView(col, cp);

        if (n.art != null) {
            ImageView img = new ImageView(c);
            img.setImageBitmap(n.art);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            final float rad = 10 * c.getResources().getDisplayMetrics().density;
            img.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), rad); }
            });
            img.setClipToOutline(true);
            box.addView(img, new FrameLayout.LayoutParams(side, side, android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        } else {
            box.addView(musicNote(c), new FrameLayout.LayoutParams(side, side,
                android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        }

        return box;
    }

    private static TextView line(Context c, String text, int sp, int color, boolean centered) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        t.setGravity(centered ? android.view.Gravity.CENTER : android.view.Gravity.START);
        return t;
    }

    private static void addLine(Context c, LinearLayout col, String text, int sp, int color, int topDp,
            boolean centered, boolean single) {
        TextView t = line(c, text, sp, color, centered);
        if (single) {
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, topDp);
        col.addView(t, p);
    }

    private static int dp(Context c, int size) {
        return Math.round(size * c.getResources().getDisplayMetrics().density);
    }

    // Local black-and-white fallback when no cover bitmap is available. It is decorative, not a control.
    private static View musicNote(final Context c) {
        final float d = c.getResources().getDisplayMetrics().density;
        View note = new View(c) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path flag = new android.graphics.Path();

            @Override protected void onDraw(android.graphics.Canvas cv) {
                p.setColor(0xFFFFFFFF);
                float s = getHeight() / 48f;
                float headW = 12 * s, headH = 9 * s, headCx = 19 * s, headCy = 35 * s;
                float stemL = headCx + headW / 2 - 2 * s, stemT = 9 * s;
                cv.drawOval(headCx - headW / 2, headCy - headH / 2, headCx + headW / 2, headCy + headH / 2, p);
                cv.drawRect(stemL, stemT, stemL + 2.6f * s, headCy, p);
                flag.rewind();
                flag.moveTo(stemL + 2.6f * s, stemT);
                flag.cubicTo(stemL + 12 * s, stemT + 3 * s, stemL + 12 * s, stemT + 10 * s, stemL + 7 * s, stemT + 17 * s);
                flag.cubicTo(stemL + 10 * s, stemT + 10 * s, stemL + 9 * s, stemT + 5 * s, stemL + 2.6f * s, stemT + 5 * s);
                flag.close();
                cv.drawPath(flag, p);
            }
        };
        android.graphics.drawable.GradientDrawable tile = new android.graphics.drawable.GradientDrawable();
        tile.setColor(0xFF191919);
        tile.setCornerRadius(10 * d);
        tile.setStroke(Math.max(1, Math.round(d)), 0xFF343434);
        note.setBackground(tile);
        note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return note;
    }

    private View spotifyView(Context c, NowPlaying n) {
        int ink = 0xFFF1F1F1, subtle = 0xFFC5C5CE;
        int side = dp(c, 48), gap = dp(c, 10);
        boolean rtl = bannerRtl(n.title, n.sub, localeHe);
        FrameLayout box = new FrameLayout(c);
        darkCard(c, box);
        box.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
        box.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setMinimumWidth(Math.max(1, c.getResources().getDisplayMetrics().widthPixels - dp(c, 80)));
        box.setMinimumHeight(side + dp(c, 18));
        // Title and artist are centred. The art (or note) sits at the edge matching the song's language.
        box.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        if (n.art != null) {
            // Web API cover art shows unaltered: square images scaled proportionally, never cropped or overlaid.
            ImageView img = new ImageView(c);
            img.setImageBitmap(n.art);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(img, new FrameLayout.LayoutParams(side, side,
                android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        } else {
            box.addView(musicNote(c), new FrameLayout.LayoutParams(side, side,
                android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        }
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        cp.setMarginStart(side + gap);
        box.addView(col, cp);
        TextView title = line(c, n.title, 16, ink, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        col.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!n.sub.isEmpty()) addLine(c, col, n.sub, 13, subtle, 1, true, true);
        if (n.link != null) {
            // Cover art from the Web API carries Spotify attribution and taps through to the track's own page.
            ImageView mark = new ImageView(c);
            mark.setImageBitmap(SpotifyMark.WHITE);
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams logo = new LinearLayout.LayoutParams(Math.max(70, dp(c, 72)), dp(c, 20));
            logo.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            logo.topMargin = dp(c, 10);
            logo.bottomMargin = dp(c, 8);
            col.addView(mark, logo);
            box.setOnClickListener(v -> {
                try {
                    android.content.Intent open = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(n.link));
                    open.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
                    open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(open);
                } catch (RuntimeException ignored) { /* No browser available. */ }
            });
        }
        return box;
    }

    private static void darkCard(Context c, View view) {
        android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
        card.setColor(0xFF141416);
        card.setCornerRadius(dp(c, 18));
        card.setStroke(dp(c, 1), 0xFF343439);
        view.setBackground(card);
    }

    private View setup(Context c) {
        boolean he = "he".equals(kav.locale());
        int ink = 0xFFF1F1F1, subtle = 0xFFC5C5CE;
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(he ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        darkCard(c, col);
        col.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        TextView heading = line(c, he ? "הצגת ניגון מ־Spotify" : "Spotify playback", 17, ink, false);
        heading.setTypeface(heading.getTypeface(), android.graphics.Typeface.BOLD);
        col.addView(heading);
        addLine(c, col, he ? "אם לא תרצה לחבר חשבון, הפעל שידור ב־Spotify:"
            : "If you prefer not to connect your account, turn on broadcasting in Spotify:", 14, ink, 9, false, false);
        addLine(c, col, he ? "1. פתח את Spotify" : "1. Open Spotify", 14, ink, 6, false, false);
        addLine(c, col, he ? "2. הקש על תמונת הפרופיל" : "2. Tap your profile picture", 14, ink, 3, false, false);
        addLine(c, col, he ? "3. היכנס ל־Settings and privacy (הגדרות ופרטיות)" : "3. Tap Settings and privacy", 14, ink, 3, false, false);
        addLine(c, col, he ? "4. גלול והפעל את Device Broadcast Status"
            : "4. Scroll down and turn on Device Broadcast Status", 14, ink, 3, false, false);
        LinearLayout callout = new LinearLayout(c);
        callout.setOrientation(LinearLayout.VERTICAL);
        callout.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
        android.graphics.drawable.GradientDrawable highlight = new android.graphics.drawable.GradientDrawable();
        highlight.setColor(0xFF263447);
        highlight.setCornerRadius(dp(c, 10));
        highlight.setStroke(dp(c, 1), 0xFF8FB9EF);
        callout.setBackground(highlight);
        TextView tip = line(c, he ? "הפס לא מופיע?" : "No banner?", 16, 0xFFFFFFFF, false);
        tip.setTypeface(tip.getTypeface(), android.graphics.Typeface.BOLD);
        callout.addView(tip);
        addLine(c, callout, he ? "אם כבר מתנגן שיר, נסה להחליף שיר ב־Spotify ולחזור לניווט, או חכה לשיר הבא."
            : "If a song is already playing, try switching songs in Spotify and returning to navigation, or wait for the next song.", 14, 0xFFFFFFFF, 4, false, false);
        LinearLayout.LayoutParams tipParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        tipParams.topMargin = dp(c, 12);
        col.addView(callout, tipParams);
        View rule = new View(c);
        rule.setBackgroundColor(0xFF363636);
        LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 1));
        divider.topMargin = dp(c, 10);
        col.addView(rule, divider);
        addLine(c, col, he ? "המתג משתף את פרטי הניגון עם אפליקציות במכשיר. ייתכן שהמתג לא יופיע בגרסת Spotify המותקנת אצלך."
            : "The switch shares playback details with apps on this device. It may not appear in your version of Spotify.", 14, subtle, 13, false, false);
        addLine(c, col, he ? "במצב שידור יופיעו השיר והאמן, עם תו מוזיקה במקום עטיפה."
            : "Broadcast mode shows the song and artist, with a music note instead of cover art.", 14, subtle, 4, false, false);
        addConnection(c, col, he, ink, subtle);
        return col;
    }

    private void addConnection(Context c, LinearLayout col, boolean he, int ink, int subtle) {
        addLine(c, col, he ? "חיבור חשבון Spotify (ניסוי)" : "Spotify account connection (preview)",
            16, ink, 18, false, false);
        addLine(c, col,
            he ? "אופציונלי. קריאה בלבד של מה שמתנגן, בלי שליטה בניגון ובלי גישה להתראות. כשהחשבון מחובר הכרטיס מציג שיר ועטיפה מ־Spotify; בלי חיבור, השידור מהמכשיר ממשיך לעבוד."
               : "Optional. Read-only access to what's playing, with no playback controls or notification access. While connected the card shows the song and cover art from Spotify; without a connection, device broadcast still works.",
            14, subtle, 5, false, false);
        addLine(c, col, he ? "פרטיות: הכרטיס מבקש מ־Spotify את פרטי השיר והעטיפה רק כשהניווט מוצג. המידע נשאר בזיכרון הטלפון ולא נשלח לשרת של Kav. אסימון הרענון נשמר מוצפן במכשיר ונמחק בניתוק. התוסף לא משתמש בעוגיות; מסך הכניסה של Spotify נפתח בדפדפן ופועל לפי מדיניות Spotify."
            : "Privacy: The card asks Spotify for the track and cover only while navigation is on screen. Playback details stay in phone memory and are not sent to a Kav server. The refresh token is encrypted on this device and removed on disconnect. This extension does not use cookies; Spotify's sign-in page opens in your browser under Spotify's own privacy policy.", 13, subtle, 6, false, false);
        addConnectionStatus(c, col, he, subtle);
    }

    private void addConnectionStatus(Context c, LinearLayout col, boolean he, int subtle) {
        TextView status = line(c, "", 14, subtle, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(c, 8);
        col.addView(status, statusParams);
        android.widget.Button connect = new android.widget.Button(c);
        android.widget.Button disconnect = new android.widget.Button(c);
        connect.setText(he ? "חיבור Spotify" : "Connect Spotify");
        disconnect.setText(he ? "ניתוק" : "Disconnect");
        for (android.widget.Button button : new android.widget.Button[] {connect, disconnect}) {
            button.setMinHeight(dp(c, 48));
            button.setMinimumHeight(dp(c, 48));
            button.setAllCaps(false);
            col.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        SpotifyConnection.Listener render = state -> {
            boolean offer = state == SpotifyConnection.Status.DISCONNECTED || state == SpotifyConnection.Status.FAILED;
            connect.setVisibility(offer ? View.VISIBLE : View.GONE);
            disconnect.setVisibility(state == SpotifyConnection.Status.CONNECTED || state == SpotifyConnection.Status.CONNECTING
                || state == SpotifyConnection.Status.FAILED ? View.VISIBLE : View.GONE);
            disconnect.setText(state == SpotifyConnection.Status.CONNECTING ? (he ? "ביטול" : "Cancel")
                : (he ? "ניתוק" : "Disconnect"));
            switch (state) {
                case NOT_CONFIGURED:
                    status.setText(he ? "חיבור לחשבון עדיין לא הוגדר." : "Account connection is not configured yet."); break;
                case CONNECTED:
                    status.setText(he ? "מחובר. אפשר לבטל גישה גם דרך האפליקציות בחשבון Spotify."
                        : "Connected. You can also remove access in your Spotify account's Apps settings."); break;
                case CONNECTING:
                    status.setText(he ? "אשר בדפדפן ואז חזור ל־Kav." : "Approve in the browser, then return to Kav."); break;
                case CHECKING:
                    status.setText(he ? "בודק חיבור…" : "Checking connection…"); break;
                case FAILED:
                    status.setText(he ? "החיבור לא הושלם. אפשר לנסות שוב או לנקות את החיבור המקומי."
                        : "Could not finish. You can try again or clear the local connection."); break;
                default:
                    status.setText(he ? "לא מחובר." : "Not connected.");
            }
        };
        render.changed(connection.status());
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { connection.observe(render); }
            @Override public void onViewDetachedFromWindow(View view) { connection.unobserve(render); }
        });
        connect.setOnClickListener(v -> connection.connect(c));
        disconnect.setOnClickListener(v -> connection.disconnect());
    }

    // Check the opt-in silently. Never launch a settings screen or request access.
    private static boolean hasAccess(Context app, ComponentName listener) {
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            android.app.NotificationManager notifications = app.getSystemService(android.app.NotificationManager.class);
            return notifications != null && notifications.isNotificationListenerAccessGranted(listener);
        }
        String listeners = Settings.Secure.getString(app.getContentResolver(), LISTENER_SETTING);
        if (listeners == null) return false;
        for (String entry : listeners.split(":")) {
            if (listener.equals(ComponentName.unflattenFromString(entry))) return true;
        }
        return false;
    }
}
