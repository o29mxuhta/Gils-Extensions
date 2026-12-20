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

public class Media implements KavExtension {
    private static final String LISTENER = "uk.noammm.kav.MediaListener";
    private static final String SPOTIFY_METADATA = "com.spotify.music.metadatachanged";
    private static final String SPOTIFY_PLAYBACK = "com.spotify.music.playbackstatechanged";
    private static final String LISTENER_SETTING = "enabled_notification_listeners";
    private static final int POLL_SECONDS = 2;
    private static final int SPOTIFY_COALESCE_MS = 500;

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
        final String link;
        final long posMs, durMs, atMs;

        NowPlaying(String title, String sub, String track, boolean playing, Bitmap art,
                MediaController controller, String link, long posMs, long durMs, long atMs) {
            this.title = title; this.sub = sub; this.track = track;
            this.playing = playing; this.art = art; this.controller = controller;
            this.link = link; this.posMs = posMs; this.durMs = durMs; this.atMs = atMs;
        }

        boolean sameBanner(NowPlaying other) {
            return other != null && title.equals(other.title) && sub.equals(other.sub)
                && playing == other.playing && art == other.art
                && (controller == null) == (other.controller == null)
                && Objects.equals(link, other.link)
                && durMs == other.durMs && Math.abs(posMs - other.posMs) < 2500;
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
    private SpotifyCluster.Snapshot apiNow;
    private long apiAt = Long.MIN_VALUE;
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
    private static final long API_PLAYING_MAX_MS = 5_000;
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
    private NowPlaying shown;

    private Kav kav;
    private Context app;
    private SpotifyConnection connection;
    private Handler ui;
    private Kav.Card banner;
    private MediaSessionManager manager;
    private ComponentName listenerComponent;
    private final Map<String, String> labels = new HashMap<>();
    private boolean localeHe;
    private final SpotifyBroadcastState spotify = new SpotifyBroadcastState();
    private static final class Signal implements SpotifyMailbox.Timed {
        final String title, artist;
        final long wall, elapsed, sent;
        final boolean playing;

        Signal(String title, String artist, boolean playing, long wall, long elapsed, long sent) {
            this.title = title; this.artist = artist; this.playing = playing;
            this.wall = wall; this.elapsed = elapsed; this.sent = sent;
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
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(spotifyReceiver, filter, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(spotifyReceiver, filter);
            receiverRegistered = true;
        } catch (RuntimeException ignored) { }
    }

    private void unsubscribeSpotify() {
        if (!receiverRegistered) return;
        receiverRegistered = false;
        try { app.unregisterReceiver(spotifyReceiver); }
        catch (RuntimeException ignored) { }
    }

    private void refreshSpotify() {
        publish(displayBanner());
        if (spotifyExpiry != null) spotifyExpiry.cancel(false);
        spotifyExpiry = null;
        long expiresIn = spotify.untilNextExpiry(SystemClock.elapsedRealtime());
        if (expiresIn > 0) spotifyExpiry = worker.schedule(this::refreshSpotify, expiresIn, TimeUnit.MILLISECONDS);
    }

    private NowPlaying displayBanner() {
        if (connection != null && connection.isConnected() && apiNow != null
                && SystemClock.elapsedRealtime() - apiAt < SpotifyBroadcastState.TRACK_TTL_MS) {
            return new NowPlaying(apiNow.title, apiNow.artist, "", apiNow.playing, null, null, null,
                apiNow.positionMs, apiNow.durationMs, apiAt);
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
    }

    private void pollApi() {
        apiPoll = null;
        if (!navVisible || !connection.isConnected()) return;
        SpotifyConnection.Poll poll = connection.pollNowPlaying();
        long delay;
        if (!poll.failed) {
            apiBackoffMs = 0;
            apiNow = poll.now;
            apiAt = SystemClock.elapsedRealtime();
            if (apiNow != null && apiNow.playing && apiNow.durationMs > apiNow.positionMs) {
                delay = Math.min(apiNow.durationMs - apiNow.positionMs + API_TRACK_EXTRA_MS, API_PLAYING_MAX_MS);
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

    private void observeAccess() {
        try {
            app.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(LISTENER_SETTING), false, accessObserver);
        } catch (RuntimeException ignored) { }
        updateAccess();
    }

    private void updateAccess() {
        boolean grant = false;
        try { grant = hasAccess(app, listenerComponent); }
        catch (RuntimeException ignored) { }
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
        return new NowPlaying(now.title, now.artist, "", false, null, null, null, 0, 0, 0);
    }

    @Override public void start(final Kav kav) {
        this.kav = kav;
        this.localeHe = "he".equals(kav.locale());
        this.app = kav.context();
        this.connection = new SpotifyConnection(app);
        kav.settingsScreen((c, ignored) -> setup(c));
        this.ui = new Handler(Looper.getMainLooper());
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
        redrawPending.set(false);
        final NowPlaying next = latest;
        if (sameDisplay(shown, next)) return;
        shown = next;
        kav.part("nav.banner", "replace", banner);
    }

    static boolean sameDisplay(NowPlaying first, NowPlaying second) {
        return first == null ? second == null : first.sameBanner(second);
    }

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

    private static final class Player {
        final MediaController controller;
        final int state;
        Player(MediaController controller, int state) {
            this.controller = controller; this.state = state;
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
            try { ps = mc.getPlaybackState(); }
            catch (RuntimeException e) { continue; }
            if (ps == null) continue;
            int state = ps.getState();
            int rank = rankOf(state);
            if (rank < 0) continue;
            long moved = ps.getLastPositionUpdateTime();
            if (rank > bestRank || (rank == bestRank && moved > bestTime)) {
                best = mc; bestRank = rank; bestState = state; bestTime = moved;
            }
        }
        return best == null ? null : new Player(best, bestState);
    }

    private NowPlaying describe(Player player, NowPlaying previous) {
        if (player == null) return null;
        try {
            MediaController mc = player.controller;
            MediaMetadata md = mc.getMetadata();
            String pkg = mc.getPackageName();
            String label = labelFor(pkg);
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
            String sub;
            if (title == null || title.isEmpty()) {
                title = label;
                sub = artist;
            } else {
                sub = artist;
            }
            String track = pkg + "\n" + id + "\n" + title + "\n" + artist;
            long dur = 0, pos = 0, at = SystemClock.elapsedRealtime();
            try {
                PlaybackState ps = mc.getPlaybackState();
                if (md != null) dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (ps != null) {
                    pos = ps.getPosition();
                    long last = ps.getLastPositionUpdateTime();
                    if (player.state == PlaybackState.STATE_PLAYING && last > 0) {
                        long delta = at - last;
                        if (delta > 0) pos += delta;
                    }
                }
            } catch (RuntimeException ignored) { }
            if (dur < 0) dur = 0;
            if (pos < 0) pos = 0;
            if (dur > 0 && pos > dur) pos = dur;
            return new NowPlaying(title, sub, track, player.state == PlaybackState.STATE_PLAYING, null, mc, null,
                pos, dur, at);
        } catch (RuntimeException e) {
            return null;
        }
    }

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
            } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) { }
        }
        if (label == null) label = packageLabel(pkg);
        labels.put(pkg, label);
        return label;
    }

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

    private static String fmt(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60);
    }

