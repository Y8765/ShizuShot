package com.secureshot.shizuku;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * Smooth 60fps vector-animated Gesture Preview inside a minimalist phone silhouette.
 * Animates the exact multi-finger swipe / long-press motion for each gesture mode:
 *   0 = Off
 *   1 = 3-Finger Swipe Down
 *   2 = 3-Finger Swipe Right
 *   3 = 3-Finger Swipe Left
 *   4 = 3-Finger Swipe Up
 *   5 = 3-Finger Long-Press (expanding ripple rings)
 *   6 = 4-Finger Swipe Down
 */
public class GesturePreviewView extends View {

    private int gestureType = 2;
    private float[] customPattern = null;
    private float progress = 0f;
    private ValueAnimator animator;

    private final Paint phoneFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint phoneStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cameraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fingerFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fingerRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF phoneRect = new RectF();

    public GesturePreviewView(Context ctx) {
        super(ctx);
        init();
    }

    public GesturePreviewView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        phoneFill.setColor(0xFF14171F);
        phoneStroke.setStyle(Paint.Style.STROKE);
        phoneStroke.setStrokeWidth(dp(2));
        phoneStroke.setColor(0x40FFFFFF);

        cameraPaint.setColor(0xFF07080B);

        fingerFill.setColor(0xFF1A8CFF);
        fingerRing.setStyle(Paint.Style.STROKE);
        fingerRing.setStrokeWidth(dp(2));
        fingerRing.setColor(0x991A8CFF);

        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);
        trailPaint.setStrokeWidth(dp(8));

        textPaint.setColor(0x99FFFFFF);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
    }

    public void setGestureType(int type) {
        this.gestureType = type;
        if (type == 7) {
            customPattern = GestureShapeUtil.deserialize(Prefs.getCustomGesturePoints(getContext()));
        }
        restartAnim();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        restartAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    private void restartAnim() {
        stopAnim();
        if (gestureType <= 0) {
            progress = 0f;
            invalidate();
            return;
        }
        long durationMs = 1550L;
        if (gestureType == 7 && customPattern != null) {
            float pathLen = 0f;
            int pts = GestureShapeUtil.NUM_POINTS;
            for (int i = 1; i < pts; i++) {
                pathLen += (float) Math.hypot(
                        customPattern[i * 2] - customPattern[(i - 1) * 2],
                        customPattern[i * 2 + 1] - customPattern[(i - 1) * 2 + 1]);
            }
            // Scale duration smoothly to the drawn path length (1.8s – 4.2s) so long shapes never fly too fast!
            durationMs = Math.max(1800L, Math.min(4200L, Math.round(pathLen * 1350f)));
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMs);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(gestureType == 7
                ? new android.view.animation.LinearInterpolator()
                : new AccelerateDecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopAnim() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float ph = h - dp(16);
        float pw = Math.min(w - dp(24), ph * 0.56f);
        float left = (w - pw) * 0.5f;
        float top = (h - ph) * 0.5f;
        phoneRect.set(left, top, left + pw, top + ph);

        // Phone silhouette
        c.drawRoundRect(phoneRect, dp(16), dp(16), phoneFill);
        c.drawRoundRect(phoneRect, dp(16), dp(16), phoneStroke);
        // Punch-hole camera
        c.drawCircle(phoneRect.centerX(), phoneRect.top + dp(10), dp(3), cameraPaint);

        if (gestureType <= 0) {
            c.drawText(getContext().getString(R.string.gesture_preview_off), phoneRect.centerX(), phoneRect.centerY() + dp(4), textPaint);
            return;
        }

        // Smooth fade-in (0..0.15), active motion (0.15..0.80), fade-out (0.80..1.0)
        float alphaFactor;
        if (progress < 0.15f) alphaFactor = progress / 0.15f;
        else if (progress > 0.82f) alphaFactor = Math.max(0f, (1f - progress) / 0.18f);
        else alphaFactor = 1f;

        float moveT = Math.max(0f, Math.min(1f, (progress - 0.12f) / 0.68f));
        int alpha255 = Math.round(alphaFactor * 255);

        int fingerCount = (gestureType == 6 || gestureType == 8) ? 4 : 3;
        float r = dp(7);

        if (gestureType == 7) {
            if (customPattern == null) {
                c.drawText(getContext().getString(R.string.gesture_preview_draw), phoneRect.centerX(), phoneRect.centerY() + dp(4), textPaint);
                return;
            }
            int pts = GestureShapeUtil.NUM_POINTS;
            int maxIdx = Math.max(1, Math.min(pts - 1, Math.round(moveT * (pts - 1))));
            float scale = Math.min(pw, ph) * 1.15f;
            float cx = phoneRect.centerX();
            float cy = phoneRect.centerY();
            for (int i = 1; i <= maxIdx; i++) {
                float x0 = cx + customPattern[(i - 1) * 2] * scale;
                float y0 = cy + customPattern[(i - 1) * 2 + 1] * scale;
                float x1 = cx + customPattern[i * 2] * scale;
                float y1 = cy + customPattern[i * 2 + 1] * scale;
                drawTrail(c, x0, y0, x1, y1, alphaFactor);
            }
            float fx = cx + customPattern[maxIdx * 2] * scale;
            float fy = cy + customPattern[maxIdx * 2 + 1] * scale;
            fingerFill.setAlpha(alpha255);
            c.drawCircle(fx, fy, r, fingerFill);
            fingerRing.setAlpha(Math.round(alphaFactor * 140));
            c.drawCircle(fx, fy, r + dp(4), fingerRing);
            return;
        }

        if (gestureType == 5 || gestureType == 9) {
            // 3-Finger Long-Press (5) or 5-Finger Hold (9): stationary finger dots + expanding concentric ripple rings
            float cy = phoneRect.centerY();
            if (gestureType == 5) {
                float spacing = pw * 0.22f;
                float startX = phoneRect.centerX() - spacing;
                for (int i = 0; i < 3; i++) {
                    float fx = startX + i * spacing;
                    float fy = cy + (i == 1 ? -dp(8) : dp(4));
                    fingerFill.setAlpha(alpha255);
                    c.drawCircle(fx, fy, r, fingerFill);

                    float ringR = r + moveT * dp(18);
                    int ringAlpha = Math.round((1f - moveT) * alphaFactor * 210);
                    fingerRing.setAlpha(ringAlpha);
                    c.drawCircle(fx, fy, ringR, fingerRing);
                }
            } else {
                // 5-Finger Hold: natural ergonomic 5-finger placement (thumb + 4 fingertips in gentle arc)
                float cx = phoneRect.centerX();
                float[] xOff = {-pw * 0.34f, -pw * 0.22f, -pw * 0.03f, pw * 0.16f, pw * 0.33f};
                float[] yOff = {dp(20), -dp(4), -dp(14), -dp(8), dp(6)};
                float r5 = dp(6);
                for (int i = 0; i < 5; i++) {
                    float fx = cx + xOff[i];
                    float fy = cy + yOff[i];
                    fingerFill.setAlpha(alpha255);
                    c.drawCircle(fx, fy, r5, fingerFill);

                    float ringR = r5 + moveT * dp(15);
                    int ringAlpha = Math.round((1f - moveT) * alphaFactor * 210);
                    fingerRing.setAlpha(ringAlpha);
                    c.drawCircle(fx, fy, ringR, fingerRing);
                }
            }
            return;
        }

        boolean horizontal = (gestureType == 2 || gestureType == 3);
        if (!horizontal) {
            // Vertical swipes (Down=1, Up=4, 4-Finger Down=6, 4-Finger Up=8)
            boolean down = (gestureType == 1 || gestureType == 6);
            float yStart = down ? (phoneRect.top + ph * 0.26f) : (phoneRect.bottom - ph * 0.24f);
            float yEnd = down ? (phoneRect.bottom - ph * 0.24f) : (phoneRect.top + ph * 0.26f);
            float curY = yStart + (yEnd - yStart) * moveT;

            float span = pw * (fingerCount == 4 ? 0.64f : 0.48f);
            float x0 = phoneRect.centerX() - span * 0.5f;
            float step = span / (fingerCount - 1);

            for (int i = 0; i < fingerCount; i++) {
                float fx = x0 + i * step;
                drawTrail(c, fx, yStart, fx, curY, alphaFactor);
                fingerFill.setAlpha(alpha255);
                c.drawCircle(fx, curY, r, fingerFill);
                fingerRing.setAlpha(Math.round(alphaFactor * 140));
                c.drawCircle(fx, curY, r + dp(4), fingerRing);
            }
        } else {
            // Horizontal swipes (Right=2, Left=3)
            boolean right = (gestureType == 2);
            float xStart = right ? (phoneRect.left + pw * 0.22f) : (phoneRect.right - pw * 0.22f);
            float xEnd = right ? (phoneRect.right - pw * 0.22f) : (phoneRect.left + pw * 0.22f);
            float curX = xStart + (xEnd - xStart) * moveT;

            float span = ph * 0.30f;
            float y0 = phoneRect.centerY() - span * 0.5f;
            float step = span / 2f;

            for (int i = 0; i < 3; i++) {
                float fy = y0 + i * step;
                drawTrail(c, xStart, fy, curX, fy, alphaFactor);
                fingerFill.setAlpha(alpha255);
                c.drawCircle(curX, fy, r, fingerFill);
                fingerRing.setAlpha(Math.round(alphaFactor * 140));
                c.drawCircle(curX, fy, r + dp(4), fingerRing);
            }
        }
    }

    private void drawTrail(Canvas c, float x0, float y0, float x1, float y1, float alphaFactor) {
        if (Math.hypot(x1 - x0, y1 - y0) < dp(3)) return;
        int endAlpha = Math.round(alphaFactor * 140);
        int endColor = Color.argb(endAlpha, 26, 140, 255);
        trailPaint.setShader(new LinearGradient(x0, y0, x1, y1, 0x001A8CFF, endColor, Shader.TileMode.CLAMP));
        c.drawLine(x0, y0, x1, y1, trailPaint);
    }

    private float dp(int v) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
