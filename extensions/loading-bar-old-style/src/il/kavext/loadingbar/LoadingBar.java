package il.kavext.loadingbar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import kav.kavapp.api.Kav;
import kav.kavapp.api.KavExtension;
import kav.kavapp.api.KavUi;

// The old straight loading bar, back as a look: a track, a fill that crosses it, and the share arrived beside it.
// It is a look only. An extension cannot reach Kav's own update download, so this bar fills by itself and follows
// nothing real; Kav shows its flying arrow for whatever actually loads.
public class LoadingBar implements KavExtension {
    @Override public void start(Kav kav) {
        kav.screen("bar", (ctx, args) -> new BarScreen(kav, ctx).root());
    }

    static final class BarScreen {
        final Context ctx;
        final KavUi ui;
        final boolean hebrew;
        final Handler main = new Handler(Looper.getMainLooper());
        final LinearLayout root;
        final Bar bar;
        final TextView share;
        boolean running;

        BarScreen(Kav kav, Context ctx) {
            this.ctx = ctx;
            this.ui = kav.ui();
            this.hebrew = "he".equals(kav.locale());

            int pad = Math.round(ui.dp("gap4"));
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(pad, pad, pad, pad);

            root.addView(ui.header(ctx, hebrew ? "פס טעינה בסגנון הישן" : "Loading bar, old style"));

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            int rowTop = Math.round(ui.dp("gap3"));
            row.setPadding(0, rowTop, 0, rowTop);

            bar = new Bar(ctx, ui.color("fillStrong"), ui.color("accent"), Math.round(ui.dp("badge")));
            LinearLayout.LayoutParams barParams =
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(bar, barParams);

            share = new TextView(ctx);
            share.setText("0%");
            share.setTextSize(ui.textSize("subhead"));
            share.setTextColor(ui.color("textSecondary"));
            int shareStart = Math.round(ui.dp("gap3"));
            share.setPadding(shareStart, 0, shareStart, 0);
            row.addView(share);

            root.addView(row);

            TextView note = new TextView(ctx);
            note.setText(hebrew
                    ? "זה מראה בלבד. לתוסף אין גישה להורדת העדכון של Kav, ולכן הפס לא מתקדם עם שום הורדה אמיתית. את מה שבאמת נטען Kav מציירת בחץ המעופף שלה."
                    : "A look only. An extension has no access to Kav's update download, so this bar does not follow anything real; what actually loads, Kav draws with its flying arrow.");
            note.setTextSize(ui.textSize("caption"));
            note.setTextColor(ui.color("textTertiary"));
            int noteTop = Math.round(ui.dp("gap4"));
            note.setPadding(0, noteTop, 0, noteTop);
            root.addView(note);

            root.addView(ui.button(ctx, hebrew ? "טעינה" : "Load", true, this::start));
        }

        View root() {
            return root;
        }

        void start() {
            if (running) return;
            running = true;
            bar.setShare(0f);
            share.setText("0%");
            main.post(tick);
        }

        // Fills in about a second and a half, holds at the end, then clears itself and stops.
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!running) return;
                float next = bar.share() + 0.02f;
                if (next >= 1f) {
                    bar.setShare(1f);
                    share.setText("100%");
                    main.postDelayed(() -> {
                        bar.setShare(0f);
                        share.setText("0%");
                        running = false;
                    }, 900);
                    return;
                }
                bar.setShare(next);
                share.setText(Math.round(next * 100) + "%");
                main.postDelayed(this, 16);
            }
        };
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

        float share() {
            return share;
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
