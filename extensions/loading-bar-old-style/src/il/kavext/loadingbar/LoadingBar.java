package il.kavext.loadingbar;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import kav.kavapp.api.Kav;
import kav.kavapp.api.KavExtension;
import kav.kavapp.api.KavUi;

// The old straight loading bar, back as a working thing: it updates Kav Dev from the fork's own releases, drawing the
// real download with its percentage as it arrives. Kav's own updater still offers the same release; this is a second way
// to take it, with the bar the app no longer draws.
//
// The APK is checked against the installed Kav Dev's signer before it goes to Android's installer, so this cannot put a
// file signed by anyone else on the phone, and the last tap is Android's own install prompt, which nothing here skips.
public class LoadingBar implements KavExtension {
    static final String OWNER = "o29mxuhta";
    static final String REPO = "Kav";
    static final String DEV_PACKAGE = "uk.noammm.kav.dev";
    static final String RELEASES = "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases?per_page=30";

    @Override public void start(Kav kav) {
        kav.screen("bar", (ctx, args) -> new BarScreen(kav, ctx).root());
    }

    static final class BarScreen {
        final Kav kav;
        final Context ctx;
        final KavUi ui;
        final boolean hebrew;
        final Handler main = new Handler(Looper.getMainLooper());
        final LinearLayout root;
        final Bar bar;
        final TextView share;
        final TextView status;
        boolean busy;

        BarScreen(Kav kav, Context ctx) {
            this.kav = kav;
            this.ctx = ctx;
            this.ui = kav.ui();
            this.hebrew = "he".equals(kav.locale());

            int pad = Math.round(ui.dp("gap4"));
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(pad, pad, pad, pad);

            root.addView(ui.header(ctx, hebrew ? "פס טעינה בסגנון הישן" : "Loading bar, old style"));

            status = new TextView(ctx);
            status.setTextSize(ui.textSize("body"));
            status.setTextColor(ui.color("text"));
            int statusPad = Math.round(ui.dp("gap3"));
            status.setPadding(0, statusPad, 0, statusPad);
            root.addView(status);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, statusPad, 0, statusPad);

            bar = new Bar(ctx, ui.color("fillStrong"), ui.color("accent"), Math.round(ui.dp("badge")));
            row.addView(bar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            share = new TextView(ctx);
            share.setText("");
            share.setTextSize(ui.textSize("subhead"));
            share.setTextColor(ui.color("textSecondary"));
            share.setPadding(statusPad, 0, statusPad, 0);
            row.addView(share);
            root.addView(row);

            TextView note = new TextView(ctx);
            note.setText(hebrew
                    ? "התוסף מוריד את עדכון Kav Dev מהגרסאות של הפורק ומציג את ההורדה האמיתית. לפני ההתקנה הוא בודק שהקובץ חתום כמו ה-Kav Dev שמותקן, ואז אנדרואיד מציגה את חלון ההתקנה שלה. העדכון שבתוך Kav ממשיך להציע את אותה גרסה בעצמו."
                    : "The extension downloads the Kav Dev update from the fork's releases and shows the real download. Before installing it checks that the file is signed as the installed Kav Dev is, and then Android shows its own install prompt. Kav's own updater still offers the same release.");
            note.setTextSize(ui.textSize("caption"));
            note.setTextColor(ui.color("textTertiary"));
            int notePad = Math.round(ui.dp("gap4"));
            note.setPadding(0, notePad, 0, notePad);
            root.addView(note);

            root.addView(ui.button(ctx, hebrew ? "בדיקת עדכון" : "Check for update", true, this::check));

            showInstalled();
        }

        View root() {
            return root;
        }

        void showInstalled() {
            status.setText(hebrew
                    ? "מותקן: " + installedVersion()
                    : "Installed: " + installedVersion());
        }

        String installedVersion() {
            try {
                return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            } catch (PackageManager.NameNotFoundException e) {
                return "?";
            }
        }

        void say(String text) {
            main.post(() -> status.setText(text));
        }

