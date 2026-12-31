package com.secureshot.shizuku;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Authentic OxygenOS 17 Live-Alert & Screenshot Overlays:
 * 1. Dynamic-Island top black capsule hugging the camera cutout (00:01  [cutout]  ●)
 * 2. Expanded frosted dark-glass Live Alert card below status bar (Stop / Pause / Mic / SysAudio)
 * 3. Saved completion Live Alert banner ("שמור ב״תמונות״" + green check + Share button)
 * 4. Right/Left 84dp Screenshot floating preview (4s timeout, swipe UP to share, tap to edit)
 */
public final class OverlayHelper {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static Context loc(Context ctx) {
        try {
            androidx.core.os.LocaleListCompat locales = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
            if (!locales.isEmpty() && locales.get(0) != null) {
                android.content.res.Configuration cfg = new android.content.res.Configuration(ctx.getResources().getConfiguration());
                cfg.setLocale(locales.get(0));
                return ctx.createConfigurationContext(cfg);
            }
        } catch (Throwable ignored) {}
        return ctx;
    }

    public interface RecordingCallbacks {
        void onPauseToggle();
        void onStop();
        void onMicToggle();
        void onSysAudioToggle();
    }

    // Screenshot preview state
    private static volatile View previewView;
    private static Runnable dismissPreviewRunnable;

    // Scrolling screenshot floating stop pill
    private static View scrollPillView;
    private static TextView scrollPillText;

    // Live Alert top Dynamic-Island capsule state
    private static View topCapsuleView;
    private static TextView topCapsuleTimer;
    private static View topCapsuleDot;
    private static ObjectAnimator topDotPulse;

    // Expanded Live Alert card state
    private static View expandedCardView;
    private static TextView expandedStatusText;
    private static TextView expandedTimerText;
    private static ImageView expandedPauseIcon;
    private static ImageView expandedMicBtn;
    private static ImageView expandedSysBtn;
    private static View expandedDot;
    private static Runnable autoCollapseCardRunnable;

    // Saved banner state
    private static volatile View savedBannerView;
    private static Runnable dismissSavedRunnable;

    // Cached live state for seamless transitions between capsule <-> expanded card
    private static RecordingCallbacks currentCallbacks;
    private static long lastElapsedMs = 0L;
    private static boolean lastPaused = false;
    private static boolean lastMicActive = false;
    private static boolean lastSysActive = true;

    private OverlayHelper() {}

