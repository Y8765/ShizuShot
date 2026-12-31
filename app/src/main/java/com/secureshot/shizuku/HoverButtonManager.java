package com.secureshot.shizuku;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dynamic, freely-draggable Floating Quick Bar for Incognito / FLAG_SECURE windows:
 * - Starts at user's chosen default position (Right / Left / Top), then can be dragged
 *   smoothly to ANY (X, Y) position on screen and stays exactly where dropped.
 * - Includes a 1-tap Rotate button (↻) right on the bar to flip between Vertical & Horizontal.
 * - Direct 1-tap controls:
 *     1. [Blue Scissors]   -> Full Screenshot (auto-hides bar first)
 *     2. [Cyan Crop]       -> Partial Screenshot (5 shapes)
 *     3. [Coral Record]    -> Start / Stop Full Screen Recording
 *     4. [Orange Area Rec] -> Partial Area Screen Recording (4 presets)
 *     5. [Rotate ↻]        -> Flip Vertical <-> Horizontal in-place
 *     6. [Close ✕]         -> Hide & disable floating bar
 */
public final class HoverButtonManager {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final int ACT_SHOT = 0;
    private static final int ACT_PARTIAL_SHOT = 1;
    private static final int ACT_RECORD = 2;
    private static final int ACT_PARTIAL_RECORD = 3;
    private static final int ACT_ROTATE = 4;
    private static final int ACT_SCROLL_SHOT = 5;

    private static View dockView;
    private static WindowManager.LayoutParams dockLp;
    private static boolean tempHidden = false;

    private HoverButtonManager() {}