        void check() {
            if (busy) return;
            if (!DEV_PACKAGE.equals(ctx.getPackageName())) {
                say(hebrew
                        ? "התוסף הזה מעדכן את Kav Dev בלבד. זו " + ctx.getPackageName() + "."
                        : "This extension updates Kav Dev only. This is " + ctx.getPackageName() + ".");
                return;
            }
            busy = true;
            bar.setShare(0f);
            main.post(() -> share.setText(""));
            say(hebrew ? "בודק מה הגרסה האחרונה…" : "Asking what the newest release is…");
            new Thread(() -> {
                try {
                    Release newest = newestRelease();
                    if (newest == null) {
                        say(hebrew ? "לא נמצאה גרסה להורדה." : "No release to download was found.");
                        busy = false;
                        return;
                    }
                    int have = forkNumber(installedVersion());
                    int there = forkNumber(newest.version);
                    if (there <= have) {
                        say(hebrew
                                ? "אין עדכון. המותקן " + installedVersion() + ", והאחרון " + newest.version + "."
                                : "Nothing newer. Installed " + installedVersion() + ", newest " + newest.version + ".");
                        busy = false;
                        return;
                    }
                    say(hebrew ? "מוריד " + newest.version + "…" : "Downloading " + newest.version + "…");
                    File apk = download(newest);
                    main.post(() -> {
                        bar.setShare(1f);
                        share.setText("100%");
                    });
                    say(hebrew ? "בודק את החתימה…" : "Checking the signature…");
                    if (!sameSigner(apk)) {
                        say(hebrew
                                ? "הקובץ שירד לא חתום כמו ה-Kav Dev שמותקן, ולכן לא הותקן."
                                : "The file that came down is not signed as the installed Kav Dev is, so it was not installed.");
                        busy = false;
                        return;
                    }
                    say(hebrew ? "מוסר להתקנה של אנדרואיד…" : "Handing it to Android's installer…");
                    install(apk);
                    busy = false;
                } catch (Exception e) {
                    say(hebrew ? "לא הצליח: " + e.getMessage() : "Failed: " + e.getMessage());
                    busy = false;
                }
            }, "loading-bar-update").start();
        }

        // The newest release of the fork that carries a Kav Dev APK: the fork's releases are prereleases, so both lists
        // are read as one.
        Release newestRelease() throws Exception {
            JSONArray list = new JSONArray(get(RELEASES));
            Release best = null;
            for (int i = 0; i < list.length(); i++) {
                JSONObject r = list.getJSONObject(i);
                if (r.optBoolean("draft")) continue;
                String tag = r.optString("tag_name", "");
                String apkUrl = null;
                String apkName = null;
                JSONArray assets = r.optJSONArray("assets");
                if (assets != null) {
                    for (int a = 0; a < assets.length(); a++) {
                        JSONObject asset = assets.getJSONObject(a);
                        String name = asset.optString("name", "");
                        if (name.startsWith("kav-") && name.endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url", null);
                            apkName = name;
                            break;
                        }
                    }
                }
                if (apkUrl == null) continue;
                Release candidate = new Release(tag, apkUrl, apkName);
                if (best == null || forkNumber(candidate.version) > forkNumber(best.version)) best = candidate;
            }
            return best;
        }

        File download(Release release) throws IOException {
            File out = new File(ctx.getCacheDir(), release.apkName);
            HttpURLConnection c = (HttpURLConnection) new URL(release.apkUrl).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "kav-loading-bar");
            c.connect();
            long total = c.getContentLengthLong();
            try (InputStream in = c.getInputStream(); OutputStream file = new FileOutputStream(out)) {
                byte[] buffer = new byte[64 * 1024];
                long done = 0;
                int read;
                while ((read = in.read(buffer)) > 0) {
                    file.write(buffer, 0, read);
                    done += read;
                    final long now = done;
                    if (total > 0) {
                        final float part = (float) now / (float) total;
                        main.post(() -> {
                            bar.setShare(part);
                            share.setText(Math.round(part * 100) + "%");
                        });
                    } else {
                        final long mb = now / (1024 * 1024);
                        main.post(() -> share.setText(mb + " MB"));
                    }
                }
            } finally {
                c.disconnect();
            }
            return out;
        }

