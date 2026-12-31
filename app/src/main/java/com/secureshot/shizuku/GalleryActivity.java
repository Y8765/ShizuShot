package com.secureshot.shizuku;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GalleryActivity extends AppCompatActivity {

    private static final class MediaItem {
        final Uri uri;
        final String name;
        final String mime;
        final boolean isVideo;
        final long dateAdded;
        final long durationMs;
        Bitmap thumb;

        MediaItem(Uri uri, String name, String mime, boolean isVideo, long dateAdded, long durationMs) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            this.isVideo = isVideo;
            this.dateAdded = dateAdded;
            this.durationMs = durationMs;
        }
    }

    private final List<MediaItem> items = new ArrayList<>();
    private final ExecutorService loader = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private GridView grid;
    private TextView subtitle, emptyView;
    private GalleryAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);

        grid = findViewById(R.id.gallery_grid);
        subtitle = findViewById(R.id.gallery_subtitle);
        emptyView = findViewById(R.id.gallery_empty);

        adapter = new GalleryAdapter();
        grid.setAdapter(adapter);

        grid.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < items.size()) {
                MediaItem it = items.get(position);
                OverlayHelper.openMedia(this, it.uri, it.mime);
            }
        });

        grid.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < items.size()) {
                showItemActions(items.get(position));
                return true;
            }
            return false;
        });

        findViewById(R.id.btn_open_folder).setOnClickListener(v -> openSaveFolder());
        loadMedia();
    }

    private void showItemActions(MediaItem it) {
        String[] actions = {getString(R.string.action_open), getString(R.string.action_share), getString(R.string.action_delete)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(it.name)
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        OverlayHelper.openMedia(this, it.uri, it.mime);
                    } else if (which == 1) {
                        OverlayHelper.shareMedia(this, it.uri, it.mime);
                    } else if (which == 2) {
                        try {
                            getContentResolver().delete(it.uri, null, null);
                            Toast.makeText(this, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                            loadMedia();
                        } catch (Throwable t) {
                            Toast.makeText(this, R.string.toast_delete_error, Toast.LENGTH_SHORT).show();
                        }
                    }
                }).show();
    }

    private void openSaveFolder() {
        try {
            String rel = Prefs.getImageRelativePath(this);
            Uri docUri = DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents", "primary:" + rel);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setType("image/*");
                startActivity(i);
            } catch (Throwable ignored) {
                Toast.makeText(this, getString(R.string.toast_save_folder, Prefs.getImageRelativePath(this)), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void loadMedia() {
        loader.execute(() -> {
            List<MediaItem> found = new ArrayList<>();
            ContentResolver cr = getContentResolver();

            queryStore(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, found);
            queryStore(cr, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, found);

            Collections.sort(found, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));
            if (found.size() > 120) {
                found = new ArrayList<>(found.subList(0, 120));
            }

            final List<MediaItem> finalItems = found;
            main.post(() -> {
                items.clear();
                items.addAll(finalItems);
                adapter.notifyDataSetChanged();
                subtitle.setText(getString(R.string.gallery_items_count, finalItems.size(), Prefs.getImageRelativePath(this)));
                emptyView.setVisibility(finalItems.isEmpty() ? View.VISIBLE : View.GONE);
                grid.setVisibility(finalItems.isEmpty() ? View.GONE : View.VISIBLE);
            });
        });
    }

    private void queryStore(ContentResolver cr, Uri contentUri, boolean isVideo, List<MediaItem> out) {
        String[] proj = isVideo
                ? new String[]{MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION}
                : new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DATE_ADDED};
        String sel = MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        String[] args = new String[]{isVideo ? "ShizuRec_%" : "ShizuShot_%"};

        try (Cursor c = cr.query(contentUri, proj, sel, args, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (c == null) return;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long date = c.getLong(3);
                long dur = isVideo ? c.getLong(4) : 0L;
                Uri uri = ContentUris.withAppendedId(contentUri, id);
                out.add(new MediaItem(uri, name, mime != null ? mime : (isVideo ? "video/mp4" : "image/png"),
                        isVideo, date, dur));
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        loader.shutdownNow();
        super.onDestroy();
    }

    private final class GalleryAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            FrameLayout cell;
            ImageView iv;
            TextView badge;
            int cellSize = (getResources().getDisplayMetrics().widthPixels - dp(24)) / 3;

            if (convertView == null) {
                cell = new FrameLayout(GalleryActivity.this);
                cell.setLayoutParams(new GridView.LayoutParams(cellSize, cellSize));
                cell.setBackgroundColor(0xFF1A1D24);

                iv = new ImageView(GalleryActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cell.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                badge = new TextView(GalleryActivity.this);
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xBB000000);
                bg.setCornerRadius(dp(8));
                badge.setBackground(bg);
                FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
                bLp.gravity = Gravity.BOTTOM | Gravity.START;
                bLp.setMargins(dp(5), 0, 0, dp(5));
                cell.addView(badge, bLp);

                cell.setTag(new Object[]{iv, badge});
            } else {
                cell = (FrameLayout) convertView;
                Object[] holder = (Object[]) cell.getTag();
                iv = (ImageView) holder[0];
                badge = (TextView) holder[1];
            }

            MediaItem it = items.get(position);
            iv.setTag(it.uri);
            if (it.thumb != null) {
                iv.setImageBitmap(it.thumb);
            } else {
                iv.setImageBitmap(null);
                loader.execute(() -> {
                    try {
                        Bitmap bmp;
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            bmp = getContentResolver().loadThumbnail(it.uri, new Size(320, 320), null);
                        } else {
                            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                            opts.inSampleSize = 4;
                            try (java.io.InputStream is = getContentResolver().openInputStream(it.uri)) {
                                bmp = is != null ? android.graphics.BitmapFactory.decodeStream(is, null, opts) : null;
                            }
                        }
                        it.thumb = bmp;
                        main.post(() -> {
                            if (it.uri.equals(iv.getTag())) {
                                iv.setImageBitmap(bmp);
                            }
                        });
                    } catch (Throwable ignored) {}
                });
            }

            if (it.isVideo) {
                long sec = Math.max(0L, it.durationMs / 1000L);
                badge.setText(String.format(Locale.US, "▶ %02d:%02d", sec / 60L, sec % 60L));
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
            return cell;
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
