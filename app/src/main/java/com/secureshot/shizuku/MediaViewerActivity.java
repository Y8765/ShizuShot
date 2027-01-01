package com.secureshot.shizuku;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Lightweight built-in fullscreen Photo & Video Viewer (no external app required).
 * Includes instant Share, Open With..., and Delete buttons.
 */
public class MediaViewerActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "media_uri";
    public static final String EXTRA_MIME = "media_mime";
    public static final String EXTRA_NAME = "media_name";
    public static final String EXTRA_IS_VIDEO = "media_is_video";

    private Uri mediaUri;
    private String mimeType;
    private String displayName;
    private boolean isVideo;
    private VideoView videoView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String uriStr = getIntent().getStringExtra(EXTRA_URI);
        mimeType = getIntent().getStringExtra(EXTRA_MIME);
        displayName = getIntent().getStringExtra(EXTRA_NAME);
        isVideo = getIntent().getBooleanExtra(EXTRA_IS_VIDEO, false);

        if (uriStr == null) {
            finish();
            return;
        }
        mediaUri = Uri.parse(uriStr);
        if (mimeType == null) mimeType = isVideo ? "video/mp4" : "image/png";

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);

        if (isVideo) {
            videoView = new VideoView(this);
            FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            vLp.gravity = Gravity.CENTER;
            vLp.topMargin = dp(52);
            vLp.bottomMargin = dp(74);
            root.addView(videoView, vLp);

            MediaController mc = new MediaController(this);
            mc.setAnchorView(videoView);
            videoView.setMediaController(mc);
            videoView.setVideoURI(mediaUri);
            videoView.setOnPreparedListener(mp -> {
                mp.setLooping(false);
                videoView.start();
            });
        } else {
            PictureView iv = new PictureView(this);
            new Thread(() -> {
                Bitmap loaded = null;
                try {
                    loaded = LargeImages.decodeForViewing(() -> getContentResolver().openInputStream(mediaUri));
                } catch (Throwable ignored) {}
                final Bitmap picture = loaded;
                runOnUiThread(() -> iv.show(picture));
            }, "ViewerLoad").start();
            FrameLayout.LayoutParams iLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            iLp.topMargin = dp(52);
            iLp.bottomMargin = dp(74);
            root.addView(iv, iLp);
        }

        // Top bar (Back + filename)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xCC0A0C10);
        topBar.setPadding(dp(12), dp(8), dp(16), dp(8));

        TextView backBtn = new TextView(this);
        backBtn.setText("✕");
        backBtn.setTextColor(Color.WHITE);
        backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView titleTv = new TextView(this);
        titleTv.setText(displayName != null ? displayName : "");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleTv.setSingleLine(true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(dp(8));
        topBar.addView(titleTv, tLp);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        // Bottom action bar: [Edit (photos)] | Copy | Share | Open With... | Delete
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER);
        bottomBar.setBackgroundColor(0xE00A0C10);
        bottomBar.setPadding(dp(8), dp(10), dp(8), dp(10));

        if (!isVideo) {
            bottomBar.addView(makeActionBtn(getString(R.string.action_edit), 0xFF1A8CFF, () -> {
                OverlayHelper.editMedia(this, mediaUri, mimeType);
                finish();
            }));
        }

        bottomBar.addView(makeActionBtn(getString(R.string.action_copy), 0xFF2B303B, () ->
                OverlayHelper.copyMediaToClipboard(this, mediaUri, mimeType)));

        bottomBar.addView(makeActionBtn(getString(R.string.action_share), isVideo ? 0xFF1A8CFF : 0xFF2B303B, () ->
                OverlayHelper.shareMedia(this, mediaUri, mimeType)));

        bottomBar.addView(makeActionBtn(getString(R.string.action_open_with), 0xFF2B303B, () -> openWithChooser()));

        bottomBar.addView(makeActionBtn(getString(R.string.action_delete), 0xFF3A1E1E, () -> confirmDelete()));

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(68));
        botLp.gravity = Gravity.BOTTOM;
        root.addView(bottomBar, botLp);

        setContentView(root);
    }

    private void openWithChooser() {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(mediaUri, mimeType);
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(view, getString(R.string.action_open_with)));
        } catch (Throwable t) {
            Toast.makeText(this, R.string.err_no_app_open, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CaptureController.REQUEST_DELETE && resultCode == RESULT_OK) finish();
    }

    /** Shows a picture with drag and pinch. Long screenshots open at full width, ready to read. */
    private static final class PictureView extends android.view.View {
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private Bitmap picture;
        private PanZoom panZoom;

        PictureView(android.content.Context ctx) { super(ctx); }

        void show(Bitmap b) {
            if (b == null) return;
            picture = b;
            panZoom = new PanZoom(this, rect, b.getWidth(), b.getHeight(), 0f);
            panZoom.reset(true);
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (panZoom != null) panZoom.reset(true);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            Bitmap done = picture; // up to 100 MB, do not wait for the garbage collector
            picture = null;
            if (done != null) done.recycle();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (picture != null) c.drawBitmap(picture, null, rect, paint);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (panZoom != null) panZoom.onTouch(e);
            return true;
        }
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_delete)
                .setMessage(displayName != null ? displayName : "")
                .setPositiveButton(R.string.action_delete, (d, w) -> {
                    try {
                        if (CaptureController.deleteMedia(this, mediaUri)) {
                            Toast.makeText(this, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                            finish();
                        } else if (!CaptureController.askSystemToDelete(this, java.util.Collections.singletonList(mediaUri))) {
                            Toast.makeText(this, R.string.toast_delete_failed, Toast.LENGTH_LONG).show();
                        }
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private TextView makeActionBtn(String label, int bgColor, Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(bgColor == 0xFF3A1E1E ? 0xFFFF7A6E : Color.WHITE);
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(4), dp(8), dp(4), dp(8));
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                tv, 9, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    @Override
    protected void onPause() {
        if (videoView != null && videoView.isPlaying()) videoView.pause();
        super.onPause();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