        // Kav's own check: the APK must be signed as the installed app is, or Android would refuse it anyway.
        boolean sameSigner(File apk) {
            try {
                PackageManager pm = ctx.getPackageManager();
                int flags = Build.VERSION.SDK_INT >= 28
                        ? PackageManager.GET_SIGNING_CERTIFICATES
                        : PackageManager.GET_SIGNATURES;
                PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
                if (archive == null) return false;
                PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(), flags);
                Set<String> a = signers(archive);
                Set<String> b = signers(installed);
                return !a.isEmpty() && a.equals(b);
            } catch (Exception e) {
                return false;
            }
        }

        @SuppressWarnings("deprecation")
        Set<String> signers(PackageInfo info) {
            Set<String> out = new HashSet<>();
            if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
                for (Signature s : info.signingInfo.getApkContentsSigners()) out.add(s.toCharsString());
            } else if (info.signatures != null) {
                for (Signature s : info.signatures) out.add(s.toCharsString());
            }
            return out;
        }

        // Android's installer, as Kav hands its own updates over: a session, the bytes, and the system's prompt.
        void install(File apk) throws Exception {
            PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id);
                 InputStream in = new java.io.FileInputStream(apk);
                 OutputStream out = session.openWrite("kav-loading-bar", 0, apk.length())) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                session.fsync(out);
            }
            Intent result = new Intent("il.kavext.loadingbar.INSTALL").setPackage(ctx.getPackageName());
            PendingIntent sender = PendingIntent.getBroadcast(ctx, id, result,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            installer.getSession(id).commit(sender.getIntentSender());
        }

        String get(String url) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "kav-loading-bar");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            try (InputStream in = c.getInputStream()) {
                byte[] bytes = new byte[8192];
                StringBuilder text = new StringBuilder();
                int read;
                while ((read = in.read(bytes)) > 0) text.append(new String(bytes, 0, read, StandardCharsets.UTF_8));
                return text.toString();
            } finally {
                c.disconnect();
            }
        }
    }

    static final class Release {
        final String version;
        final String apkUrl;
        final String apkName;

        Release(String version, String apkUrl, String apkName) {
            this.version = version;
            this.apkUrl = apkUrl;
            this.apkName = apkName;
        }
    }

    // "5.5-fork.17" is fork 17; anything without a fork number is 0, so it counts as older.
    static int forkNumber(String version) {
        if (version == null) return 0;
        int at = version.lastIndexOf("fork.");
        if (at < 0) return 0;
        StringBuilder digits = new StringBuilder();
        for (int i = at + 5; i < version.length(); i++) {
            char ch = version.charAt(i);
            if (ch < '0' || ch > '9') break;
            digits.append(ch);
        }
        if (digits.length() == 0) return 0;
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // The old bar: one straight track and a fill crossing it, no arrow and no spinner.
    static final class Bar extends View {
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box = new RectF();
        final float radius;
        final int height;
        float share;

        Bar(Context ctx, int trackColor, int fillColor, float radius) {
            super(ctx);
            this.radius = radius;
            this.height = Math.round(getResources().getDisplayMetrics().density * 6f);
            track.setColor(trackColor);
            fill.setColor(fillColor);
        }

        void setShare(float value) {
            share = Math.max(0f, Math.min(1f, value));
            setContentDescription(Math.round(share * 100) + "%");
            invalidate();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(resolveSize(0, widthSpec), height);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(radius, h / 2f);
            box.set(0f, 0f, w, h);
            canvas.drawRoundRect(box, r, r, track);
            if (share <= 0f) return;
            box.set(0f, 0f, w * share, h);
            canvas.drawRoundRect(box, r, r, fill);
        }
    }
}
