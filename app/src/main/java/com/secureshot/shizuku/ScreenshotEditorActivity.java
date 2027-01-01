package com.secureshot.shizuku;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Built-in Screenshot Quick Editor (works for both Full Screenshots and Partial Screenshots):
 * - Draw: smooth freehand pen with 5 color swatches
 * - Redact: solid opaque black censor rectangles
 * - Blur: mosaic pixelation censor rectangles (pure Canvas, zero RenderScript issues)
 * - Undo, Clear, Copy to Clipboard, and Save
 */
public class ScreenshotEditorActivity extends AppCompatActivity {
    public static final String EXTRA_MEDIA_URI = "media_uri";
    public static final String EXTRA_MIME = "media_mime";
    public static final String EXTRA_TEMP_BITMAP_PATH = "temp_bitmap_path";
    public static final String EXTRA_TRANSPARENT_PNG = "transparent_png";

    private static final int TOOL_VIEW = -1; // look around only: touches never change the picture
    private static final int TOOL_DRAW = 0;
    private static final int TOOL_REDACT = 1;
    private static final int TOOL_BLUR = 2;

    private static final int[] SWATCH_COLORS = {
            0xFFFF3B30, // Red
            0xFFFFD60A, // Yellow
            0xFF1A8CFF, // Blue
            0xFFFFFFFF, // White
            0xFF000000  // Black
    };

    private Uri sourceMediaUri;
    private String sourceMime;
    private String tempBitmapPath;
    private boolean transparentPng;
    private Bitmap originalBitmap; // preview, smaller than the file for very large pictures
    private float fullScale = 1f;  // file pixels per preview pixel
    private boolean saving = false;

    private EditorCanvasView editorView;
    private TextView btnView, btnDraw, btnRedact, btnBlur;
    private android.widget.ImageView undoBtn, redoBtn;
    private LinearLayout colorRow;
    private View[] swatchViews;
    private int activeTool = TOOL_VIEW;
    private int activeColor = SWATCH_COLORS[0];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String uriStr = getIntent().getStringExtra(EXTRA_MEDIA_URI);
        sourceMime = getIntent().getStringExtra(EXTRA_MIME);
        tempBitmapPath = getIntent().getStringExtra(EXTRA_TEMP_BITMAP_PATH);
        transparentPng = getIntent().getBooleanExtra(EXTRA_TRANSPARENT_PNG, false);