    public static boolean canDrawOverlays(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    public static void showScrollProgress(Context ctx, int pageCount, Runnable onStop) {
        if (!canDrawOverlays(ctx)) return;
        Context appCtx = ctx.getApplicationContext();
        MAIN.post(() -> {
            try {
                Context lCtx = loc(appCtx);
                String label = lCtx.getString(R.string.scroll_progress_fmt, pageCount);
                if (scrollPillView != null && scrollPillText != null) {
                    scrollPillText.setText(label);
                    scrollPillView.setVisibility(View.VISIBLE);
                    return;
                }
                WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
                LinearLayout pill = new LinearLayout(appCtx);
                pill.setOrientation(LinearLayout.HORIZONTAL);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setPadding(dp(appCtx, 18), dp(appCtx, 11), dp(appCtx, 18), dp(appCtx, 11));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xE8121620);
                bg.setCornerRadius(dp(appCtx, 24));
                bg.setStroke(dp(appCtx, 1), 0x5510B981);
                pill.setBackground(bg);
                pill.setElevation(dp(appCtx, 12));

                View dot = new View(appCtx);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(0xFF10B981);
                dot.setBackground(dotBg);
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(appCtx, 9), dp(appCtx, 9));
                dotLp.setMarginEnd(dp(appCtx, 10));
                pill.addView(dot, dotLp);

                TextView tv = new TextView(appCtx);
                tv.setText(label);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tv.setTypeface(null, Typeface.BOLD);
                pill.addView(tv);

                pill.setOnClickListener(v -> {
                    if (onStop != null) onStop.run();
                });

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.y = dp(appCtx, 64);

                wm.addView(pill, lp);
                scrollPillView = pill;
                scrollPillText = tv;
            } catch (Throwable ignored) {}
        });
    }

    public static void setScrollProgressVisible(boolean visible) {
        MAIN.post(() -> {
            if (scrollPillView != null) {
                scrollPillView.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
        });
    }

    public static void dismissScrollProgress(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (scrollPillView != null) {
                WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
                removeSafe(wm, scrollPillView);
                scrollPillView = null;
                scrollPillText = null;
            }
        });
    }

    public static void showFlash(Context ctx) {
        if (!canDrawOverlays(ctx)) return;
        MAIN.post(() -> {
            try {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                View flash = new View(ctx);
                flash.setBackgroundColor(Color.WHITE);
                flash.setAlpha(0.45f);

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                wm.addView(flash, lp);
                final Runnable cleanup = () -> removeSafe(wm, flash);
                MAIN.postDelayed(cleanup, 240);
                flash.animate().alpha(0f).setDuration(130).setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        MAIN.removeCallbacks(cleanup);
                        removeSafe(wm, flash);
                    }

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        MAIN.removeCallbacks(cleanup);
                        removeSafe(wm, flash);
                    }
                }).start();
            } catch (Throwable ignored) {}
        });
    }

    /**
     * Exact OxygenOS 17 Screenshot floating preview (84dp width, 14dp corners, 4s timeout,
     * translucent dark pills "ערוך" / "שתף", swipe UP to share, swipe side to dismiss).
     */
    public static void showPreviewCard(Context ctx, Uri mediaUri, String mimeType, Bitmap thumbnail) {
        if (!Prefs.isFloatingPreviewEnabled(ctx) || !canDrawOverlays(ctx)) return;
        MAIN.post(() -> {
            dismissPreviewImmediate(ctx);
            try {
                Context appCtx = ctx.getApplicationContext();
                WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

                int previewW = dp(appCtx, 84);
                int previewH = dp(appCtx, 178);

                LinearLayout root = new LinearLayout(appCtx);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setGravity(Gravity.CENTER_HORIZONTAL);

                // Framed 84dp thumbnail
                FrameLayout frame = new FrameLayout(appCtx);
                int pad = dp(appCtx, 2);
                frame.setPadding(pad, pad, pad, pad);
                GradientDrawable frameBg = new GradientDrawable();
                frameBg.setColor(0xEE242424);
                frameBg.setCornerRadius(dp(appCtx, 14));
                frameBg.setStroke(dp(appCtx, 1), 0x33FFFFFF);
                frame.setBackground(frameBg);
                frame.setElevation(dp(appCtx, 10));

                FrameLayout thumbClip = new FrameLayout(appCtx);
                thumbClip.setClipToOutline(true);
                thumbClip.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(appCtx, 12));
                    }
                });

                ImageView iv = new ImageView(appCtx);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(0xFF141416);
                if (thumbnail != null) iv.setImageBitmap(thumbnail);
                thumbClip.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                frame.addView(thumbClip, new FrameLayout.LayoutParams(previewW - pad * 2, previewH - pad * 2));
                root.addView(frame, new LinearLayout.LayoutParams(previewW, previewH));

                // Translucent dark-glass stacked pills (Scroll, Edit, Copy, Share, Delete)
                Context lCtx = loc(appCtx);

                if (mimeType == null || !mimeType.startsWith("video/")) {
                    TextView scrollPill = makePreviewPill(appCtx, lCtx.getString(R.string.action_scroll));
                    scrollPill.setTextColor(0xFF34D399);
                    LinearLayout.LayoutParams p0Lp = new LinearLayout.LayoutParams(previewW, dp(appCtx, 34));
                    p0Lp.topMargin = dp(appCtx, 8);
                    scrollPill.setOnClickListener(v -> {
                        dismissPreview(appCtx);
                        CaptureForegroundService.requestScrollScreenshot(appCtx, 120);
                    });
                    root.addView(scrollPill, p0Lp);
                }

                TextView editPill = makePreviewPill(appCtx, lCtx.getString(R.string.action_edit));
                LinearLayout.LayoutParams p1Lp = new LinearLayout.LayoutParams(previewW, dp(appCtx, 34));
                p1Lp.topMargin = dp(appCtx, 6);
                editPill.setOnClickListener(v -> {
                    dismissPreview(appCtx);
                    editMedia(appCtx, mediaUri, mimeType);
                });
                root.addView(editPill, p1Lp);

                TextView copyPill = makePreviewPill(appCtx, lCtx.getString(R.string.action_copy));
                LinearLayout.LayoutParams pCopyLp = new LinearLayout.LayoutParams(previewW, dp(appCtx, 34));
                pCopyLp.topMargin = dp(appCtx, 6);
                copyPill.setOnClickListener(v -> {
                    dismissPreview(appCtx);
                    copyMediaToClipboard(appCtx, mediaUri, mimeType);
                });
                root.addView(copyPill, pCopyLp);

                TextView sharePill = makePreviewPill(appCtx, lCtx.getString(R.string.action_share));
                LinearLayout.LayoutParams p2Lp = new LinearLayout.LayoutParams(previewW, dp(appCtx, 34));
                p2Lp.topMargin = dp(appCtx, 6);
                sharePill.setOnClickListener(v -> {
                    dismissPreview(appCtx);
                    shareMedia(appCtx, mediaUri, mimeType);
                });
                root.addView(sharePill, p2Lp);

                TextView deletePill = makePreviewPill(appCtx, lCtx.getString(R.string.action_delete));
                deletePill.setTextColor(0xFFFF7A6E);
                LinearLayout.LayoutParams p3Lp = new LinearLayout.LayoutParams(previewW, dp(appCtx, 34));
                p3Lp.topMargin = dp(appCtx, 6);
                deletePill.setOnClickListener(v -> {
                    dismissPreview(appCtx);
                    try {
                        CaptureController.deleteMedia(appCtx, mediaUri);
                        android.widget.Toast.makeText(appCtx, lCtx.getString(R.string.toast_screenshot_deleted), android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                });
                root.addView(deletePill, p3Lp);

                // Tap -> OnePlus Editor; Swipe UP -> Share immediately; Swipe side -> Dismiss
                final float[] downPos = {0f, 0f};
                final boolean[] dragging = {false};
                frame.setOnTouchListener((v, e) -> {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downPos[0] = e.getRawX();
                            downPos[1] = e.getRawY();
                            dragging[0] = false;
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = e.getRawX() - downPos[0];
                            float dy = e.getRawY() - downPos[1];
                            if (Math.abs(dx) > dp(appCtx, 10) || Math.abs(dy) > dp(appCtx, 10)) {
                                dragging[0] = true;
                                if (Math.abs(dx) > Math.abs(dy)) {
                                    root.setTranslationX(dx);
                                    root.setAlpha(Math.max(0.2f, 1f - Math.abs(dx) / dp(appCtx, 120)));
                                } else if (dy < 0) {
                                    root.setTranslationY(dy * 0.6f);
                                }
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            float fdx = e.getRawX() - downPos[0];
                            float fdy = e.getRawY() - downPos[1];
                            if (!dragging[0]) {
                                dismissPreview(appCtx);
                                editMedia(appCtx, mediaUri, mimeType);
                            } else if (fdy < -dp(appCtx, 48)) {
                                dismissPreview(appCtx);
                                shareMedia(appCtx, mediaUri, mimeType);
                            } else if (Math.abs(fdx) > dp(appCtx, 48)) {
                                dismissPreview(appCtx);
                            } else {
                                root.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(150).start();
                            }
                            return true;
                    }
                    return false;
                });

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                // Explicit LEFT/RIGHT so RTL never flips the chosen side!
                lp.gravity = Gravity.BOTTOM | (Prefs.isPreviewOnRight(appCtx) ? Gravity.RIGHT : Gravity.LEFT);
                lp.x = dp(appCtx, 16);
                lp.y = dp(appCtx, 90);

                root.setAlpha(0f);
                root.setScaleX(0.92f);
                root.setScaleY(0.92f);
                wm.addView(root, lp);
                previewView = root;

                root.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(200)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();

                dismissPreviewRunnable = () -> dismissPreview(appCtx);
                MAIN.postDelayed(dismissPreviewRunnable, 4000);
            } catch (Throwable ignored) {}
        });
    }

    public static void dismissPreview(Context ctx) {
        MAIN.post(() -> {
            if (dismissPreviewRunnable != null) {
                MAIN.removeCallbacks(dismissPreviewRunnable);
                dismissPreviewRunnable = null;
            }
            if (previewView != null) {
                View target = previewView;
                previewView = null;
                WindowManager wm = (WindowManager) ctx.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
                target.animate().alpha(0f).setDuration(140).setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        removeSafe(wm, target);
                    }
                }).start();
            }
        });
    }

    /** Removes the preview card and "saved" banner so they are not in the next picture. False if none was shown. */
    public static boolean removeBeforeCapture(Context ctx) {
        if (previewView == null && savedBannerView == null) return false;
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        MAIN.post(() -> {
            try {
                dismissPreviewImmediate(ctx);
                dismissSavedBannerImmediate(ctx);
            } finally {
                done.countDown();
            }
        });
        try { done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return true;
    }

    private static void dismissPreviewImmediate(Context ctx) {
        if (dismissPreviewRunnable != null) {
            MAIN.removeCallbacks(dismissPreviewRunnable);
            dismissPreviewRunnable = null;
        }
        if (previewView != null) {
            View target = previewView;
            previewView = null;
            WindowManager wm = (WindowManager) ctx.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
            removeSafe(wm, target);
        }
    }

    // ==================== LIVE ALERT: TOP DYNAMIC-ISLAND CAPSULE ====================

    public static void showLiveAlertRecording(Context ctx, boolean micOn, boolean sysAudioOn, RecordingCallbacks cb) {
        if (!canDrawOverlays(ctx)) return;
        MAIN.post(() -> {
            hideAllRecordingOverlaysImmediate(ctx);
            dismissSavedBannerImmediate(ctx);
            currentCallbacks = cb;
            lastElapsedMs = 0L;
            lastPaused = false;
            lastMicActive = micOn;
            lastSysActive = sysAudioOn;
            Context appCtx = ctx.getApplicationContext();
            showTopCapsuleImmediate(appCtx);
            // Show full expanded control bar for 5 seconds at recording start, then smoothly collapse!
            showExpandedCardImmediate(appCtx, 5000L);
        });
    }

    public static void expandRecordingControls(Context ctx) {
        if (!canDrawOverlays(ctx)) return;
        MAIN.post(() -> {
            if (currentCallbacks != null) {
                showExpandedCardImmediate(ctx.getApplicationContext(), 5000L);
            }
        });
    }

    private static void showTopCapsuleImmediate(Context appCtx) {
        hideTopCapsuleImmediate(appCtx);
        try {
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

            // Compact visible Live-Alert capsule directly below status bar (never hidden by StatusBar!)
            // Also draggable along top/edges with absolute LEFT coordinates (works identically in RTL & LTR)
            LinearLayout capsule = new LinearLayout(appCtx);
            capsule.setOrientation(LinearLayout.HORIZONTAL);
            capsule.setGravity(Gravity.CENTER_VERTICAL);
            capsule.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            capsule.setPadding(dp(appCtx, 12), 0, dp(appCtx, 12), 0);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEE000000);
            bg.setCornerRadius(dp(appCtx, 17));
            bg.setStroke(dp(appCtx, 1), 0x33FFFFFF);
            capsule.setBackground(bg);
            capsule.setElevation(dp(appCtx, 10));

            TextView timer = new TextView(appCtx);
            timer.setText(formatTime(lastElapsedMs));
            timer.setTextColor(Color.WHITE);
            timer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            timer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tLp.rightMargin = dp(appCtx, 8);
            capsule.addView(timer, tLp);
            topCapsuleTimer = timer;

            View dot = new View(appCtx);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(lastPaused ? 0xFFFFB300 : 0xFFF54E3B);
            dot.setBackground(dotBg);
            capsule.addView(dot, new LinearLayout.LayoutParams(dp(appCtx, 9), dp(appCtx, 9)));
            topCapsuleDot = dot;
            topDotPulse = null;

            DisplayMetrics dm = appCtx.getResources().getDisplayMetrics();
            int statusBarH = getStatusBarHeight(appCtx);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    dp(appCtx, 32),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.x = (dm.widthPixels - dp(appCtx, 92)) / 2;
            lp.y = statusBarH + dp(appCtx, 4);

            // Tap -> expands Live Alert card; Drag -> moves smoothly anywhere on screen (absolute LEFT coords)
            final int[] startPos = {0, 0};
            final float[] touchStart = {0f, 0f};
            final boolean[] moved = {false};
            capsule.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startPos[0] = lp.x;
                        startPos[1] = lp.y;
                        touchStart[0] = e.getRawX();
                        touchStart[1] = e.getRawY();
                        moved[0] = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - touchStart[0]);
                        int dy = (int) (e.getRawY() - touchStart[1]);
                        if (Math.abs(dx) > dp(appCtx, 5) || Math.abs(dy) > dp(appCtx, 5)) {
                            moved[0] = true;
                            lp.x = Math.max(dp(appCtx, 8), Math.min(dm.widthPixels - v.getWidth() - dp(appCtx, 8), startPos[0] + dx));
                            lp.y = Math.max(statusBarH + dp(appCtx, 2), startPos[1] + dy);
                            try { wm.updateViewLayout(capsule, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved[0]) {
                            showExpandedCardImmediate(appCtx, 5000L);
                        }
                        return true;
                }
                return false;
            });

            capsule.setAlpha(0f);
            capsule.setScaleX(0.82f);
            capsule.setScaleY(0.82f);
            wm.addView(capsule, lp);
            topCapsuleView = capsule;
            capsule.animate()
                    .alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(240)
                    .setInterpolator(new OvershootInterpolator(1.4f))
                    .start();
        } catch (Throwable ignored) {}
    }

    // ==================== LIVE ALERT: EXPANDED FROSTED CONTROL CARD ====================

    private static void showExpandedCardImmediate(Context appCtx, long autoCollapseMs) {
        hideExpandedCardImmediate(appCtx);
        try {
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = appCtx.getResources().getDisplayMetrics();

            LinearLayout card = new LinearLayout(appCtx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            card.setPadding(dp(appCtx, 18), dp(appCtx, 14), dp(appCtx, 18), dp(appCtx, 16));

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEB10141C);
            bg.setCornerRadius(dp(appCtx, 26));
            bg.setStroke(dp(appCtx, 1), 0x2BFFFFFF);
            card.setBackground(bg);
            card.setElevation(dp(appCtx, 14));

            // Top header row: Left = Timer (00:15), Right = Status text + red dot
            LinearLayout header = new LinearLayout(appCtx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            TextView timer = new TextView(appCtx);
            timer.setText(formatTime(lastElapsedMs));
            timer.setTextColor(Color.WHITE);
            timer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            timer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            header.addView(timer);
            expandedTimerText = timer;

            View headerSpacer = new View(appCtx);
            header.addView(headerSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

            TextView status = new TextView(appCtx);
            Context lCtx = loc(appCtx);
            status.setText(lastPaused ? lCtx.getString(R.string.rec_status_paused) : lCtx.getString(R.string.rec_status_active));
            status.setTextColor(Color.WHITE);
            status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            status.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            stLp.rightMargin = dp(appCtx, 8);
            header.addView(status, stLp);
            expandedStatusText = status;

            View dot = new View(appCtx);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(lastPaused ? 0xFFFFB300 : 0xFFF54E3B);
            dot.setBackground(dotBg);
            header.addView(dot, new LinearLayout.LayoutParams(dp(appCtx, 10), dp(appCtx, 10)));
            expandedDot = dot;

            card.addView(header, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            // Bottom row: 4 circular 48dp buttons (Left: Stop + Pause/Play | Right: Mic + Speaker)
            LinearLayout controls = new LinearLayout(appCtx);
            controls.setOrientation(LinearLayout.HORIZONTAL);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ctrlLp.topMargin = dp(appCtx, 14);

            ImageView stopBtn = makeCircularBtn(appCtx, R.drawable.ic_rec_stop, 0xFFF54E3B, Color.WHITE, 48);
            attachSpringPress(stopBtn);
            stopBtn.setOnClickListener(v -> {
                hideAllRecordingOverlaysImmediate(appCtx);
                if (currentCallbacks != null) currentCallbacks.onStop();
            });
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(appCtx, 48), dp(appCtx, 48));
            sLp.rightMargin = dp(appCtx, 12);
            controls.addView(stopBtn, sLp);

            ImageView pauseBtn = makeCircularBtn(appCtx,
                    lastPaused ? R.drawable.ic_rec_play : R.drawable.ic_rec_pause, 0x38FFFFFF, Color.WHITE, 48);
            attachSpringPress(pauseBtn);
            pauseBtn.setOnClickListener(v -> {
                if (currentCallbacks != null) currentCallbacks.onPauseToggle();
                scheduleCollapseExpandedCard(appCtx, 5000L);
            });
            controls.addView(pauseBtn, new LinearLayout.LayoutParams(dp(appCtx, 48), dp(appCtx, 48)));
            expandedPauseIcon = pauseBtn;

            View midSpacer = new View(appCtx);
            controls.addView(midSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

            ImageView micBtn = makeCircularBtn(appCtx,
                    lastMicActive ? R.drawable.ic_mic_on : R.drawable.ic_mic_off,
                    lastMicActive ? Color.WHITE : 0x38FFFFFF,
                    lastMicActive ? Color.BLACK : Color.WHITE, 48);
            attachSpringPress(micBtn);
            micBtn.setOnClickListener(v -> {
                if (currentCallbacks != null) currentCallbacks.onMicToggle();
                scheduleCollapseExpandedCard(appCtx, 5000L);
            });
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(dp(appCtx, 48), dp(appCtx, 48));
            mLp.rightMargin = dp(appCtx, 12);
            controls.addView(micBtn, mLp);
            expandedMicBtn = micBtn;

            ImageView sysBtn = makeCircularBtn(appCtx,
                    lastSysActive ? R.drawable.ic_vol_on : R.drawable.ic_vol_off,
                    lastSysActive ? Color.WHITE : 0x38FFFFFF,
                    lastSysActive ? Color.BLACK : Color.WHITE, 48);
            attachSpringPress(sysBtn);
            sysBtn.setOnClickListener(v -> {
                if (currentCallbacks != null) currentCallbacks.onSysAudioToggle();
                scheduleCollapseExpandedCard(appCtx, 5000L);
            });
            controls.addView(sysBtn, new LinearLayout.LayoutParams(dp(appCtx, 48), dp(appCtx, 48)));
            expandedSysBtn = sysBtn;

            card.addView(controls, ctrlLp);

            // Tap outside collapses cleanly back to top Dynamic-Island capsule!
            card.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    collapseExpandedCardAnimated(appCtx);
                    return true;
                }
                return false;
            });

            int cardWidth = dm.widthPixels - dp(appCtx, 24);
            int statusBarH = getStatusBarHeight(appCtx);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    cardWidth,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = statusBarH + dp(appCtx, 6);

            card.setAlpha(0f);
            card.setScaleX(0.92f);
            card.setScaleY(0.92f);
            card.setTranslationY(-dp(appCtx, 18));
            // Hide top capsule while expanded card is shown so they NEVER overlap!
            if (topCapsuleView != null) topCapsuleView.setVisibility(View.GONE);
            wm.addView(card, lp);
            expandedCardView = card;

            card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(240)
                    .setInterpolator(new OvershootInterpolator(1.1f)).start();

            scheduleCollapseExpandedCard(appCtx, autoCollapseMs);
        } catch (Throwable ignored) {}
    }

    private static void collapseExpandedCardAnimated(Context appCtx) {
        if (autoCollapseCardRunnable != null) {
            MAIN.removeCallbacks(autoCollapseCardRunnable);
            autoCollapseCardRunnable = null;
        }
        View target = expandedCardView;
        if (target == null) return;
        expandedCardView = null;
        expandedStatusText = null;
        expandedTimerText = null;
        expandedPauseIcon = null;
        expandedMicBtn = null;
        expandedSysBtn = null;
        expandedDot = null;
        WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        if (topCapsuleView != null) topCapsuleView.setVisibility(View.VISIBLE);
        target.animate()
                .alpha(0f).scaleX(0.86f).scaleY(0.82f).translationY(-dp(appCtx, 22))
                .setDuration(190)
                .setInterpolator(new DecelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) { removeSafe(wm, target); }
                }).start();
    }

    private static void attachSpringPress(View v) {
        v.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(180)
                        .setInterpolator(new OvershootInterpolator(2.2f)).start();
            }
            return false;
        });
    }

    private static void scheduleCollapseExpandedCard(Context appCtx, long delayMs) {
        if (autoCollapseCardRunnable != null) {
            MAIN.removeCallbacks(autoCollapseCardRunnable);
        }
        autoCollapseCardRunnable = () -> collapseExpandedCardAnimated(appCtx);
        MAIN.postDelayed(autoCollapseCardRunnable, delayMs);
    }

    public static void updateLiveAlertState(long elapsedMs, boolean paused, boolean micActive, boolean sysActive) {
        MAIN.post(() -> {
            lastElapsedMs = elapsedMs;
            lastPaused = paused;
            lastMicActive = micActive;
            lastSysActive = sysActive;

            String formatted = formatTime(elapsedMs);
            if (topCapsuleTimer != null) topCapsuleTimer.setText(formatted);
            if (topCapsuleDot != null) {
                ((GradientDrawable) topCapsuleDot.getBackground()).setColor(paused ? 0xFFFFB300 : 0xFFF54E3B);
                topCapsuleDot.setAlpha(paused ? 1f : (((elapsedMs / 1000L) % 2L == 0L) ? 1f : 0.4f));
            }
            if (expandedTimerText != null) expandedTimerText.setText(formatted);
            if (expandedStatusText != null) {
                Context lCtx = loc(expandedStatusText.getContext());
                expandedStatusText.setText(paused ? lCtx.getString(R.string.rec_status_paused) : lCtx.getString(R.string.rec_status_active));
            }
            if (expandedDot != null) {
                ((GradientDrawable) expandedDot.getBackground()).setColor(paused ? 0xFFFFB300 : 0xFFF54E3B);
            }
            if (expandedPauseIcon != null) {
                expandedPauseIcon.setImageResource(paused ? R.drawable.ic_rec_play : R.drawable.ic_rec_pause);
            }
            if (expandedMicBtn != null) {
                styleCircularBtn(expandedMicBtn, micActive ? R.drawable.ic_mic_on : R.drawable.ic_mic_off,
                        micActive ? Color.WHITE : 0x38FFFFFF, micActive ? Color.BLACK : Color.WHITE);
            }
            if (expandedSysBtn != null) {
                styleCircularBtn(expandedSysBtn, sysActive ? R.drawable.ic_vol_on : R.drawable.ic_vol_off,
                        sysActive ? Color.WHITE : 0x38FFFFFF, sysActive ? Color.BLACK : Color.WHITE);
            }
        });
    }

    public static void hideAllRecordingOverlays(Context ctx) {
        MAIN.post(() -> hideAllRecordingOverlaysImmediate(ctx));
    }

    private static void hideAllRecordingOverlaysImmediate(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        hideExpandedCardImmediate(appCtx);
        hideTopCapsuleImmediate(appCtx);
    }

    private static void hideTopCapsuleImmediate(Context appCtx) {
        if (topDotPulse != null) {
            topDotPulse.cancel();
            topDotPulse = null;
        }
        if (topCapsuleView != null) {
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            removeSafe(wm, topCapsuleView);
            topCapsuleView = null;
        }
        topCapsuleTimer = null;
        topCapsuleDot = null;
    }

    private static void hideExpandedCardImmediate(Context appCtx) {
        if (autoCollapseCardRunnable != null) {
            MAIN.removeCallbacks(autoCollapseCardRunnable);
            autoCollapseCardRunnable = null;
        }
        if (expandedCardView != null) {
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            removeSafe(wm, expandedCardView);
            expandedCardView = null;
        }
        if (topCapsuleView != null) topCapsuleView.setVisibility(View.VISIBLE);
        expandedStatusText = null;
        expandedTimerText = null;
        expandedPauseIcon = null;
        expandedMicBtn = null;
        expandedSysBtn = null;
        expandedDot = null;
    }

    // ==================== LIVE ALERT: "SAVED TO PHOTOS" COMPLETION BANNER ====================

    public static void showSavedBanner(Context ctx, Uri videoUri) {
        if (!canDrawOverlays(ctx)) return;
        MAIN.post(() -> {
            dismissSavedBannerImmediate(ctx);
            try {
                Context appCtx = ctx.getApplicationContext();
                WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
                DisplayMetrics dm = appCtx.getResources().getDisplayMetrics();

                LinearLayout banner = new LinearLayout(appCtx);
                banner.setOrientation(LinearLayout.HORIZONTAL);
                banner.setGravity(Gravity.CENTER_VERTICAL);
                banner.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                banner.setPadding(dp(appCtx, 16), dp(appCtx, 14), dp(appCtx, 16), dp(appCtx, 14));

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xEB10141C);
                bg.setCornerRadius(dp(appCtx, 26));
                bg.setStroke(dp(appCtx, 1), 0x2BFFFFFF);
                banner.setBackground(bg);
                banner.setElevation(dp(appCtx, 14));

                // Left: circular Copy + Share + Delete buttons
                ImageView copyBtn = makeCircularBtn(appCtx, R.drawable.ic_copy, 0x33FFFFFF, Color.WHITE, 40);
                attachSpringPress(copyBtn);
                copyBtn.setOnClickListener(v -> {
                    dismissSavedBanner(appCtx);
                    copyMediaToClipboard(appCtx, videoUri, "video/mp4");
                });
                LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(dp(appCtx, 40), dp(appCtx, 40));
                cpLp.rightMargin = dp(appCtx, 7);
                banner.addView(copyBtn, cpLp);

                ImageView shareBtn = makeCircularBtn(appCtx, R.drawable.ic_share, 0x33FFFFFF, Color.WHITE, 40);
                attachSpringPress(shareBtn);
                shareBtn.setOnClickListener(v -> {
                    dismissSavedBanner(appCtx);
                    shareMedia(appCtx, videoUri, "video/mp4");
                });
                LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(dp(appCtx, 40), dp(appCtx, 40));
                shLp.rightMargin = dp(appCtx, 7);
                banner.addView(shareBtn, shLp);

                ImageView delBtn = makeCircularBtn(appCtx, R.drawable.ic_delete, 0x33F54E3B, 0xFFFF7A6E, 40);
                attachSpringPress(delBtn);
                delBtn.setOnClickListener(v -> {
                    dismissSavedBanner(appCtx);
                    try {
                        CaptureController.deleteMedia(appCtx, videoUri);
                        android.widget.Toast.makeText(appCtx, loc(appCtx).getString(R.string.toast_recording_deleted), android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                });
                banner.addView(delBtn, new LinearLayout.LayoutParams(dp(appCtx, 40), dp(appCtx, 40)));

                // Center: Saved to Photos + Tap to view
                Context lCtx = loc(appCtx);
                LinearLayout textCol = new LinearLayout(appCtx);
                textCol.setOrientation(LinearLayout.VERTICAL);
                textCol.setGravity(Gravity.END);
                LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                tcLp.leftMargin = dp(appCtx, 12);
                tcLp.rightMargin = dp(appCtx, 14);

                TextView title = new TextView(appCtx);
                title.setText(lCtx.getString(R.string.banner_saved_photos));
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                title.setTypeface(null, Typeface.BOLD);
                textCol.addView(title);

                TextView sub = new TextView(appCtx);
                sub.setText(lCtx.getString(R.string.banner_tap_to_view));
                sub.setTextColor(0xAAFFFFFF);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                textCol.addView(sub);

                banner.addView(textCol, tcLp);

                // Right: green checkmark ring (#00C853)
                ImageView checkIcon = new ImageView(appCtx);
                checkIcon.setImageResource(R.drawable.ic_check_green);
                checkIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                int pad = dp(appCtx, 9);
                checkIcon.setPadding(pad, pad, pad, pad);
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColor(0x1800C853);
                ring.setStroke(dp(appCtx, 2), 0xFF00C853);
                checkIcon.setBackground(ring);
                banner.addView(checkIcon, new LinearLayout.LayoutParams(dp(appCtx, 44), dp(appCtx, 44)));

                banner.setOnClickListener(v -> {
                    dismissSavedBanner(appCtx);
                    openMedia(appCtx, videoUri, "video/mp4");
                });

                int cardWidth = dm.widthPixels - dp(appCtx, 24);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        cardWidth,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = getStatusBarHeight(appCtx) + dp(appCtx, 6);

                banner.setAlpha(0f);
                banner.setTranslationY(-dp(appCtx, 14));
                wm.addView(banner, lp);
                savedBannerView = banner;

                banner.animate().alpha(1f).translationY(0f).setDuration(200)
                        .setInterpolator(new DecelerateInterpolator()).start();

                dismissSavedRunnable = () -> dismissSavedBanner(appCtx);
                MAIN.postDelayed(dismissSavedRunnable, 4000);
            } catch (Throwable ignored) {}
        });
    }

    public static void dismissSavedBanner(Context ctx) {
        MAIN.post(() -> {
            if (dismissSavedRunnable != null) {
                MAIN.removeCallbacks(dismissSavedRunnable);
                dismissSavedRunnable = null;
            }
            if (savedBannerView != null) {
                View target = savedBannerView;
                savedBannerView = null;
                WindowManager wm = (WindowManager) ctx.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
                target.animate().alpha(0f).translationY(-dp(ctx, 14)).setDuration(150)
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                removeSafe(wm, target);
                            }
                        }).start();
            }
        });
    }

    private static void dismissSavedBannerImmediate(Context ctx) {
        if (dismissSavedRunnable != null) {
            MAIN.removeCallbacks(dismissSavedRunnable);
            dismissSavedRunnable = null;
        }
        if (savedBannerView != null) {
            View target = savedBannerView;
            savedBannerView = null;
            WindowManager wm = (WindowManager) ctx.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
            removeSafe(wm, target);
        }
    }

    // ==================== HELPERS ====================

    private static TextView makePreviewPill(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        tv.setPadding(dp(ctx, 6), 0, dp(ctx, 6), 0);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                tv, 8, 12, 1, TypedValue.COMPLEX_UNIT_SP);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD82B2D32);
        bg.setCornerRadius(dp(ctx, 80));
        bg.setStroke(dp(ctx, 1), 0x26FFFFFF);
        tv.setBackground(bg);
        tv.setElevation(dp(ctx, 6));
        return tv;
    }

    private static ImageView makeCircularBtn(Context ctx, int iconRes, int bgColor, int tintColor, int sizeDp) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(ctx, Math.max(8, sizeDp / 4));
        iv.setPadding(pad, pad, pad, pad);
        styleCircularBtn(iv, iconRes, bgColor, tintColor);
        return iv;
    }

    private static void styleCircularBtn(ImageView iv, int iconRes, int bgColor, int tintColor) {
        iv.setImageResource(iconRes);
        iv.setColorFilter(tintColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        iv.setBackground(bg);
    }

    private static String formatTime(long elapsedMs) {
        long totalSec = Math.max(0L, elapsedMs) / 1000L;
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L);
    }

    public static void copyMediaToClipboard(Context ctx, Uri uri, String mimeType) {
        if (ctx == null || uri == null) return;
        MAIN.post(() -> {
            Context appCtx = ctx.getApplicationContext();
            Context lCtx = loc(appCtx);
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) return;
                boolean isVideo = mimeType != null && mimeType.startsWith("video/");
                android.content.ClipData clip = android.content.ClipData.newUri(
                        appCtx.getContentResolver(),
                        isVideo ? "ShizuShot Recording" : "ShizuShot Screenshot",
                        uri);
                cm.setPrimaryClip(clip);
                android.widget.Toast.makeText(
                        appCtx,
                        lCtx.getString(isVideo ? R.string.toast_recording_copied : R.string.toast_copied),
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                android.widget.Toast.makeText(
                        appCtx,
                        lCtx.getString(R.string.toast_copy_failed),
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    public static void editMedia(Context ctx, Uri uri, String mimeType) {
        try {
            if (mimeType != null && mimeType.startsWith("image/")) {
                Intent editor = new Intent(ctx, ScreenshotEditorActivity.class);
                editor.putExtra(ScreenshotEditorActivity.EXTRA_MEDIA_URI, uri.toString());
                editor.putExtra(ScreenshotEditorActivity.EXTRA_MIME, mimeType);
                editor.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(editor);
                return;
            }
            Intent edit = new Intent(Intent.ACTION_EDIT);
            edit.setDataAndType(uri, mimeType);
            edit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            ctx.startActivity(edit);
        } catch (Throwable ignored) {
            openMedia(ctx, uri, mimeType);
        }
    }

    public static void openMedia(Context ctx, Uri uri, String mimeType) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mimeType);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(intent);
        } catch (Throwable ignored) {}
    }

    public static void shareMedia(Context ctx, Uri uri, String mimeType) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mimeType);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, loc(ctx).getString(R.string.action_share));
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
        } catch (Throwable ignored) {}
    }

    private static void removeSafe(WindowManager wm, View v) {
        try {
            wm.removeViewImmediate(v);
        } catch (Throwable ignored) {}
    }

    private static int getStatusBarHeight(Context ctx) {
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) return ctx.getResources().getDimensionPixelSize(resId);
        return dp(ctx, 40);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