    private static void addPosition(Context c, LinearLayout col, NowPlaying n, int color) {
        if (n.durMs <= 0) return;
        final TextView pos = new TextView(c);
        pos.setTextSize(12);
        pos.setTextColor(color);
        pos.setSingleLine(true);
        pos.setGravity(android.view.Gravity.CENTER);
        pos.setTextDirection(View.TEXT_DIRECTION_LTR);
        final long base = n.posMs, dur = n.durMs, at = n.atMs;
        final boolean playing = n.playing;
        final Runnable tick = new Runnable() {
            @Override public void run() {
                long p = base;
                if (playing) { long d = SystemClock.elapsedRealtime() - at; if (d > 0) p += d; }
                if (p < 0) p = 0;
                if (p > dur) p = dur;
                pos.setText(fmt(p) + " / " + fmt(dur));
                if (playing) pos.postDelayed(this, 1000);
            }
        };
        pos.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { pos.removeCallbacks(tick); tick.run(); }
            @Override public void onViewDetachedFromWindow(View v) { pos.removeCallbacks(tick); }
        });
        col.addView(pos, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private View view(Context c, NowPlaying n) {
        boolean rtl = bannerRtl(n.title, n.sub, localeHe);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER);
        col.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        col.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        col.setMinimumWidth(c.getResources().getDisplayMetrics().widthPixels - dp(c, 80));
        TextView title = line(c, n.title, 16, 0xFFFFFFFF, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        col.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!n.sub.isEmpty()) addLine(c, col, n.sub, 13, 0xFFB0B0B8, 1, true, true);
        addPosition(c, col, n, 0xFFB0B0B8);
        return col;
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

    private View spotifyView(Context c, NowPlaying n) {
        int ink = 0xFFF1F1F1, subtle = 0xFFC5C5CE;
        boolean rtl = bannerRtl(n.title, n.sub, localeHe);
        LinearLayout col = new LinearLayout(c);
        darkCard(c, col);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER);
        col.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        col.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
        col.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        col.setMinimumWidth(Math.max(1, c.getResources().getDisplayMetrics().widthPixels - dp(c, 80)));
        TextView title = line(c, n.title, 16, ink, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        col.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!n.sub.isEmpty()) addLine(c, col, n.sub, 13, subtle, 1, true, true);
        addPosition(c, col, n, subtle);
        return col;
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
        addLine(c, col, he ? "חיבור חשבון Spotify" : "Spotify account connection",
            16, ink, 18, false, false);
        addLine(c, col,
            he ? "אופציונלי. קריאה בלבד של מה שמתנגן, בלי שליטה בניגון. כשהחשבון מחובר הכרטיס מציג שיר, אמן ומיקום מ־Spotify; בלי חיבור, השידור מהמכשיר ממשיך לעבוד."
               : "Optional. Read-only access to what's playing, with no playback controls. While connected the card shows the song, artist and position from Spotify; without a connection, device broadcast still works.",
            14, subtle, 5, false, false);
        addLine(c, col,
            he ? "פרטיות: הסיסמה נשלחת ל־Spotify פעם אחת ואינה נשמרת. הכרטיס מבקש מ־Spotify את פרטי השיר רק כשהניווט מוצג. המידע נשאר בזיכרון הטלפון ולא נשלח לשרת של Kav. אסימון החשבון נשמר מוצפן במכשיר ונמחק בניתוק."
               : "Privacy: The password is sent to Spotify once and is not stored. The card asks Spotify for the track only while navigation is on screen. Playback details stay in phone memory and are not sent to a Kav server. The account credential is encrypted on this device and removed on disconnect.",
            13, subtle, 6, false, false);
        addConnectionStatus(c, col, he, subtle);
    }

    private void addConnectionStatus(Context c, LinearLayout col, boolean he, int subtle) {
        TextView status = line(c, "", 14, subtle, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(c, 8);
        col.addView(status, statusParams);

        android.widget.EditText email = new android.widget.EditText(c);
        email.setHint(he ? "אימייל או שם משתמש" : "Email or username");
        email.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setSingleLine(true);
        col.addView(email, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.EditText password = new android.widget.EditText(c);
        password.setHint(he ? "סיסמה" : "Password");
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSingleLine(true);
        col.addView(password, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
            boolean offer = state == SpotifyConnection.Status.DISCONNECTED
                || state == SpotifyConnection.Status.FAILED;
            connect.setVisibility(offer ? View.VISIBLE : View.GONE);
            email.setVisibility(offer ? View.VISIBLE : View.GONE);
            password.setVisibility(offer ? View.VISIBLE : View.GONE);
            disconnect.setVisibility(state == SpotifyConnection.Status.CONNECTED
                || state == SpotifyConnection.Status.CONNECTING
                || state == SpotifyConnection.Status.FAILED ? View.VISIBLE : View.GONE);
            disconnect.setText(state == SpotifyConnection.Status.CONNECTING
                ? (he ? "ביטול" : "Cancel") : (he ? "ניתוק" : "Disconnect"));
            switch (state) {
                case NOT_CONFIGURED:
                    status.setText(he ? "חיבור לחשבון עדיין לא הוגדר." : "Account connection is not configured yet."); break;
                case CONNECTED:
                    status.setText(he ? "מחובר." : "Connected."); break;
                case CONNECTING:
                    status.setText(he ? "מתחבר ל־Spotify…" : "Signing in to Spotify…"); break;
                case CHECKING:
                    status.setText(he ? "בודק חיבור…" : "Checking connection…"); break;
                case FAILED: {
                    String err = connection.lastError();
                    status.setText((he ? "החיבור לא הושלם. אפשר לנסות שוב." : "Could not finish. You can try again.")
                        + (err.isEmpty() ? "" : "\n" + err));
                    break;
                }
                default:
                    status.setText(he ? "לא מחובר." : "Not connected.");
            }
        };
        render.changed(connection.status());
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                connection.observe(render);
                render.changed(connection.status());
            }
            @Override public void onViewDetachedFromWindow(View view) { connection.unobserve(render); }
        });
        connect.setOnClickListener(v -> {
            String e = email.getText().toString().trim();
            String p = password.getText().toString();
            if (e.isEmpty() || p.isEmpty()) {
                status.setText(he ? "צריך למלא אימייל וסיסמה." : "Enter an email and password.");
                return;
            }
            password.setText("");
            connection.connect(e, p);
        });
        disconnect.setOnClickListener(v -> connection.disconnect());
    }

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
