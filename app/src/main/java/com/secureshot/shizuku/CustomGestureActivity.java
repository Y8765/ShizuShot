package com.secureshot.shizuku;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/**
 * Interactive Custom Gesture Recorder:
 * User picks finger count (2 / 3 / 4 fingers) and draws ANY shape (circle, diagonal, V, L, curve).
 * Saves 24 normalized points via GestureShapeUtil and activates gesture mode 7 (Custom Drawn).
 */
public class CustomGestureActivity extends AppCompatActivity {
    public static final String EXTRA_SLOT = "gesture_slot";

    private int selectedFingers = 3;
    private TextView chip1, chip2, chip3, chip4;
    private DrawPadView drawPad;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        selectedFingers = Prefs.getCustomGestureFingers(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0C10);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(18), dp(18), dp(18), dp(18));

        TextView title = new TextView(this);
        title.setText(R.string.custom_gesture_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(R.string.custom_gesture_sub);
        sub.setTextColor(0xFF8E939E);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        sLp.bottomMargin = dp(14);
        root.addView(sub, sLp);

        // Compact segmented finger-count picker (1 | 2 | 3 | 4) — never overflows in any language!
        TextView fLabel = new TextView(this);
        fLabel.setText(R.string.custom_gesture_fingers_label);
        fLabel.setTextColor(0xFF8E939E);
        fLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flLp.bottomMargin = dp(6);
        root.addView(fLabel, flLp);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER);
        chip1 = makeChip("1", 1);
        chip2 = makeChip("2", 2);
        chip3 = makeChip("3", 3);
        chip4 = makeChip("4", 4);
        chips.addView(chip1);
        chips.addView(chip2);
        chips.addView(chip3);
        chips.addView(chip4);
        updateChips();
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = dp(14);
        root.addView(chips, cLp);

        // Drawing canvas
        drawPad = new DrawPadView(this);
        GradientDrawable padBg = new GradientDrawable();
        padBg.setColor(0xFF14171F);
        padBg.setCornerRadius(dp(20));
        padBg.setStroke(dp(1), 0x33FFFFFF);
        drawPad.setBackground(padBg);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pLp.bottomMargin = dp(16);
        root.addView(drawPad, pLp);

        // Bottom Clear + Save buttons
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button clearBtn = new Button(this);
        clearBtn.setText(R.string.custom_gesture_clear);
        clearBtn.setOnClickListener(v -> drawPad.clear());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b1.setMarginEnd(dp(8));
        actions.addView(clearBtn, b1);

        Button saveBtn = new Button(this);
        saveBtn.setText(R.string.custom_gesture_save);
        saveBtn.setOnClickListener(v -> {
            float[] norm = drawPad.getNormalizedShape();
            if (norm == null) {
                Toast.makeText(this, R.string.custom_gesture_too_short, Toast.LENGTH_SHORT).show();
                return;
            }
            Prefs.setCustomGestureFingers(this, selectedFingers);
            Prefs.setCustomGesturePoints(this, GestureShapeUtil.serialize(norm));
            // A drawn gesture belongs to the row it was opened from, and to only one row at a time
            int slot = getIntent().getIntExtra(EXTRA_SLOT, 1);
            if (Prefs.getGestureType(this) == 7) Prefs.setGestureType(this, 0);
            if (Prefs.getGesture2Type(this) == 7) Prefs.setGesture2Type(this, 0);
            if (Prefs.getGesture3Type(this) == 7) Prefs.setGesture3Type(this, 0);
            if (Prefs.getGesture4Type(this) == 7) Prefs.setGesture4Type(this, 0);
            if (slot == 4) Prefs.setGesture4Type(this, 7);
            else if (slot == 3) Prefs.setGesture3Type(this, 7);
            else if (slot == 2) Prefs.setGesture2Type(this, 7);
            else Prefs.setGestureType(this, 7);
            CaptureController.get().syncThreeFingerGesture(this);
            Toast.makeText(this, R.string.custom_gesture_saved, Toast.LENGTH_SHORT).show();
            finish();
        });
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b2.setMarginStart(dp(8));
        actions.addView(saveBtn, b2);

        root.addView(actions);
        setContentView(root);
    }

    private TextView makeChip(String text, int fingers) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(10), 0, dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            selectedFingers = fingers;
            updateChips();
        });
        return tv;
    }

    private void updateChips() {
        styleChip(chip1, selectedFingers == 1);
        styleChip(chip2, selectedFingers == 2);
        styleChip(chip3, selectedFingers == 3);
        styleChip(chip4, selectedFingers == 4);
    }

    private void styleChip(TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : 0xFF8E939E);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0xFF1A8CFF : 0xFF1C1F26);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private final class DrawPadView extends View {
        private final float[] xs = new float[512];
        private final float[] ys = new float[512];
        private int count = 0;
        private final Path path = new Path();
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        DrawPadView(Context ctx) {
            super(ctx);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(0xFF1A8CFF);
            strokePaint.setStrokeWidth(dp(6));
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            hintPaint.setColor(0x55FFFFFF);
            hintPaint.setTextAlign(Paint.Align.CENTER);
            hintPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 15, getResources().getDisplayMetrics()));
        }

        void clear() {
            count = 0;
            path.reset();
            invalidate();
        }

        float[] getNormalizedShape() {
            return GestureShapeUtil.normalize(xs, ys, count);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (count == 0) {
                c.drawText(getContext().getString(R.string.custom_gesture_hint), getWidth() / 2f, getHeight() / 2f, hintPaint);
            } else {
                c.drawPath(path, strokePaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX();
            float y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    count = 0;
                    path.reset();
                    path.moveTo(x, y);
                    addPoint(x, y);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (count == 0 || Math.hypot(x - xs[count - 1], y - ys[count - 1]) > dp(4)) {
                        path.lineTo(x, y);
                        addPoint(x, y);
                        invalidate();
                    }
                    return true;
            }
            return true;
        }

        private void addPoint(float x, float y) {
            if (count < xs.length) {
                xs[count] = x;
                ys[count] = y;
                count++;
            }
        }
    }
}
