package il.kavext.loadingbar;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.widget.HorizontalScrollView;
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
    // Which app this runs in decides whose releases it follows: Kav Dev follows the fork's, official Kav follows Kav's
    // own. A wrong choice cannot install anything, because the signer check comes before the installer.
    static final String DEV_PACKAGE = "uk.noammm.kav.dev";
    static final String KAV_PACKAGE = "uk.noammm.kav";
    static final String FORK_OWNER = "o29mxuhta";
    static final String KAV_OWNER = "ImNoammm";
    static final String REPO = "Kav";

    static String releasesUrl(String owner) {
        return "https://api.github.com/repos/" + owner + "/" + REPO + "/releases?per_page=30";
    }

    static String ownerFor(String pkg) {
        if (DEV_PACKAGE.equals(pkg)) return FORK_OWNER;
        if (KAV_PACKAGE.equals(pkg)) return KAV_OWNER;
        return null;
    }

    @Override public void start(Kav kav) {
        // The page: the bar on its own, and the download Kav Dev's update from here, for a Kav without the part below.
        kav.screen("bar", (ctx, args) -> new BarScreen(kav, ctx).root());
        // Kav's own update prompt and Settings › Updates, told the share as it arrives (Kav pull request 320): the old
        // bar, with its percentage, right under Kav's notes, on every update Kav offers.
        kav.part("update.status", "after", (ctx, about) -> new PartBar(ctx, kav.ui(), about).root());
    }


    // The look chosen on the extension's page. Both bars read it when they are made, the one in Kav's update prompt and
    // the one on the page, so a choice made here is what Kav's own prompt draws.
    static final String PREFS = "loading-bar-old-style";
    static final String KEY_COLOR = "color";
    static final String KEY_STYLE = "style";
    static final String[] COLORS = {"accent", "blue", "green", "orange", "purple"};
    static final int[] COLOR_ARGB = {0, 0xFF3B82F6, 0xFF22A06B, 0xFFF59E0B, 0xFF8B5CF6};
    static final String[] STYLES = {"classic", "segments", "thin", "stripes"};

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String chosenColor(Context ctx) {
        return prefs(ctx).getString(KEY_COLOR, "accent");
    }

    static String chosenStyle(Context ctx) {
        return prefs(ctx).getString(KEY_STYLE, "classic");
    }

    static void choose(Context ctx, String key, String value) {
        prefs(ctx).edit().putString(key, value).apply();
    }

    // "accent" is Kav's own accent colour as the theme sets it now, so the bar follows the colour chosen in Kav.
    static int colorFor(KavUi ui, String key) {
        for (int i = 1; i < COLORS.length; i++) {
            if (COLORS[i].equals(key)) return COLOR_ARGB[i];
        }
        int accent = ui.color("accent");
        return accent == 0 ? COLOR_ARGB[1] : accent;
    }

    static String colorName(String key, boolean hebrew) {
        String k = key == null ? "accent" : key;
        switch (k) {
            case "blue": return hebrew ? "\u05db\u05d7\u05d5\u05dc" : "Blue";
            case "green": return hebrew ? "\u05d9\u05e8\u05d5\u05e7" : "Green";
            case "orange": return hebrew ? "\u05db\u05ea\u05d5\u05dd" : "Orange";
            case "purple": return hebrew ? "\u05e1\u05d2\u05d5\u05dc" : "Purple";
            default: return hebrew ? "\u05e6\u05d1\u05e2 \u05d4\u05d4\u05d3\u05d2\u05e9\u05d4" : "Accent";
        }
    }

    static String styleName(String key, boolean hebrew) {
        String k = key == null ? "classic" : key;
        switch (k) {
            case "segments": return hebrew ? "\u05de\u05e7\u05d8\u05e2\u05d9\u05dd" : "Segments";
            case "thin": return hebrew ? "\u05d3\u05e7" : "Thin";
            case "stripes": return hebrew ? "\u05e4\u05e1\u05d9\u05dd" : "Stripes";
            default: return hebrew ? "\u05e7\u05dc\u05d0\u05e1\u05d9" : "Classic";
        }
    }

    // The bar inside Kav's own update prompt. about: {"version": "5.5-fork.19", "share": 0.42}, share -1 when nothing is
    // downloading, in which case this draws nothing at all.
    static final class PartBar {
        final LinearLayout row;
        final Bar bar;
        final TextView share;

        PartBar(Context ctx, KavUi ui, String about) {
            double value = -1;
            try {
                value = new JSONObject(about == null || about.isEmpty() ? "{}" : about).optDouble("share", -1);
            } catch (Exception ignored) {
            }
            float shown = value < 0 ? 0f : (float) Math.min(1.0, value);

            row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int pad = Math.round(ui.dp("gap2"));
            row.setPadding(0, pad, 0, pad);

            bar = new Bar(ctx, ui.color("fillStrong"), colorFor(ui, chosenColor(ctx)), Math.round(ui.dp("badge")), chosenStyle(ctx));
            row.addView(bar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            share = new TextView(ctx);
            share.setTextSize(ui.textSize("subhead"));
            share.setTextColor(ui.color("textSecondary"));
            int sharePad = Math.round(ui.dp("gap3"));
            share.setPadding(sharePad, 0, sharePad, 0);
            row.addView(share);

            if (value < 0) {
                row.setVisibility(View.GONE);
            } else {
                bar.setShare(shown);
                share.setText(Math.round(shown * 100) + "%");
            }
        }

        View root() {
            return row;
        }
    }

    static final class BarScreen {
        final Kav kav;
        final Context ctx;
        final KavUi ui;
        final boolean hebrew;
        final Handler main = new Handler(Looper.getMainLooper());
        final LinearLayout root;
        final LinearLayout settings;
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

            settings = new LinearLayout(ctx);
            settings.setOrientation(LinearLayout.VERTICAL);
            root.addView(settings);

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

            bar = new Bar(ctx, ui.color("fillStrong"), colorFor(ui, chosenColor(ctx)), Math.round(ui.dp("badge")), chosenStyle(ctx));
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
                    ? "הסגנון והצבע שנבחרים כאן הם מה שהפס יצייר גם בחלון העדכון של Kav ובהגדרות › עדכונים, בכל עדכון. \"צבע ההדגשה\" הוא הצבע שנבחר ב-Kav עצמה. התוסף מוריד את העדכון של האפליקציה שבתוכה הוא רץ ומציג את ההורדה האמיתית: Kav Dev מקבל את הגרסאות של הפורק, ו-Kav הרשמית את אלה של Kav. לפני ההתקנה הוא בודק שהקובץ חתום כמו האפליקציה שמותקנת, ואז אנדרואיד מציגה את חלון ההתקנה שלה."
                    : "The style and colour chosen here are what the bar draws in Kav's own update prompt and in Settings › Updates too, on every update. \"Accent\" is the colour chosen in Kav itself. The extension downloads the update of the app it runs in and shows the real download: Kav Dev takes the fork's releases, official Kav takes Kav's own. Before installing it checks the file is signed as the installed app is, and then Android shows its own install prompt.");
            note.setTextSize(ui.textSize("caption"));
            note.setTextColor(ui.color("textTertiary"));
            int notePad = Math.round(ui.dp("gap4"));
            note.setPadding(0, notePad, 0, notePad);
            root.addView(note);

            root.addView(ui.button(ctx, hebrew ? "בדיקת עדכון" : "Check for update", true, this::check));

            showSettings();
            showInstalled();
        }

        View root() {
            return root;
        }

        // The look, with a preview of it, on the page Gil opens from Kav's extensions list. Every change is saved and
        // applied to this page's bar at once; the bar in Kav's update prompt reads the same saved choice.
        void showSettings() {
            settings.removeAllViews();
            String style = chosenStyle(ctx);
            String color = chosenColor(ctx);
            int pad = Math.round(ui.dp("gap3"));

            Bar preview = new Bar(ctx, ui.color("fillStrong"), colorFor(ui, color), Math.round(ui.dp("badge")), style);
            preview.setShare(0.45f);
            settings.addView(preview, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView label = new TextView(ctx);
            label.setText((hebrew ? "תצוגה מקדימה · " : "Preview · ") + styleName(style, hebrew) + " · " + colorName(color, hebrew));
            label.setTextSize(ui.textSize("caption"));
            label.setTextColor(ui.color("textTertiary"));
            label.setPadding(0, pad, 0, pad);
            settings.addView(label);

            settings.addView(ui.header(ctx, hebrew ? "סגנון" : "Style"));
            LinearLayout styleRow = new LinearLayout(ctx);
            styleRow.setOrientation(LinearLayout.HORIZONTAL);
            for (final String key : STYLES) {
                styleRow.addView(ui.chip(ctx, styleName(key, hebrew), key.equals(style), () -> {
                    choose(ctx, KEY_STYLE, key);
                    applyLook();
                    showSettings();
                }));
            }
            HorizontalScrollView styleScroll = new HorizontalScrollView(ctx);
            styleScroll.setHorizontalScrollBarEnabled(false);
            styleScroll.addView(styleRow);
            settings.addView(styleScroll);

            settings.addView(ui.header(ctx, hebrew ? "צבע" : "Colour"));
            LinearLayout colorRow = new LinearLayout(ctx);
            colorRow.setOrientation(LinearLayout.HORIZONTAL);
            for (final String key : COLORS) {
                colorRow.addView(ui.chip(ctx, colorName(key, hebrew), key.equals(color), () -> {
                    choose(ctx, KEY_COLOR, key);
                    applyLook();
                    showSettings();
                }));
            }
            HorizontalScrollView colorScroll = new HorizontalScrollView(ctx);
            colorScroll.setHorizontalScrollBarEnabled(false);
            colorScroll.addView(colorRow);
            settings.addView(colorScroll);
        }

        void applyLook() {
            bar.setColors(ui.color("fillStrong"), colorFor(ui, chosenColor(ctx)));
            bar.setStyle(chosenStyle(ctx));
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
            final String owner = ownerFor(ctx.getPackageName());
            if (owner == null) {
                say(hebrew
                        ? "התוסף הזה מעדכן את Kav או את Kav Dev בלבד. זו " + ctx.getPackageName() + "."
                        : "This extension updates Kav or Kav Dev only. This is " + ctx.getPackageName() + ".");
                return;
            }
            busy = true;
            bar.setShare(0f);
            main.post(() -> share.setText(""));
            say(hebrew ? "בודק מה הגרסה האחרונה…" : "Asking what the newest release is…");
            new Thread(() -> {
                try {
                    Release newest = newestRelease(owner);
                    if (newest == null) {
                        say(hebrew ? "לא נמצאה גרסה להורדה." : "No release to download was found.");
                        busy = false;
                        return;
                    }
                    if (compareVersions(newest.version, installedVersion()) <= 0) {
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
        Release newestRelease(String owner) throws Exception {
            JSONArray list = new JSONArray(get(releasesUrl(owner)));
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
                if (best == null || compareVersions(candidate.version, best.version) > 0) best = candidate;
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
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (InputStream in = new java.io.FileInputStream(apk);
                     OutputStream out = session.openWrite("kav-loading-bar", 0, apk.length())) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                    session.fsync(out);
                }
                Intent result = new Intent("il.kavext.loadingbar.INSTALL").setPackage(ctx.getPackageName());
                PendingIntent sender = PendingIntent.getBroadcast(ctx, id, result,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                session.commit(sender.getIntentSender());
            }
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

    // "5.6" against "5.5", and "5.5-fork.17" against "5.5-fork.16": numbers compare as numbers, words as words, and a
    // version that is a prefix of another is the older of the two.
    static int compareVersions(String a, String b) {
        java.util.List<String> left = tokens(a);
        java.util.List<String> right = tokens(b);
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            String x = left.get(i);
            String y = right.get(i);
            boolean xn = x.matches("\\d+");
            boolean yn = y.matches("\\d+");
            int cmp;
            if (xn && yn) {
                cmp = Long.compare(Long.parseLong(x), Long.parseLong(y));
            } else {
                cmp = x.compareTo(y);
            }
            if (cmp != 0) return cmp;
        }
        return Integer.compare(left.size(), right.size());
    }

    static java.util.List<String> tokens(String version) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (version == null) return out;
        StringBuilder run = new StringBuilder();
        boolean digits = false;
        for (int i = 0; i < version.length(); i++) {
            char ch = version.charAt(i);
            boolean isDigit = ch >= '0' && ch <= '9';
            if (run.length() > 0 && isDigit != digits) {
                out.add(run.toString());
                run.setLength(0);
            }
            if (Character.isLetterOrDigit(ch)) {
                run.append(ch);
                digits = isDigit;
            } else if (run.length() > 0) {
                out.add(run.toString());
                run.setLength(0);
            }
        }
        if (run.length() > 0) out.add(run.toString());
        return out;
    }

    // The old bar: one straight track and a fill crossing it, no arrow and no spinner. Four looks, in the colour Kav's
    // theme gives the accent unless another is chosen on the page.
    static final class Bar extends View {
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint stripe = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box = new RectF();
        final float radius;
        final float density;
        int height;
        int trackColor;
        int fillColor;
        String style = "classic";
        float share;

        Bar(Context ctx, int trackColor, int fillColor, float radius, String style) {
            super(ctx);
            this.radius = radius;
            this.density = getResources().getDisplayMetrics().density;
            this.trackColor = trackColor;
            this.fillColor = fillColor;
            stripe.setColor(0x40FFFFFF);
            setStyle(style);
        }

        void setStyle(String style) {
            this.style = style == null ? "classic" : style;
            float dp = "thin".equals(this.style) ? 3f : ("segments".equals(this.style) ? 8f : 6f);
            height = Math.round(density * dp);
            requestLayout();
            invalidate();
        }

        void setColors(int trackColor, int fillColor) {
            this.trackColor = trackColor;
            this.fillColor = fillColor;
            invalidate();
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
            if (w <= 0f || h <= 0f) return;
            fill.setColor(fillColor);

            if ("segments".equals(style)) {
                int count = 12;
                float gap = density * 3f;
                float segW = (w - gap * (count - 1)) / count;
                if (segW <= 0f) return;
                float done = share * count;
                float rr = Math.min(density * 2f, segW / 2f);
                for (int i = 0; i < count; i++) {
                    float left = i * (segW + gap);
                    box.set(left, 0f, left + segW, h);
                    track.setColor(trackColor);
                    canvas.drawRoundRect(box, rr, rr, track);
                    float part = Math.max(0f, Math.min(1f, done - i));
                    if (part > 0f) {
                        box.set(left, 0f, left + segW * part, h);
                        canvas.drawRoundRect(box, rr, rr, fill);
                    }
                }
                return;
            }

            float rr = Math.min(radius, h / 2f);

            if ("thin".equals(style)) {
                box.set(0f, 0f, w, h);
                track.setColor((trackColor & 0x00FFFFFF) | 0x40000000);
                canvas.drawRoundRect(box, h / 2f, h / 2f, track);
                if (share <= 0f) return;
                box.set(0f, 0f, w * share, h);
                canvas.drawRoundRect(box, h / 2f, h / 2f, fill);
                return;
            }

            box.set(0f, 0f, w, h);
            track.setColor(trackColor);
            canvas.drawRoundRect(box, rr, rr, track);
            if (share <= 0f) return;
            float filled = w * share;

            if ("stripes".equals(style)) {
                canvas.save();
                box.set(0f, 0f, filled, h);
                canvas.clipRect(box);
                canvas.drawRect(box, fill);
                float step = density * 7f;
                for (float x = -h; x < filled + h; x += step) {
                    canvas.drawLine(x, h, x + h, 0f, stripe);
                }
                canvas.restore();
            } else {
                box.set(0f, 0f, filled, h);
                canvas.drawRoundRect(box, rr, rr, fill);
            }
        }
    }
}
