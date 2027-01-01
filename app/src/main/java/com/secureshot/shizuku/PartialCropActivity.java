package com.secureshot.shizuku;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;

/**
 * Fullscreen Partial Screenshot & Partial Screen Recording selector.
 * - Screenshot shapes: Rectangle, 1:1 Circle, Ellipse, Rounded Card, Freeform Lasso.
 * - Recording aspect presets: Free, 1:1 Square, 9:16 Vertical, 16:9 Landscape.
 */
public class PartialCropActivity extends AppCompatActivity {
    public static final String EXTRA_IMAGE_PATH = "image_path";
    public static final String EXTRA_FOR_RECORDING = "for_recording";

    private static final int MODE_RECT = 0;
    private static final int MODE_CIRCLE = 1;
    private static final int MODE_OVAL = 2;
    private static final int MODE_ROUNDED = 3;
    private static final int MODE_LASSO = 4;

    private Bitmap sourceBitmap;
    private CropOverlayView cropView;
    private TextView[] modeBtns;
    private String tempPath;
    private boolean forRecording = false;
    private int recPreset = 0; // 0=Free, 1=1:1, 2=9:16, 3=16:9

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tempPath = getIntent().getStringExtra(EXTRA_IMAGE_PATH);
        forRecording = getIntent().getBooleanExtra(EXTRA_FOR_RECORDING, false);
        if (tempPath == null || !new File(tempPath).exists()) {
            finish();
            return;
        }
        sourceBitmap = BitmapFactory.decodeFile(tempPath);
        if (sourceBitmap == null) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        ImageView bg = new ImageView(this);
        bg.setImageBitmap(sourceBitmap);
        bg.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(bg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        cropView = new CropOverlayView(this);
        root.addView(cropView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Top subtle drag hint pill (fades out once the user drags)
        TextView dragHint = new TextView(this);
        dragHint.setText(R.string.crop_drag_hint);
        dragHint.setTextColor(0xEEFFFFFF);
        dragHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        dragHint.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setColor(0xCC181B22);
        hintBg.setCornerRadius(dp(20));
        hintBg.setStroke(dp(1), 0x33FFFFFF);
        dragHint.setBackground(hintBg);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        SystemBars.keepClear(dragHint, dp(12), 0, dp(48), 0, 0);
        root.addView(dragHint, hintLp);
        cropView.onFirstDrag = () -> dragHint.animate().alpha(0f).setDuration(250).start();

        // Floating dark frosted bottom toolbar
        LinearLayout outerBar = new LinearLayout(this);
        outerBar.setOrientation(LinearLayout.HORIZONTAL);
        outerBar.setGravity(Gravity.CENTER_VERTICAL);
        outerBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        outerBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(0xF0181B22);
        barBg.setCornerRadius(dp(28));
        barBg.setStroke(dp(1), 0x33FFFFFF);
        outerBar.setBackground(barBg);
        outerBar.setElevation(dp(12));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout modesRow = new LinearLayout(this);
        modesRow.setOrientation(LinearLayout.HORIZONTAL);
        modesRow.setGravity(Gravity.CENTER_VERTICAL);

        if (!forRecording) {
            String[] labels = {
                    getString(R.string.shape_rect),
                    getString(R.string.shape_circle),
                    getString(R.string.shape_ellipse),
                    getString(R.string.shape_rounded),
                    getString(R.string.shape_free)
            };
            modeBtns = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                modeBtns[i] = makeModeBtn(labels[i], i == 0);
                modeBtns[i].setOnClickListener(v -> setShotMode(idx));
                modesRow.addView(modeBtns[i]);
            }
        } else {
            cropView.borderPaint.setColor(0xFFF54E3B);
            String[] labels = {getString(R.string.shape_free), "1:1", "9:16", "16:9"};
            modeBtns = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                modeBtns[i] = makeModeBtn(labels[i], i == 0);
                modeBtns[i].setOnClickListener(v -> setRecPreset(idx));
                modesRow.addView(modeBtns[i]);
            }
        }
        scroll.addView(modesRow);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        outerBar.addView(scroll, scLp);

        View sep = new View(this);
        sep.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(dp(1), dp(22));
        sepLp.setMargins(dp(8), 0, dp(8), 0);
        outerBar.addView(sep, sepLp);

        TextView cancelBtn = makeCircleTextBtn("✕", 0xFF3A3C42);
        cancelBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        cLp.rightMargin = dp(8);
        outerBar.addView(cancelBtn, cLp);

        if (!forRecording) {
            TextView editBtn = makeCircleTextBtn("✎", 0xFF2B303B);
            editBtn.setOnClickListener(v -> openInEditor());
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            eLp.rightMargin = dp(8);
            outerBar.addView(editBtn, eLp);
        }

