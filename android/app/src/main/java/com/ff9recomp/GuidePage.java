package com.ff9recomp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * The player's own guide (Settings > Guide page): a web page over the panels on the second screen.
 * It opens where it was left, also after the game was closed (GitHub #116), and has two buttons:
 * the panels again at the bottom right, as Pixel Guide has there, and the page before at the
 * bottom left, once there is one. A guide opened on a page it was left on has no pages before it:
 * there the button goes to the address set in the launcher.
 */
@SuppressLint("ViewConstructor")
final class GuidePage extends FrameLayout {
    private static final int PANELS = 0, BACK = 1;
    // a file of its own: the launcher, another process, writes the settings' one
    private final SharedPreferences kept;
    private final String home;
    private final WebView web;
    private final View back;
    private boolean opened, goingHome;

    @SuppressLint("SetJavaScriptEnabled")
    GuidePage(Context c, String home, Runnable toPanels) {
        super(c);
        this.home = home;
        kept = c.getSharedPreferences("guide", Context.MODE_PRIVATE);
        web = new WebView(c);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setFocusable(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
                if (url != null && url.startsWith("http")) kept.edit().putString("home", GuidePage.this.home).putString("last", url).apply();
                update();
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (goingHome) { goingHome = false; v.clearHistory(); }   // nothing before the first page
                update();
            }
        });
        addView(web, new LayoutParams(-1, -1));
        back = button(c, BACK, "The page before", this::pageBack);
        back.setVisibility(GONE);
        place(back, Gravity.START);
        place(button(c, PANELS, "Back to the panels", toPanels), Gravity.END);
    }

    /** Loads the page the first time the guide is shown: the one it was left on, unless the
     *  launcher has another address now. */
    void open() {
        if (opened) return;
        opened = true;
        String last = kept.getString("last", "");
        web.loadUrl(!last.isEmpty() && home.equals(kept.getString("home", "")) ? last : home);
    }

    private static String plain(String url) { return url == null ? "" : url.replaceFirst("^https?://(www\\.)?", "").replaceFirst("/$", ""); }

    private boolean atHome() { return plain(web.getUrl()).equals(plain(home)); }

    private void pageBack() {
        if (web.canGoBack()) web.goBack();
        else if (!atHome()) { goingHome = true; web.loadUrl(home); }
    }

    private void update() { back.setVisibility(!goingHome && (web.canGoBack() || !atHome()) ? VISIBLE : GONE); }

    private void place(View v, int side) {
        float dp = getResources().getDisplayMetrics().density;
        LayoutParams lp = new LayoutParams((int) (52 * dp), (int) (52 * dp), Gravity.BOTTOM | side);
        int m = (int) (16 * dp);
        lp.setMargins(m, m, m, m);
        addView(v, lp);
    }

    /** The arrow over Pixel Guide that brings the panels back, also used here. */
    static View panelsButton(Context c, Runnable run) { return button(c, PANELS, "Back to the panels", run); }

    /** A small drawn button (no text, so it covers as little of the guide as it can): an arrow back
     *  to the panels, or a chevron for the page before. */
    private static View button(Context c, int kind, String name, Runnable run) {
        float dp = c.getResources().getDisplayMetrics().density;
        View tab = new View(c) {
            final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path arrow = new Path();
            @Override protected void onDraw(Canvas cv) {
                float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2, r = Math.min(w, h) * 0.24f;
                pen.setColor(0xFFFFFFFF);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(3.2f * dp);
                pen.setStrokeCap(Paint.Cap.ROUND);
                pen.setStrokeJoin(Paint.Join.ROUND);
                arrow.reset();
                if (kind == PANELS) {
                    arrow.moveTo(cx + r, cy); arrow.lineTo(cx - r, cy);
                    arrow.moveTo(cx - r * 0.1f, cy - r * 0.9f); arrow.lineTo(cx - r, cy); arrow.lineTo(cx - r * 0.1f, cy + r * 0.9f);
                } else {
                    arrow.moveTo(cx + r * 0.45f, cy - r); arrow.lineTo(cx - r * 0.55f, cy); arrow.lineTo(cx + r * 0.45f, cy + r);
                }
                cv.drawPath(arrow, pen);
            }
        };
        tab.setContentDescription(name);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xF06A7088, 0xF02A2D3A });
        bg.setCornerRadius(12 * dp);
        bg.setStroke((int) (2 * dp), 0xFFDCD6C4);
        tab.setBackground(bg);
        tab.setOnClickListener(v -> { Haptics.tap(v, HapticFeedbackConstants.VIRTUAL_KEY); run.run(); });
        return tab;
    }
}