    public static void syncVisibility(Context ctx) {
        Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (Prefs.isHoverButtonEnabled(app) && OverlayHelper.canDrawOverlays(app) && !tempHidden) {
                showDockImmediate(app);
            } else {
                hideAllImmediate(app);
            }
        });
    }

    /** Rebuilds the floating bar immediately when orientation or default preset changes. */
    public static void refreshDock(Context ctx) {
        Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            hideAllImmediate(app);
            if (Prefs.isHoverButtonEnabled(app) && OverlayHelper.canDrawOverlays(app) && !tempHidden) {
                showDockImmediate(app);
            }
        });
    }

    public static boolean isShowing() {
        View dock = dockView;
        return dock != null && dock.getVisibility() == View.VISIBLE;
    }

    public static void setTemporarilyHidden(Context ctx, boolean hidden) {
        Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            tempHidden = hidden;
            if (hidden) {
                if (dockView != null) dockView.setVisibility(View.GONE);
            } else if (Prefs.isHoverButtonEnabled(app) && OverlayHelper.canDrawOverlays(app)) {
                if (dockView != null) {
                    dockView.setVisibility(View.VISIBLE);
                    dockView.setAlpha(0.90f);
                } else {
                    showDockImmediate(app);
                }
            }
        });
    }

    private static void showDockImmediate(Context ctx) {
        if (dockView != null) {
            dockView.setVisibility(View.VISIBLE);
            return;
        }
        WindowManager wm = ctx.getSystemService(WindowManager.class);
        if (wm == null) return;

        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int pos = Prefs.getHoverPosition(ctx);
        boolean horizontal = Prefs.isHoverHorizontal(ctx);

        LinearLayout dock = new LinearLayout(ctx);
        dock.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        dock.setGravity(Gravity.CENTER);
        if (horizontal) {
            dock.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            dock.setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        } else {
            dock.setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8));
        }

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEB151821);
        bg.setCornerRadius(dp(ctx, 28));
        bg.setStroke(dp(ctx, 1), 0x4DFFFFFF);
        dock.setBackground(bg);
        dock.setElevation(dp(ctx, 12));
        dock.setAlpha(0.90f);

        int btnSize = dp(ctx, 42);
        int gap = dp(ctx, 7);

        // 1. Full Screenshot (Blue)
        ImageView shotBtn = makeDockIcon(ctx, R.drawable.ic_qs_shot, 0xFF1A8CFF);
        dock.addView(shotBtn, makeBtnLp(btnSize, 0, horizontal));

        // 2. Partial Screenshot (Sky Cyan)
        ImageView partialShotBtn = makeDockIcon(ctx, R.drawable.ic_partial_crop, 0xFF0EA5E9);
        dock.addView(partialShotBtn, makeBtnLp(btnSize, gap, horizontal));

        // 2b. Scrolling Screenshot (Emerald Teal)
        ImageView scrollShotBtn = makeDockIcon(ctx, R.drawable.ic_scroll_shot, 0xFF10B981);
        dock.addView(scrollShotBtn, makeBtnLp(btnSize, gap, horizontal));

        // Divider between Screenshot & Recording groups
        dock.addView(makeDivider(ctx, horizontal));

        // 3. Full Screen Recording (Coral Red)
        ImageView recBtn = makeDockIcon(ctx, R.drawable.ic_qs_record, 0xFFF54E3B);
        dock.addView(recBtn, makeBtnLp(btnSize, 0, horizontal));

        // 4. Partial Area Recording (Warm Orange)
        ImageView areaRecBtn = makeDockIcon(ctx, R.drawable.ic_partial_crop, 0xFFEA580C);
        dock.addView(areaRecBtn, makeBtnLp(btnSize, gap, horizontal));

        // Divider before Rotate & Close
        dock.addView(makeDivider(ctx, horizontal));

        // 5. 1-Tap Rotate / Flip Orientation (↻)
        TextView rotateBtn = makeTextCircleBtn(ctx, "↻", 16, 0x33FFFFFF);
        dock.addView(rotateBtn, makeBtnLp(dp(ctx, 32), 0, horizontal));

        // 6. 1-Tap Close (✕)
        TextView closeBtn = makeTextCircleBtn(ctx, "✕", 13, 0x26FFFFFF);
        closeBtn.setOnClickListener(v -> {
            Prefs.setHoverButtonEnabled(ctx, false);
            hideAllImmediate(ctx);
        });
        dock.addView(closeBtn, makeBtnLp(dp(ctx, 32), dp(ctx, 6), horizontal));

        int dockThick = dp(ctx, 56);
        int estDockLong = dp(ctx, 294);
        int estW = horizontal ? estDockLong : dockThick;
        int estH = horizontal ? dockThick : estDockLong;

        int defX;
        int defY;
        if (pos == Prefs.HOVER_POS_TOP) {
            defX = Math.max(dp(ctx, 8), (dm.widthPixels - estW) / 2);
            defY = dp(ctx, 44);
        } else if (pos == Prefs.HOVER_POS_LEFT) {
            defX = dp(ctx, 6);
            defY = Math.max(dp(ctx, 72), dm.heightPixels / 2 - estH / 2);
        } else {
            defX = Math.max(dp(ctx, 6), dm.widthPixels - estW - dp(ctx, 6));
            defY = Math.max(dp(ctx, 72), dm.heightPixels / 2 - estH / 2);
        }

        int savedX = Prefs.getHoverX(ctx, defX);
        int savedY = Prefs.getHoverY(ctx, defY);
        savedX = Math.max(dp(ctx, 4), Math.min(dm.widthPixels - estW - dp(ctx, 4), savedX));
        savedY = Math.max(dp(ctx, 36), Math.min(dm.heightPixels - estH - dp(ctx, 20), savedY));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                horizontal ? WindowManager.LayoutParams.WRAP_CONTENT : dockThick,
                horizontal ? dockThick : WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = savedX;
        lp.y = savedY;

        attachDockTouch(ctx, wm, dm, dock, lp, shotBtn, ACT_SHOT);
        attachDockTouch(ctx, wm, dm, dock, lp, partialShotBtn, ACT_PARTIAL_SHOT);
        attachDockTouch(ctx, wm, dm, dock, lp, scrollShotBtn, ACT_SCROLL_SHOT);
        attachDockTouch(ctx, wm, dm, dock, lp, recBtn, ACT_RECORD);
        attachDockTouch(ctx, wm, dm, dock, lp, areaRecBtn, ACT_PARTIAL_RECORD);
        attachDockTouch(ctx, wm, dm, dock, lp, rotateBtn, ACT_ROTATE);
        // Allow dragging from the dock background itself too
        attachDockTouch(ctx, wm, dm, dock, lp, dock, -1);

        try {
            dock.setScaleX(0.85f);
            dock.setScaleY(0.85f);
            wm.addView(dock, lp);
            dockView = dock;
            dockLp = lp;
            dock.animate().scaleX(1f).scaleY(1f).setDuration(200)
                    .setInterpolator(new OvershootInterpolator(1.2f)).start();

            // Clamp to exact measured bounds after layout so it never clips off-screen
            dock.post(() -> {
                if (dockView == dock && dock.getWidth() > 0 && dock.getHeight() > 0) {
                    int clampedX = Math.max(dp(ctx, 4), Math.min(dm.widthPixels - dock.getWidth() - dp(ctx, 4), lp.x));
                    int clampedY = Math.max(dp(ctx, 36), Math.min(dm.heightPixels - dock.getHeight() - dp(ctx, 20), lp.y));
                    if (clampedX != lp.x || clampedY != lp.y) {
                        lp.x = clampedX;
                        lp.y = clampedY;
                        try { wm.updateViewLayout(dock, lp); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static LinearLayout.LayoutParams makeBtnLp(int size, int leadMargin, boolean horizontal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        if (horizontal) {
            lp.leftMargin = leadMargin;
        } else {
            lp.topMargin = leadMargin;
        }
        return lp;
    }

    private static View makeDivider(Context ctx, boolean horizontal) {
        View div = new View(ctx);
        div.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams lp;
        if (horizontal) {
            lp = new LinearLayout.LayoutParams(dp(ctx, 1), dp(ctx, 24));
            lp.setMargins(dp(ctx, 6), 0, dp(ctx, 6), 0);
        } else {
            lp = new LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 1));
            lp.setMargins(0, dp(ctx, 6), 0, dp(ctx, 6));
        }
        div.setLayoutParams(lp);
        return div;
    }

    private static TextView makeTextCircleBtn(Context ctx, String text, int sp, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(0xE6FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        tv.setBackground(bg);
        return tv;
    }

    private static void attachDockTouch(Context ctx, WindowManager wm, DisplayMetrics dm,
                                        View dock, WindowManager.LayoutParams lp,
                                        View targetBtn, int action) {
        targetBtn.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean dragged = false;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        dragged = false;
                        dock.setAlpha(1f);
                        if (action >= 0) {
                            v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(80).start();
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX;
                        float dy = e.getRawY() - downY;
                        if (Math.hypot(dx, dy) > dp(ctx, 8)) {
                            dragged = true;
                            int w = Math.max(dock.getWidth(), dp(ctx, 56));
                            int h = Math.max(dock.getHeight(), dp(ctx, 56));
                            lp.x = Math.max(dp(ctx, 4), Math.min(dm.widthPixels - w - dp(ctx, 4), startX + (int) dx));
                            lp.y = Math.max(dp(ctx, 36), Math.min(dm.heightPixels - h - dp(ctx, 20), startY + (int) dy));
                            try { wm.updateViewLayout(dock, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (action >= 0) {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                        }
                        if (dragged) {
                            // Keep the bar dynamically wherever the user dropped it!
                            Prefs.setHoverX(ctx, lp.x);
                            Prefs.setHoverY(ctx, lp.y);
                            dock.setAlpha(0.90f);
                        } else if (action >= 0) {
                            runDockAction(ctx, dock, lp, action);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private static void runDockAction(Context ctx, View dock, WindowManager.LayoutParams lp, int action) {
        switch (action) {
            case ACT_SHOT:
                dock.setVisibility(View.GONE);
                CaptureForegroundService.requestScreenshot(ctx, 90);
                MAIN.postDelayed(() -> {
                    if (!tempHidden && dockView != null) {
                        dockView.setVisibility(View.VISIBLE);
                        dockView.setAlpha(0.90f);
                    }
                }, 750);
                break;
            case ACT_PARTIAL_SHOT:
                dock.setVisibility(View.GONE);
                CaptureForegroundService.requestPartialScreenshot(ctx, 100);
                MAIN.postDelayed(() -> {
                    if (!tempHidden && dockView != null) {
                        dockView.setVisibility(View.VISIBLE);
                        dockView.setAlpha(0.90f);
                    }
                }, 900);
                break;
            case ACT_SCROLL_SHOT:
                dock.setVisibility(View.GONE);
                CaptureForegroundService.requestScrollScreenshot(ctx, 120);
                break;
            case ACT_RECORD:
                dock.setAlpha(0.90f);
                Intent rec = new Intent(ctx, QuickRecordActivity.class);
                rec.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(rec);
                break;
            case ACT_PARTIAL_RECORD:
                dock.setVisibility(View.GONE);
                CaptureForegroundService.requestPartialRecordPicker(ctx, 100);
                break;
            case ACT_ROTATE:
                // Flip Vertical <-> Horizontal right at the current (X, Y) spot!
                Prefs.setHoverX(ctx, lp.x);
                Prefs.setHoverY(ctx, lp.y);
                Prefs.setHoverHorizontal(ctx, !Prefs.isHoverHorizontal(ctx));
                refreshDock(ctx);
                break;
        }
    }

    private static ImageView makeDockIcon(Context ctx, int resId, int bgColor) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(resId);
        iv.setColorFilter(Color.WHITE);
        int pad = dp(ctx, 9);
        iv.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        iv.setBackground(bg);
        return iv;
    }

    private static void hideAllImmediate(Context ctx) {
        View v = dockView;
        dockView = null;
        dockLp = null;
        if (v != null) {
            try {
                WindowManager wm = ctx.getSystemService(WindowManager.class);
                if (wm != null) wm.removeViewImmediate(v);
            } catch (Throwable ignored) {}
        }
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