        TextView saveBtn = makeCircleTextBtn(forRecording ? "●" : "✓", forRecording ? 0xFFF54E3B : 0xFF1A8CFF);
        saveBtn.setOnClickListener(v -> saveSelection());
        outerBar.addView(saveBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM;
        barLp.setMargins(dp(14), 0, dp(14), dp(42));
        SystemBars.keepClear(outerBar, dp(12), dp(14), 0, dp(14), dp(42));
        root.addView(outerBar, barLp);

        setContentView(root);
    }

    private void openInEditor() {
        Bitmap result = cropView.extractCropped(sourceBitmap);
        if (result == null) {
            Toast.makeText(this, R.string.crop_too_small, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean transparent = (cropView.mode != MODE_RECT);
        try {
            File editTmp = new File(getCacheDir(), "partial_edit_" + System.currentTimeMillis() + ".png");
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(editTmp)) {
                result.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
            }
            result.recycle();
            Intent i = new Intent(this, ScreenshotEditorActivity.class);
            i.putExtra(ScreenshotEditorActivity.EXTRA_TEMP_BITMAP_PATH, editTmp.getAbsolutePath());
            i.putExtra(ScreenshotEditorActivity.EXTRA_TRANSPARENT_PNG, transparent);
            startActivity(i);
            finish();
        } catch (Throwable t) {
            result.recycle();
            Toast.makeText(this, R.string.editor_save_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void setShotMode(int mode) {
        cropView.setMode(mode);
        for (int i = 0; i < modeBtns.length; i++) {
            styleModeBtn(modeBtns[i], i == mode, false);
        }
    }

    private void setRecPreset(int preset) {
        recPreset = preset;
        cropView.applyAspectPreset(preset);
        for (int i = 0; i < modeBtns.length; i++) {
            styleModeBtn(modeBtns[i], i == preset, true);
        }
    }

    private void saveSelection() {
        if (forRecording) {
            int[] rect = cropView.computeSourceRect(sourceBitmap);
            if (rect == null) {
                Toast.makeText(this, R.string.crop_too_small, Toast.LENGTH_SHORT).show();
                return;
            }
            finish();
            overridePendingTransition(0, 0);
            if (Prefs.isPreRecordDialogEnabled(this) || Prefs.isRecordSysAudio(this)) {
                Intent dlg = new Intent(this, PreRecordDialogActivity.class);
                dlg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_AUTO_START, !Prefs.isPreRecordDialogEnabled(this));
                dlg.putExtra(PreRecordDialogActivity.EXTRA_CROP_L, rect[0]);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_CROP_T, rect[1]);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_CROP_R, rect[2]);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_CROP_B, rect[3]);
                startActivity(dlg);
            } else {
                CaptureForegroundService.requestAreaRecording(this, rect[0], rect[1], rect[2], rect[3], 0, null);
            }
            return;
        }
        Bitmap result = cropView.extractCropped(sourceBitmap);
        if (result == null) {
            Toast.makeText(this, R.string.crop_too_small, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean transparent = (cropView.mode != MODE_RECT);
        CaptureController.get().saveCroppedBitmap(this, result, transparent);
        finish();
    }

    @Override
    protected void onDestroy() {
        HoverButtonManager.syncVisibility(this);
        if (tempPath != null && isFinishing()) {
            try { new File(tempPath).delete(); } catch (Throwable ignored) {}
        }
        if (sourceBitmap != null && !sourceBitmap.isRecycled()) {
            sourceBitmap.recycle();
            sourceBitmap = null;
        }
        super.onDestroy();
    }

    private TextView makeModeBtn(String label, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setPadding(dp(11), dp(8), dp(11), dp(8));
        styleModeBtn(tv, selected, forRecording);
        return tv;
    }

    private void styleModeBtn(TextView tv, boolean selected, boolean redAccent) {
        tv.setTextColor(selected ? Color.WHITE : 0xAAFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(selected ? (redAccent ? 0xFFF54E3B : 0xFF1A8CFF) : Color.TRANSPARENT);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
    }

    private TextView makeCircleTextBtn(String label, int color) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        tv.setBackground(bg);
        return tv;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private final class CropOverlayView extends View {
        int mode = MODE_RECT;
        final RectF sel = new RectF();
        final Path lassoPath = new Path();
        boolean hasLasso = false;
        boolean initialized = false;
        Runnable onFirstDrag;
        boolean firstDragFired = false;

        final Paint dimPaint = new Paint();
        final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        int dragHandle = -1;
        float lastX, lastY;
        float anchorX, anchorY;

        CropOverlayView(Context ctx) {
            super(ctx);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            dimPaint.setColor(0x99000000);
            clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(0xFF1A8CFF);
            borderPaint.setStrokeWidth(dp(2));
            handlePaint.setColor(Color.WHITE);
        }

        private void notifyFirstDrag() {
            if (!firstDragFired) {
                firstDragFired = true;
                if (onFirstDrag != null) onFirstDrag.run();
            }
        }

        void setMode(int m) {
            mode = m;
            if (m == MODE_LASSO) {
                lassoPath.reset();
                hasLasso = false;
            } else if (m == MODE_CIRCLE) {
                float side = Math.min(sel.width(), sel.height());
                float cx = sel.centerX(), cy = sel.centerY();
                sel.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f);
            }
            invalidate();
        }

        void applyAspectPreset(int preset) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f, cy = h * 0.45f;
            float rw, rh;
            if (preset == 1) { // 1:1
                rw = w * 0.78f;
                rh = rw;
            } else if (preset == 2) { // 9:16
                rh = h * 0.62f;
                rw = Math.min(w * 0.88f, rh * (9f / 16f));
            } else if (preset == 3) { // 16:9
                rw = w * 0.90f;
                rh = rw * (9f / 16f);
            } else {
                rw = w * 0.76f;
                rh = h * 0.37f;
            }
            sel.set(clamp(cx - rw / 2f, 0, w - rw), clamp(cy - rh / 2f, 0, h - rh),
                    clamp(cx + rw / 2f, rw, w), clamp(cy + rh / 2f, rh, h));
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (!initialized && w > 0 && h > 0) {
                initialized = true;
                sel.set(w * 0.12f, h * 0.25f, w * 0.88f, h * 0.62f);
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawRect(0, 0, getWidth(), getHeight(), dimPaint);
            if (mode == MODE_RECT) {
                c.drawRoundRect(sel, dp(6), dp(6), clearPaint);
                c.drawRoundRect(sel, dp(6), dp(6), borderPaint);
                drawHandles(c);
            } else if (mode == MODE_ROUNDED) {
                c.drawRoundRect(sel, dp(28), dp(28), clearPaint);
                c.drawRoundRect(sel, dp(28), dp(28), borderPaint);
                drawHandles(c);
            } else if (mode == MODE_OVAL || mode == MODE_CIRCLE) {
                c.drawOval(sel, clearPaint);
                c.drawOval(sel, borderPaint);
                drawHandles(c);
            } else if (hasLasso) {
                c.drawPath(lassoPath, clearPaint);
                c.drawPath(lassoPath, borderPaint);
            }
        }

        private void drawHandles(Canvas c) {
            float r = dp(7);
            c.drawCircle(sel.left, sel.top, r, handlePaint);
            c.drawCircle(sel.right, sel.top, r, handlePaint);
            c.drawCircle(sel.left, sel.bottom, r, handlePaint);
            c.drawCircle(sel.right, sel.bottom, r, handlePaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = clamp(e.getX(), 0, Math.max(1, getWidth()));
            float y = clamp(e.getY(), 0, Math.max(1, getHeight()));
            if (mode == MODE_LASSO) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lassoPath.reset();
                        lassoPath.moveTo(x, y);
                        hasLasso = true;
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lassoPath.lineTo(x, y);
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_UP:
                        lassoPath.close();
                        invalidate();
                        return true;
                }
                return true;
            }

            float hit = dp(28);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    notifyFirstDrag();
                    lastX = x;
                    lastY = y;
                    anchorX = x;
                    anchorY = y;
                    if (!sel.isEmpty() && near(x, y, sel.left, sel.top, hit)) dragHandle = 0;
                    else if (!sel.isEmpty() && near(x, y, sel.right, sel.top, hit)) dragHandle = 1;
                    else if (!sel.isEmpty() && near(x, y, sel.left, sel.bottom, hit)) dragHandle = 2;
                    else if (!sel.isEmpty() && near(x, y, sel.right, sel.bottom, hit)) dragHandle = 3;
                    else if (!sel.isEmpty() && sel.contains(x, y)) dragHandle = 4;
                    else {
                        dragHandle = 5;
                        sel.set(x, y, x, y);
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = x - lastX;
                    float dy = y - lastY;
                    lastX = x;
                    lastY = y;
                    float minSz = dp(40);
                    if (dragHandle == 5) {
                        float left = Math.min(anchorX, x);
                        float top = Math.min(anchorY, y);
                        float right = Math.max(anchorX, x);
                        float bottom = Math.max(anchorY, y);
                        if (mode == MODE_CIRCLE) {
                            float side = Math.min(right - left, bottom - top);
                            left = (x >= anchorX) ? anchorX : anchorX - side;
                            right = (x >= anchorX) ? anchorX + side : anchorX;
                            top = (y >= anchorY) ? anchorY : anchorY - side;
                            bottom = (y >= anchorY) ? anchorY + side : anchorY;
                        }
                        sel.set(left, top, right, bottom);
                    } else if (dragHandle == 0) {
                        sel.left = clamp(sel.left + dx, 0, sel.right - minSz);
                        sel.top = clamp(sel.top + dy, 0, sel.bottom - minSz);
                    } else if (dragHandle == 1) {
                        sel.right = clamp(sel.right + dx, sel.left + minSz, getWidth());
                        sel.top = clamp(sel.top + dy, 0, sel.bottom - minSz);
                    } else if (dragHandle == 2) {
                        sel.left = clamp(sel.left + dx, 0, sel.right - minSz);
                        sel.bottom = clamp(sel.bottom + dy, sel.top + minSz, getHeight());
                    } else if (dragHandle == 3) {
                        sel.right = clamp(sel.right + dx, sel.left + minSz, getWidth());
                        sel.bottom = clamp(sel.bottom + dy, sel.top + minSz, getHeight());
                    } else if (dragHandle == 4) {
                        float nx = clamp(sel.left + dx, 0, getWidth() - sel.width());
                        float ny = clamp(sel.top + dy, 0, getHeight() - sel.height());
                        sel.offsetTo(nx, ny);
                    }
                    if (mode == MODE_CIRCLE && dragHandle >= 0 && dragHandle <= 3) {
                        float side = Math.min(sel.width(), sel.height());
                        if (dragHandle == 0 || dragHandle == 2) sel.left = sel.right - side;
                        else sel.right = sel.left + side;
                        if (dragHandle == 0 || dragHandle == 1) sel.top = sel.bottom - side;
                        else sel.bottom = sel.top + side;
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    dragHandle = -1;
                    return true;
            }
            return true;
        }

        int[] computeSourceRect(Bitmap src) {
            if (getWidth() <= 0 || getHeight() <= 0 || sel.width() < dp(40) || sel.height() < dp(40)) return null;
            float sx = (float) src.getWidth() / getWidth();
            float sy = (float) src.getHeight() / getHeight();
            int l = Math.max(0, Math.round(sel.left * sx));
            int t = Math.max(0, Math.round(sel.top * sy));
            int r = Math.min(src.getWidth(), Math.round(sel.right * sx));
            int b = Math.min(src.getHeight(), Math.round(sel.bottom * sy));
            if ((r - l) < 64 || (b - t) < 64) return null;
            return new int[]{l, t, r, b};
        }

        Bitmap extractCropped(Bitmap src) {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            float sx = (float) src.getWidth() / getWidth();
            float sy = (float) src.getHeight() / getHeight();

            RectF bounds = new RectF();
            if (mode == MODE_LASSO) {
                if (!hasLasso) return null;
                lassoPath.computeBounds(bounds, true);
            } else {
                bounds.set(sel);
            }
            if (bounds.width() < dp(30) || bounds.height() < dp(30)) return null;

            int l = Math.max(0, Math.round(bounds.left * sx));
            int t = Math.max(0, Math.round(bounds.top * sy));
            int w = Math.min(src.getWidth() - l, Math.round(bounds.width() * sx));
            int h = Math.min(src.getHeight() - t, Math.round(bounds.height() * sy));
            if (w <= 10 || h <= 10) return null;

            if (mode == MODE_RECT) {
                Bitmap part = Bitmap.createBitmap(src, l, t, w, h);
                // A full-screen selection returns src itself, which this screen recycles when it closes
                return part == src ? src.copy(Bitmap.Config.ARGB_8888, false) : part;
            }

            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (mode == MODE_OVAL || mode == MODE_CIRCLE) {
                c.drawOval(new RectF(0, 0, w, h), p);
            } else if (mode == MODE_ROUNDED) {
                float rad = Math.min(w, h) * 0.14f;
                c.drawRoundRect(new RectF(0, 0, w, h), rad, rad, p);
            } else {
                Path scaled = new Path(lassoPath);
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.postScale(sx, sy);
                m.postTranslate(-l, -t);
                scaled.transform(m);
                c.drawPath(scaled, p);
            }
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            c.drawBitmap(src, -l, -t, p);
            return out;
        }

        private boolean near(float x, float y, float tx, float ty, float r) {
            return Math.hypot(x - tx, y - ty) <= r;
        }

        private float clamp(float v, float min, float max) {
            return Math.max(min, Math.min(max, v));
        }
    }
}
