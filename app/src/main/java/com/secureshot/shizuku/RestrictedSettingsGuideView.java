package com.secureshot.shizuku;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Lightweight 60fps looping animation that visually shows users how to unlock
 * Android 13-17 "Restricted Settings" before granting Draw Over Other Apps:
 *   Phase 1: Tap the 3-dots menu (⋮) in App Info
 *   Phase 2: Tap "Allow restricted settings"
 *   Phase 3: Toggle "Display over other apps" ON
 */
public class RestrictedSettingsGuideView extends View {

    private static final long CYCLE_MS = 6600L;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint phoneBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint greenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF phoneRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF trackRect = new RectF();
    private final RectF cardRect = new RectF();

    private long startMs = 0L;
    private boolean running = false;

    private String allowLabel = "Allow restricted settings";
    private String overlayLabel = "Display over other apps";
    private String appInfoLabel = "App info";

    public RestrictedSettingsGuideView(Context context) {
        super(context);
        init(context);
    }

    public RestrictedSettingsGuideView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context ctx) {
        allowLabel = ctx.getString(R.string.restricted_anim_allow);
        overlayLabel = ctx.getString(R.string.restricted_anim_overlay);
        appInfoLabel = ctx.getString(R.string.restricted_anim_app_info);

        bgPaint.setColor(0xFF141821);
        phoneBorderPaint.setColor(0xFF2D3548);
        phoneBorderPaint.setStyle(Paint.Style.STROKE);

        barPaint.setColor(0xFF1E2433);
        menuPaint.setColor(0xFF252D40);

        textPaint.setColor(0xFFF3F6FC);
        textPaint.setTextAlign(Paint.Align.CENTER);

        subTextPaint.setColor(0xFF9AA5BA);
        subTextPaint.setTextAlign(Paint.Align.CENTER);

        accentPaint.setColor(0xFF2979FF);
        greenPaint.setColor(0xFF22C55E);

        ripplePaint.setColor(0xFF38BDF8);
        ripplePaint.setStyle(Paint.Style.STROKE);

        strokePaint.setColor(0xFF3B4660);
        strokePaint.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startMs = android.os.SystemClock.uptimeMillis();
        running = true;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float easeOut(float t) {
        float inv = 1f - clamp01(t);
        return 1f - inv * inv * inv;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float dp = getResources().getDisplayMetrics().density;
        long elapsed = (android.os.SystemClock.uptimeMillis() - startMs) % CYCLE_MS;
        float progress = elapsed / (float) CYCLE_MS;

        // 3 equal phases: [0..0.34], [0.34..0.68], [0.68..1.0]
        int phase;
        float local;
        if (progress < 0.34f) {
            phase = 0;
            local = progress / 0.34f;
        } else if (progress < 0.68f) {
            phase = 1;
            local = (progress - 0.34f) / 0.34f;
        } else {
            phase = 2;
            local = (progress - 0.68f) / 0.32f;
        }

        // Mini phone card centered in view
        float padX = 12f * dp;
        float phoneW = Math.min(w - padX * 2f, 270f * dp);
        float phoneH = h - 30f * dp;
        float left = (w - phoneW) * 0.5f;
        float top = 6f * dp;
        phoneRect.set(left, top, left + phoneW, top + phoneH);
        float corner = 18f * dp;

        canvas.drawRoundRect(phoneRect, corner, corner, bgPaint);
        phoneBorderPaint.setStrokeWidth(1.5f * dp);
        canvas.drawRoundRect(phoneRect, corner, corner, phoneBorderPaint);

        // Top app bar inside mini phone
        float barH = 38f * dp;
        float barY = top + barH * 0.5f;
        textPaint.setTextSize(12.5f * dp);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(phase < 2 ? appInfoLabel : overlayLabel,
                left + 16f * dp, barY + 4.5f * dp, textPaint);

        // 3-dots menu button (⋮) in top-right of mini phone
        float dotsX = left + phoneW - 20f * dp;
        float dotsY = barY;
        if (phase < 2) {
            Paint dotP = (phase == 0 && local > 0.35f) ? accentPaint : subTextPaint;
            float r = 2.1f * dp;
            canvas.drawCircle(dotsX, dotsY - 6f * dp, r, dotP);
            canvas.drawCircle(dotsX, dotsY, r, dotP);
            canvas.drawCircle(dotsX, dotsY + 6f * dp, r, dotP);
        }

        // Divider line under app bar
        strokePaint.setStrokeWidth(1f * dp);
        canvas.drawLine(left + 10f * dp, top + barH, left + phoneW - 10f * dp, top + barH, strokePaint);

        if (phase < 2) {
            // App icon + "ShizuShot" header inside mini App Info screen
            float cx = left + phoneW * 0.5f;
            float iconCy = top + barH + 34f * dp;
            accentPaint.setColor(0xFF1E3A8A);
            canvas.drawRoundRect(cx - 18f * dp, iconCy - 18f * dp, cx + 18f * dp, iconCy + 18f * dp,
                    9f * dp, 9f * dp, accentPaint);
            accentPaint.setColor(0xFF38BDF8);
            canvas.drawCircle(cx, iconCy, 7.5f * dp, accentPaint);
            accentPaint.setColor(0xFFFF453A);
            canvas.drawCircle(cx, iconCy, 3.2f * dp, accentPaint);
            accentPaint.setColor(0xFF2979FF);

            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(13f * dp);
            canvas.drawText("ShizuShot", cx, iconCy + 34f * dp, textPaint);

            // Phase 1: Animated tap ripple on ⋮ (3 dots)
            if (phase == 0) {
                float tapT = clamp01((local - 0.25f) / 0.65f);
                drawTapRipple(canvas, dotsX, dotsY, tapT, dp);
            }

            // Phase 2: Dropdown menu popping open + tap on "Allow restricted settings"
            if (phase == 1) {
                float openT = easeOut(clamp01(local / 0.30f));
                float menuW = phoneW * 0.78f;
                float menuH = 38f * dp * openT;
                float mRight = left + phoneW - 10f * dp;
                float mLeft = mRight - menuW;
                float mTop = top + barH - 4f * dp;
                menuRect.set(mLeft, mTop, mRight, mTop + menuH);

                canvas.drawRoundRect(menuRect, 10f * dp, 10f * dp, menuPaint);
                strokePaint.setColor(0xFF38BDF8);
                strokePaint.setStrokeWidth(1.4f * dp);
                canvas.drawRoundRect(menuRect, 10f * dp, 10f * dp, strokePaint);
                strokePaint.setColor(0xFF3B4660);

                if (openT > 0.6f) {
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    textPaint.setTextSize(11.5f * dp);
                    textPaint.setAlpha((int) (255 * clamp01((openT - 0.6f) / 0.4f)));
                    canvas.drawText(allowLabel, (mLeft + mRight) * 0.5f,
                            mTop + menuH * 0.5f + 4f * dp, textPaint);
                    textPaint.setAlpha(255);
                }

                if (local > 0.38f) {
                    float tapT = clamp01((local - 0.38f) / 0.55f);
                    drawTapRipple(canvas, (mLeft + mRight) * 0.5f, mTop + 19f * dp, tapT, dp);
                }
            }
        } else {
            // Phase 3: Overlay toggle sliding cleanly ON + green checkmark
            float rowTop = top + barH + 26f * dp;
            float rowH = 48f * dp;
            cardRect.set(left + 14f * dp, rowTop, left + phoneW - 14f * dp, rowTop + rowH);
            canvas.drawRoundRect(cardRect, 12f * dp, 12f * dp, barPaint);

            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTextSize(11.5f * dp);
            canvas.drawText(overlayLabel, cardRect.left + 12f * dp,
                    cardRect.centerY() + 4f * dp, textPaint);

            float slideT = easeOut(clamp01((local - 0.18f) / 0.36f));
            float swW = 38f * dp;
            float swH = 22f * dp;
            float swRight = cardRect.right - 12f * dp;
            float swLeft = swRight - swW;
            float swTop = cardRect.centerY() - swH * 0.5f;
            trackRect.set(swLeft, swTop, swRight, swTop + swH);

            int trackColor = blendColor(0xFF475569, 0xFF22C55E, slideT);
            accentPaint.setColor(trackColor);
            canvas.drawRoundRect(trackRect, swH * 0.5f, swH * 0.5f, accentPaint);
            accentPaint.setColor(0xFF2979FF);

            float thumbR = 8f * dp;
            float thumbX = (swLeft + swH * 0.5f) + (swW - swH) * slideT;
            Paint whiteP = new Paint(Paint.ANTI_ALIAS_FLAG);
            whiteP.setColor(Color.WHITE);
            canvas.drawCircle(thumbX, trackRect.centerY(), thumbR, whiteP);

            if (local > 0.12f && local < 0.62f) {
                drawTapRipple(canvas, trackRect.centerX(), trackRect.centerY(),
                        clamp01((local - 0.12f) / 0.48f), dp);
            }

            if (slideT > 0.85f) {
                float cx = left + phoneW * 0.5f;
                float cy = cardRect.bottom + 24f * dp;
                greenPaint.setAlpha((int) (255 * clamp01((slideT - 0.85f) / 0.15f)));
                canvas.drawCircle(cx, cy, 12f * dp, greenPaint);
                whiteP.setStyle(Paint.Style.STROKE);
                whiteP.setStrokeWidth(2.4f * dp);
                whiteP.setStrokeCap(Paint.Cap.ROUND);
                whiteP.setStrokeJoin(Paint.Join.ROUND);
                canvas.drawLine(cx - 5f * dp, cy, cx - 1.5f * dp, cy + 3.8f * dp, whiteP);
                canvas.drawLine(cx - 1.5f * dp, cy + 3.8f * dp, cx + 5.5f * dp, cy - 4f * dp, whiteP);
                greenPaint.setAlpha(255);
            }
        }

        // Bottom 3-step progress dots
        float dotsRowY = h - 10f * dp;
        float center = w * 0.5f;
        for (int i = 0; i < 3; i++) {
            float dx = center + (i - 1) * 18f * dp;
            boolean active = (i == phase);
            accentPaint.setColor(active ? (phase == 2 ? 0xFF22C55E : 0xFF38BDF8) : 0xFF3B4660);
            float rw = active ? 12f * dp : 5f * dp;
            canvas.drawRoundRect(dx - rw * 0.5f, dotsRowY - 2.8f * dp,
                    dx + rw * 0.5f, dotsRowY + 2.8f * dp, 3f * dp, 3f * dp, accentPaint);
        }
        accentPaint.setColor(0xFF2979FF);

        if (running) {
            postInvalidateOnAnimation();
        }
    }

    private void drawTapRipple(Canvas canvas, float cx, float cy, float t, float dp) {
        if (t <= 0f || t >= 1f) return;
        float r = (6f + 16f * easeOut(t)) * dp;
        int alpha = (int) (220 * (1f - t));
        ripplePaint.setAlpha(alpha);
        ripplePaint.setStrokeWidth(2.2f * dp);
        canvas.drawCircle(cx, cy, r, ripplePaint);

        accentPaint.setColor(0xFF38BDF8);
        accentPaint.setAlpha((int) (180 * (1f - t * 0.7f)));
        canvas.drawCircle(cx, cy, 4.5f * dp, accentPaint);
        accentPaint.setAlpha(255);
        accentPaint.setColor(0xFF2979FF);
    }

    private static int blendColor(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = (int) (Color.red(c1) * inv + Color.red(c2) * ratio);
        int g = (int) (Color.green(c1) * inv + Color.green(c2) * ratio);
        int b = (int) (Color.blue(c1) * inv + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }
}