        if (uriStr != null) sourceMediaUri = Uri.parse(uriStr);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                closeEditor();
            }
        });
        // Long screenshots take a while to load, and are edited through a smaller preview
        new Thread(() -> {
            Bitmap preview = null;
            int[] size = new int[2];
            try {
                preview = LargeImages.decode(this::openSource, LargeImages.SCREEN_PIXELS, size);
            } catch (Throwable ignored) {}
            final Bitmap loaded = preview;
            runOnUiThread(() -> {
                if (loaded == null || isFinishing() || isDestroyed()) {
                    finish();
                    return;
                }
                originalBitmap = loaded;
                fullScale = size[0] / (float) loaded.getWidth();
                buildUi();
            });
        }, "EditorLoad").start();
    }

    private InputStream openSource() throws java.io.IOException {
        return sourceMediaUri != null ? getContentResolver().openInputStream(sourceMediaUri)
                : new java.io.FileInputStream(tempBitmapPath);
    }

    /** Asks first when something would be lost. */
    private void closeEditor() {
        if (saving) return;
        boolean unsaved = editorView != null && (editorView.hasEdits() || tempBitmapPath != null);
        if (!unsaved) {
            finish();
            return;
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_discard_title)
                .setPositiveButton(R.string.editor_discard_btn, (d, w) -> finish())
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0C10);
        root.setFitsSystemWindows(true);

        // Main interactive drawing canvas
        editorView = new EditorCanvasView(this, originalBitmap);
        FrameLayout.LayoutParams cvLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cvLp.topMargin = dp(56);
        cvLp.bottomMargin = dp(128);
        if (Build.VERSION.SDK_INT >= 29) {
            // Drawing near the edges must not turn into the system "back" swipe
            editorView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.setSystemGestureExclusionRects(
                    java.util.Collections.singletonList(new android.graphics.Rect(0, 0, r - l, b - t))));
        }
        root.addView(editorView, cvLp);

        // Top action bar: Close | Title | Undo | Copy | Save
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xE60A0C10);
        topBar.setPadding(dp(10), dp(6), dp(12), dp(6));

        TextView closeBtn = makeTopIconBtn("✕", 0xFF2B303B);
        closeBtn.setOnClickListener(v -> closeEditor());
        topBar.addView(closeBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        TextView titleTv = new TextView(this);
        titleTv.setText(R.string.editor_title);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setMaxLines(1);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setPadding(dp(8), 0, dp(4), 0);
        topBar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        undoBtn = makeTopVectorBtn(R.drawable.ic_undo, 0xFF2B303B);
        undoBtn.setOnClickListener(v -> editorView.undo());
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        uLp.setMarginEnd(dp(5));
        topBar.addView(undoBtn, uLp);

        redoBtn = makeTopVectorBtn(R.drawable.ic_redo, 0xFF2B303B);
        redoBtn.setOnClickListener(v -> editorView.redo());
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        rLp.setMarginEnd(dp(6));
        topBar.addView(redoBtn, rLp);

        editorView.onHistoryChanged = this::refreshHistoryButtons;
        refreshHistoryButtons();

        TextView copyBtn = makePillBtn(getString(R.string.action_copy), 0xFF2B303B);
        copyBtn.setOnClickListener(v -> saveEdited(true));
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        cpLp.setMarginEnd(dp(6));
        topBar.addView(copyBtn, cpLp);

        TextView saveBtn = makeTopIconBtn("✓", 0xFF1A8CFF);
        saveBtn.setOnClickListener(v -> saveEdited(false));
        topBar.addView(saveBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        // Bottom frosted toolbar: color swatches (when Draw selected) + Tool pills (Draw | Redact | Blur | Clear)
        LinearLayout bottomWrap = new LinearLayout(this);
        bottomWrap.setOrientation(LinearLayout.VERTICAL);
        bottomWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomWrap.setPadding(dp(12), dp(8), dp(12), dp(16));
        bottomWrap.setBackgroundColor(0xE60A0C10);

        colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = dp(10);
        swatchViews = new View[SWATCH_COLORS.length];
        for (int i = 0; i < SWATCH_COLORS.length; i++) {
            final int col = SWATCH_COLORS[i];
            View sw = new View(this);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            swLp.setMargins(dp(7), 0, dp(7), 0);
            sw.setLayoutParams(swLp);
            sw.setOnClickListener(v -> {
                activeColor = col;
                editorView.setDrawColor(col);
                refreshSwatches();
            });
            swatchViews[i] = sw;
            colorRow.addView(sw);
        }
        bottomWrap.addView(colorRow, crLp);

        LinearLayout toolBar = new LinearLayout(this);
        toolBar.setOrientation(LinearLayout.HORIZONTAL);
        toolBar.setGravity(Gravity.CENTER);
        toolBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable tbBg = new GradientDrawable();
        tbBg.setColor(0xF0181B22);
        tbBg.setCornerRadius(dp(26));
        tbBg.setStroke(dp(1), 0x33FFFFFF);
        toolBar.setBackground(tbBg);

        btnView = makeToolBtn(getString(R.string.editor_view), () -> selectTool(TOOL_VIEW));
        btnDraw = makeToolBtn(getString(R.string.editor_draw), () -> selectTool(TOOL_DRAW));
        btnRedact = makeToolBtn(getString(R.string.editor_redact), () -> selectTool(TOOL_REDACT));
        btnBlur = makeToolBtn(getString(R.string.editor_blur), () -> selectTool(TOOL_BLUR));
        TextView btnClear = makeToolBtn(getString(R.string.editor_clear), () -> editorView.clearAll());
        btnClear.setTextColor(0xFFFF7A6E);

        for (TextView b : new TextView[]{btnView, btnDraw, btnRedact, btnBlur, btnClear}) {
            // Equal widths with shrinking text, so five tools fit in every language
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(4), 0, dp(4), 0);
            b.setMaxLines(1);
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    b, 8, 13, 1, TypedValue.COMPLEX_UNIT_SP);
            toolBar.addView(b, new LinearLayout.LayoutParams(0, dp(36), 1f));
        }

        bottomWrap.addView(toolBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        root.addView(bottomWrap, botLp);

        setContentView(root);
        selectTool(TOOL_VIEW);
        refreshSwatches();
    }

    private void refreshHistoryButtons() {
        if (undoBtn != null && editorView != null) {
            boolean canUndo = editorView.canUndo();
            undoBtn.setEnabled(canUndo);
            undoBtn.setAlpha(canUndo ? 1.0f : 0.35f);
        }
        if (redoBtn != null && editorView != null) {
            boolean canRedo = editorView.canRedo();
            redoBtn.setEnabled(canRedo);
            redoBtn.setAlpha(canRedo ? 1.0f : 0.35f);
        }
    }

    private android.widget.ImageView makeTopVectorBtn(int drawableRes, int bgColor) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageResource(drawableRes);
        iv.setColorFilter(Color.WHITE);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        iv.setBackground(bg);
        return iv;
    }

    private void selectTool(int tool) {
        activeTool = tool;
        editorView.setTool(tool);
        styleToolBtn(btnView, tool == TOOL_VIEW);
        styleToolBtn(btnDraw, tool == TOOL_DRAW);
        styleToolBtn(btnRedact, tool == TOOL_REDACT);
        styleToolBtn(btnBlur, tool == TOOL_BLUR);
        colorRow.setVisibility(tool == TOOL_DRAW ? View.VISIBLE : View.INVISIBLE);
    }

    private void refreshSwatches() {
        for (int i = 0; i < SWATCH_COLORS.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(SWATCH_COLORS[i]);
            boolean sel = (SWATCH_COLORS[i] == activeColor);
            bg.setStroke(dp(sel ? 3 : 1), sel ? 0xFF1A8CFF : 0x66FFFFFF);
            swatchViews[i].setBackground(bg);
        }
    }

    private void saveEdited(boolean alsoCopy) {
        if (saving) return;
        saving = true;
        editorView.setEnabled(false);
        editorView.setAlpha(0.5f);
        final List<EditOp> edits = editorView.snapshot();
        final boolean jpeg = sourceMediaUri != null ? "image/jpeg".equalsIgnoreCase(sourceMime)
                : !transparentPng && Prefs.isJpegFormat(this);
        new Thread(() -> {
            Uri saved = null;
            try {
                saved = (edits.isEmpty() && sourceMediaUri != null) ? sourceMediaUri : writeEdited(edits, jpeg);
            } catch (Throwable t) { // including OutOfMemoryError
                android.util.Log.w("ScreenshotEditor", "Save failed: " + t);
            }
            final Uri result = saved;
            runOnUiThread(() -> {
                saving = false;
                if (result == null) {
                    editorView.setEnabled(true);
                    editorView.setAlpha(1f);
                    Toast.makeText(this, R.string.editor_save_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (alsoCopy) OverlayHelper.copyMediaToClipboard(this, result, jpeg ? "image/jpeg" : "image/png");
                else Toast.makeText(this, R.string.editor_saved, Toast.LENGTH_SHORT).show();
                finish();
            });
        }, "EditorSave").start();
    }

    /** Applies the edits to the full picture. The original is replaced only once the result is complete. */
    private Uri writeEdited(List<EditOp> edits, boolean jpeg) throws Exception {
        Bitmap full = LargeImages.decode(this::openSource, Integer.MAX_VALUE, null);
        if (full == null) return null;
        File ready = File.createTempFile("edited", ".tmp", getCacheDir());
        try {
            editorView.applyTo(full, edits, fullScale);
            try (OutputStream os = new java.io.FileOutputStream(ready)) {
                if (!full.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, jpeg ? 95 : 100, os)) return null;
            }
            full.recycle();
            if (sourceMediaUri != null) {
                try (OutputStream os = getContentResolver().openOutputStream(sourceMediaUri, "wt")) {
                    copyFile(ready, os);
                    return sourceMediaUri;
                } catch (Throwable notOurs) {
                    // A picture from before a reinstall belongs to someone else: save a copy instead
                }
            }
            return insertNewImage(ready, jpeg);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            ready.delete();
        }
    }

    private static void copyFile(File from, OutputStream to) throws java.io.IOException {
        if (to == null) throw new java.io.IOException("no output");
        try (InputStream is = new java.io.FileInputStream(from)) {
            byte[] chunk = new byte[65536];
            int n;
            while ((n = is.read(chunk)) > 0) to.write(chunk, 0, n);
            to.flush();
        }
    }

    private Uri insertNewImage(File ready, boolean asJpeg) {
        ContentResolver cr = getContentResolver();
        Uri uri = null;
        try {
            String name = "ShizuShot_Edit_" + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new Date())
                    + (asJpeg ? ".jpg" : ".png");
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, asJpeg ? "image/jpeg" : "image/png");
            CaptureController.putMediaLocation(cv, Prefs.getImageRelativePath(this), name);
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = cr.openOutputStream(uri)) {
                copyFile(ready, os);
            }
            CaptureController.markMediaReady(cr, uri);
            return uri;
        } catch (Throwable t) {
            if (uri != null) try { cr.delete(uri, null, null); } catch (Throwable ignored) {}
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        if (tempBitmapPath != null && isFinishing()) {
            try { new File(tempBitmapPath).delete(); } catch (Throwable ignored) {}
        }
        if (originalBitmap != null && !originalBitmap.isRecycled()) {
            originalBitmap.recycle();
            originalBitmap = null;
        }
        super.onDestroy();
    }

    private TextView makeTopIconBtn(String txt, int bgCol) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgCol);
        tv.setBackground(bg);
        return tv;
    }

    private TextView makePillBtn(String txt, int bgCol) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgCol);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
        return tv;
    }

    private TextView makeToolBtn(String label, Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTextColor(0xCCFFFFFF);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void styleToolBtn(TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : 0xAAFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0xFF1A8CFF : Color.TRANSPARENT);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static final class EditOp {
        final int tool; // TOOL_DRAW, TOOL_REDACT, TOOL_BLUR
        final int color;
        final float strokeWidthBmp;
        final Path bmpPath; // in bitmap coordinates (for DRAW)
        final RectF bmpRect; // in bitmap coordinates (for REDACT / BLUR)

        EditOp(int tool, int color, float strokeWidthBmp, Path bmpPath, RectF bmpRect) {
            this.tool = tool;
            this.color = color;
            this.strokeWidthBmp = strokeWidthBmp;
            this.bmpPath = bmpPath;
            this.bmpRect = bmpRect;
        }
    }

    private final class EditorCanvasView extends View {
        private final Bitmap baseBitmap;
        private Bitmap workingBitmap;
        private final RectF displayRect = new RectF();
        private final List<EditOp> ops = new ArrayList<>();
        private final List<EditOp> redoStack = new ArrayList<>();
        private List<EditOp> clearedSnapshot = null;
        Runnable onHistoryChanged;

        private int tool = TOOL_VIEW;
        private int drawColor = SWATCH_COLORS[0];

        private Path activePath;
        private RectF activeRect;
        private float startBmpX, startBmpY;

        // Zoom and pan simply move displayRect, so the drawing tools keep working on a zoomed picture
        private final PanZoom panZoom;

        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint redactPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        EditorCanvasView(Context ctx, Bitmap bmp) {
            super(ctx);
            this.baseBitmap = bmp;
            this.workingBitmap = bmp.copy(Bitmap.Config.ARGB_8888, true);
            this.panZoom = new PanZoom(this, displayRect, bmp.getWidth(), bmp.getHeight(), dp(8));

            drawPaint.setStyle(Paint.Style.STROKE);
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);

            redactPaint.setStyle(Paint.Style.FILL);
            redactPaint.setColor(Color.BLACK);

            previewBorderPaint.setStyle(Paint.Style.STROKE);
            previewBorderPaint.setColor(0xCC1A8CFF);
            previewBorderPaint.setStrokeWidth(dp(2));
        }

        void setTool(int t) { this.tool = t; }

        void setDrawColor(int c) { this.drawColor = c; }

        boolean canUndo() { return !ops.isEmpty() || (clearedSnapshot != null && !clearedSnapshot.isEmpty()); }
        boolean hasEdits() { return !ops.isEmpty(); }
        List<EditOp> snapshot() { return new ArrayList<>(ops); }
        boolean canRedo() { return !redoStack.isEmpty(); }

        private void notifyHistory() {
            if (onHistoryChanged != null) onHistoryChanged.run();
        }

        void undo() {
            if (!ops.isEmpty()) {
                EditOp removed = ops.remove(ops.size() - 1);
                redoStack.add(removed);
                rebuildWorkingBitmap();
                invalidate();
                notifyHistory();
            } else if (clearedSnapshot != null && !clearedSnapshot.isEmpty()) {
                ops.addAll(clearedSnapshot);
                clearedSnapshot = null;
                redoStack.clear();
                rebuildWorkingBitmap();
                invalidate();
                notifyHistory();
            }
        }

        void redo() {
            if (!redoStack.isEmpty()) {
                EditOp restored = redoStack.remove(redoStack.size() - 1);
                ops.add(restored);
                rebuildWorkingBitmap();
                invalidate();
                notifyHistory();
            }
        }

        void clearAll() {
            if (!ops.isEmpty()) {
                clearedSnapshot = new ArrayList<>(ops);
                ops.clear();
                redoStack.clear();
                rebuildWorkingBitmap();
                invalidate();
                notifyHistory();
            }
        }

        /** Draws edits made on the preview onto the full picture, which has k times as many pixels per side. */
        void applyTo(Bitmap full, List<EditOp> edits, float k) {
            Canvas c = new Canvas(full);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(k, k);
            for (EditOp op : edits) {
                Path path = null;
                RectF area = null;
                if (op.bmpPath != null) {
                    path = new Path(op.bmpPath);
                    path.transform(m);
                }
                if (op.bmpRect != null) {
                    area = new RectF(op.bmpRect);
                    m.mapRect(area);
                }
                applyOp(c, full, new EditOp(op.tool, op.color, op.strokeWidthBmp * k, path, area));
            }
        }

        private void rebuildWorkingBitmap() {
            if (workingBitmap != null && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = baseBitmap.copy(Bitmap.Config.ARGB_8888, true);
            Canvas c = new Canvas(workingBitmap);
            for (EditOp op : ops) {
                applyOp(c, workingBitmap, op);
            }
        }

        private void applyOp(Canvas c, Bitmap targetBmp, EditOp op) {
            if (op.tool == TOOL_DRAW && op.bmpPath != null) {
                drawPaint.setColor(op.color);
                drawPaint.setStrokeWidth(op.strokeWidthBmp);
                c.drawPath(op.bmpPath, drawPaint);
            } else if (op.tool == TOOL_REDACT && op.bmpRect != null) {
                c.drawRect(op.bmpRect, redactPaint);
            } else if (op.tool == TOOL_BLUR && op.bmpRect != null) {
                pixelateRegion(c, targetBmp, op.bmpRect);
            }
        }

        private void pixelateRegion(Canvas c, Bitmap targetBmp, RectF r) {
            int l = Math.max(0, Math.round(r.left));
            int t = Math.max(0, Math.round(r.top));
            int ri = Math.min(targetBmp.getWidth(), Math.round(r.right));
            int b = Math.min(targetBmp.getHeight(), Math.round(r.bottom));
            int w = ri - l;
            int h = b - t;
            if (w < 4 || h < 4) return;
            try {
                int block = Math.max(12, Math.min(targetBmp.getWidth(), targetBmp.getHeight()) / 42);
                int smallW = Math.max(2, w / block);
                int smallH = Math.max(2, h / block);
                Bitmap region = Bitmap.createBitmap(targetBmp, l, t, w, h);
                Bitmap tiny = Bitmap.createScaledBitmap(region, smallW, smallH, true);
                Paint p = new Paint();
                p.setFilterBitmap(false);
                c.drawBitmap(tiny, new Rect(0, 0, smallW, smallH), new Rect(l, t, ri, b), p);
                tiny.recycle();
                region.recycle();
            } catch (Throwable ignored) {}
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            computeDisplayRect(w, h);
        }

        private void computeDisplayRect(int vw, int vh) {
            panZoom.reset(false);
        }

        private float toBmpX(float vx) {
            if (displayRect.width() <= 0f) return 0f;
            float norm = (vx - displayRect.left) / displayRect.width();
            return Math.max(0f, Math.min(baseBitmap.getWidth(), norm * baseBitmap.getWidth()));
        }

        private float toBmpY(float vy) {
            if (displayRect.height() <= 0f) return 0f;
            float norm = (vy - displayRect.top) / displayRect.height();
            return Math.max(0f, Math.min(baseBitmap.getHeight(), norm * baseBitmap.getHeight()));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (displayRect.isEmpty()) computeDisplayRect(getWidth(), getHeight());
            if (workingBitmap != null && !workingBitmap.isRecycled()) {
                canvas.drawBitmap(workingBitmap, null, displayRect, bmpPaint);
            }
            float scaleX = displayRect.width() / Math.max(1f, (float) baseBitmap.getWidth());
            float scaleY = displayRect.height() / Math.max(1f, (float) baseBitmap.getHeight());

            if (activePath != null && tool == TOOL_DRAW) {
                canvas.save();
                canvas.translate(displayRect.left, displayRect.top);
                canvas.scale(scaleX, scaleY);
                drawPaint.setColor(drawColor);
                drawPaint.setStrokeWidth(Math.max(6f, Math.min(baseBitmap.getWidth(), baseBitmap.getHeight()) * 0.012f));
                canvas.drawPath(activePath, drawPaint);
                canvas.restore();
            } else if (activeRect != null && (tool == TOOL_REDACT || tool == TOOL_BLUR)) {
                RectF vr = new RectF(
                        displayRect.left + activeRect.left * scaleX,
                        displayRect.top + activeRect.top * scaleY,
                        displayRect.left + activeRect.right * scaleX,
                        displayRect.top + activeRect.bottom * scaleY);
                if (tool == TOOL_REDACT) {
                    canvas.drawRect(vr, redactPaint);
                } else {
                    Paint blurTint = new Paint();
                    blurTint.setColor(0x6688AACC);
                    canvas.drawRect(vr, blurTint);
                }
                canvas.drawRect(vr, previewBorderPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!isEnabled()) return true; // saving
            if (tool == TOOL_VIEW) {
                panZoom.onTouch(e);
                return true;
            }
            float bx = toBmpX(e.getX());
            float by = toBmpY(e.getY());
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startBmpX = bx;
                    startBmpY = by;
                    if (tool == TOOL_DRAW) {
                        activePath = new Path();
                        activePath.moveTo(bx, by);
                    } else {
                        activeRect = new RectF(bx, by, bx, by);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (tool == TOOL_DRAW && activePath != null) {
                        activePath.lineTo(bx, by);
                    } else if (activeRect != null) {
                        activeRect.set(
                                Math.min(startBmpX, bx),
                                Math.min(startBmpY, by),
                                Math.max(startBmpX, bx),
                                Math.max(startBmpY, by));
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (tool == TOOL_DRAW && activePath != null) {
                        float strokeW = Math.max(6f, Math.min(baseBitmap.getWidth(), baseBitmap.getHeight()) * 0.012f);
                        EditOp op = new EditOp(TOOL_DRAW, drawColor, strokeW, activePath, null);
                        ops.add(op);
                        redoStack.clear();
                        clearedSnapshot = null;
                        applyOp(new Canvas(workingBitmap), workingBitmap, op);
                        activePath = null;
                        notifyHistory();
                    } else if (activeRect != null && activeRect.width() >= 8f && activeRect.height() >= 8f) {
                        EditOp op = new EditOp(tool, Color.BLACK, 0f, null, new RectF(activeRect));
                        ops.add(op);
                        redoStack.clear();
                        clearedSnapshot = null;
                        applyOp(new Canvas(workingBitmap), workingBitmap, op);
                        activeRect = null;
                        notifyHistory();
                    } else {
                        activeRect = null;
                    }
                    invalidate();
                    return true;
            }
            return true;
        }
    }
}
