package com.secureshot.shizuku;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity implements Shizuku.OnRequestPermissionResultListener {

    public static final String ACTION_SHORTCUT_SHOT = "com.shizushot.app.SHORTCUT_SHOT";
    public static final String ACTION_SHORTCUT_PARTIAL = "com.shizushot.app.SHORTCUT_PARTIAL";
    public static final String ACTION_SHORTCUT_RECORD = "com.shizushot.app.SHORTCUT_RECORD";
    public static final String ACTION_SHORTCUT_AREA_RECORD = "com.shizushot.app.SHORTCUT_AREA_RECORD";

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

    private View tabHome, tabGallery, tabSettings;
    private ImageView navHomeIcon, navGalleryIcon, navSettingsIcon;
    private TextView navHomeLabel, navGalleryLabel, navSettingsLabel;

    private View dotHero;
    private TextView txtHeroTitle, txtHeroSub, btnHeroAction;
    private TextView recordActionLabel, subShotCard, subRecordCard, txtQuickGestureTitle, valQuickGestureSummary, txtQuickGesture2Title, valQuickGesture2Summary;
    private TextView resValue, codecValue, fpsValue, formatValue, previewSideValue, gestureTypeValue, gestureValue, gesture2TypeValue, gesture2ActionValue, saveFolderValue, languageValue;
    private MaterialSwitch swHover, swSysAudio, swMic;

    private GridView galleryGrid;
    private View gallerySelectionBar;
    private TextView gallerySubtitle, galleryEmpty, txtSelCount, btnSelAll;
    private TextView chipAll, chipImages, chipVideos;
    private int galleryFilter = 0; // 0=all, 1=images, 2=videos
    private boolean selectionMode = false;
    private final java.util.HashSet<Uri> selectedUris = new java.util.HashSet<>();
    private androidx.activity.OnBackPressedCallback selectionBackCallback;

    private final List<MediaItem> allMedia = new ArrayList<>();

    private final androidx.activity.result.ActivityResultLauncher<Intent> folderPickerLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                Uri treeUri = result.getData().getData();
                if (treeUri == null) return;
                try {
                    int flags = result.getData().getFlags()
                            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    if (flags != 0) {
                        getContentResolver().takePersistableUriPermission(treeUri, flags);
                    }
                } catch (Throwable ignored) {}
                String pickedPath = extractFolderPathFromTreeUri(treeUri);
                if (pickedPath != null && !pickedPath.isEmpty()) {
                    Prefs.setSaveFolder(this, pickedPath);
                    updateOptionLabels();
                    refreshMedia();
                    Toast.makeText(this, getString(R.string.toast_save_folder, Prefs.getImageRelativePath(this)), Toast.LENGTH_SHORT).show();
                }
            });

    private static String extractFolderPathFromTreeUri(Uri treeUri) {
        try {
            String docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri);
            if (docId == null) return null;
            int colon = docId.indexOf(':');
            String rel = (colon >= 0) ? docId.substring(colon + 1) : docId;
            rel = rel.trim().replaceAll("^/+|/+$", "");
            return rel.isEmpty() ? "Screenshots" : rel;
        } catch (Throwable t) {
            return null;
        }
    }
    private final List<MediaItem> filteredMedia = new ArrayList<>();
    private final ExecutorService mediaLoader = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private GalleryGridAdapter galleryAdapter;
    private int currentTab = 0;
    private final android.database.ContentObserver mediaObserver = new android.database.ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            refreshMedia();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (handleShortcutIntent(getIntent())) {
            return;
        }
        if (!Prefs.isSetupCompleted(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        Shizuku.addRequestPermissionResultListener(this);

        bindViews();
        wireNavigation();
        wireHomeActions();
        wireGalleryTab();
        wireSettingsTab();
        updateOptionLabels();
        selectTab(0);
        AppUpdater.checkSilentlyIfDue(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcutIntent(intent);
    }

    private boolean handleShortcutIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (action == null) return false;
        long delay = intent.getLongExtra(QuickShotActivity.EXTRA_DELAY_MS, Prefs.getDelayMs(this));
        switch (action) {
            case ACTION_SHORTCUT_SHOT:
                CaptureForegroundService.requestScreenshot(this, delay);
                finish();
                overridePendingTransition(0, 0);
                return true;
            case ACTION_SHORTCUT_PARTIAL:
                CaptureForegroundService.requestPartialScreenshot(this, delay);
                finish();
                overridePendingTransition(0, 0);
                return true;
            case ACTION_SHORTCUT_RECORD:
                if (!CaptureController.get().isRecording() &&
                        (Prefs.isPreRecordDialogEnabled(this) || Prefs.isRecordSysAudio(this))) {
                    Intent dlg = new Intent(this, PreRecordDialogActivity.class);
                    dlg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    dlg.putExtra(PreRecordDialogActivity.EXTRA_AUTO_START, !Prefs.isPreRecordDialogEnabled(this));
                    startActivity(dlg);
                } else {
                    CaptureForegroundService.requestToggleRecording(this, delay);
                }
                finish();
                overridePendingTransition(0, 0);
                return true;
            case ACTION_SHORTCUT_AREA_RECORD:
                CaptureForegroundService.requestPartialRecordPicker(this, delay);
                finish();
                overridePendingTransition(0, 0);
                return true;
            default:
                return false;
        }
    }

    private void bindViews() {
        tabHome = findViewById(R.id.tab_home);
        tabGallery = findViewById(R.id.tab_gallery);
        tabSettings = findViewById(R.id.tab_settings);

        navHomeIcon = findViewById(R.id.nav_home_icon);
        navGalleryIcon = findViewById(R.id.nav_gallery_icon);
        navSettingsIcon = findViewById(R.id.nav_settings_icon);
        navHomeLabel = findViewById(R.id.nav_home_label);
        navGalleryLabel = findViewById(R.id.nav_gallery_label);
        navSettingsLabel = findViewById(R.id.nav_settings_label);

        dotHero = findViewById(R.id.dot_hero);
        txtHeroTitle = findViewById(R.id.txt_hero_title);
        txtHeroSub = findViewById(R.id.txt_hero_sub);
        btnHeroAction = findViewById(R.id.btn_hero_action);

        recordActionLabel = findViewById(R.id.lbl_record_action);
        subShotCard = findViewById(R.id.sub_shot_card);
        subRecordCard = findViewById(R.id.sub_record_card);
        txtQuickGestureTitle = findViewById(R.id.txt_quick_gesture_title);
        valQuickGestureSummary = findViewById(R.id.val_quick_gesture_summary);
        txtQuickGesture2Title = findViewById(R.id.txt_quick_gesture2_title);
        valQuickGesture2Summary = findViewById(R.id.val_quick_gesture2_summary);

        galleryGrid = findViewById(R.id.main_gallery_grid);
        gallerySelectionBar = findViewById(R.id.gallery_selection_bar);
        txtSelCount = findViewById(R.id.txt_sel_count);
        btnSelAll = findViewById(R.id.btn_sel_all);
        gallerySubtitle = findViewById(R.id.main_gallery_subtitle);
        galleryEmpty = findViewById(R.id.main_gallery_empty);
        chipAll = findViewById(R.id.chip_all);
        chipImages = findViewById(R.id.chip_images);
        chipVideos = findViewById(R.id.chip_videos);

        resValue = findViewById(R.id.val_res);
        codecValue = findViewById(R.id.val_codec);
        fpsValue = findViewById(R.id.val_fps);
        formatValue = findViewById(R.id.val_format);
        previewSideValue = findViewById(R.id.val_preview_side);
        gestureTypeValue = findViewById(R.id.val_gesture_type);
        gestureValue = findViewById(R.id.val_gesture);
        gesture2TypeValue = findViewById(R.id.val_gesture2_type);
        gesture2ActionValue = findViewById(R.id.val_gesture2_action);
        saveFolderValue = findViewById(R.id.val_save_folder);
        languageValue = findViewById(R.id.val_language);

        swHover = findViewById(R.id.sw_hover);
        swSysAudio = findViewById(R.id.sw_sys_audio);
        swMic = findViewById(R.id.sw_mic);
    }

    private void wireNavigation() {
        findViewById(R.id.nav_home).setOnClickListener(v -> selectTab(0));
        findViewById(R.id.nav_gallery).setOnClickListener(v -> selectTab(1));
        findViewById(R.id.nav_settings).setOnClickListener(v -> selectTab(2));
    }

    private void selectTab(int tab) {
        currentTab = tab;
        tabHome.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        tabGallery.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);

        int active = 0xFF1A8CFF;
        int inactive = 0xFF8E939E;

        navHomeIcon.setColorFilter(tab == 0 ? active : inactive);
        navHomeLabel.setTextColor(tab == 0 ? active : inactive);
        navGalleryIcon.setColorFilter(tab == 1 ? active : inactive);
        navGalleryLabel.setTextColor(tab == 1 ? active : inactive);
        navSettingsIcon.setColorFilter(tab == 2 ? active : inactive);
        navSettingsLabel.setTextColor(tab == 2 ? active : inactive);

        if (tab == 1) {
            requestMediaPermissionsIfNeeded();
            refreshMedia();
        }
    }

    private void wireHomeActions() {
        findViewById(R.id.card_status_hero).setOnClickListener(v -> {
            Intent i = new Intent(this, SetupActivity.class);
            i.putExtra("from_settings", true);
            startActivity(i);
        });

        findViewById(R.id.card_take_shot).setOnClickListener(v -> {
            if (!checkReady()) return;
            moveTaskToBack(true);
            CaptureForegroundService.requestScreenshot(this, Prefs.getDelayMs(this));
        });

        findViewById(R.id.card_partial_shot).setOnClickListener(v -> {
            if (!checkReady()) return;
            moveTaskToBack(true);
            CaptureForegroundService.requestPartialScreenshot(this, Prefs.getDelayMs(this));
        });

        findViewById(R.id.card_area_record).setOnClickListener(v -> {
            if (!checkReady()) return;
            moveTaskToBack(true);
            CaptureForegroundService.requestPartialRecordPicker(this, Prefs.getDelayMs(this));
        });

        View cardScroll = findViewById(R.id.card_scroll_shot);
        if (cardScroll != null) {
            cardScroll.setOnClickListener(v -> {
                if (!checkReady()) return;
                moveTaskToBack(true);
                CaptureForegroundService.requestScrollScreenshot(this, Prefs.getDelayMs(this));
            });
        }

        findViewById(R.id.card_toggle_record).setOnClickListener(v -> {
            if (!checkReady()) return;
            if (CaptureController.get().isRecording()) {
                CaptureForegroundService.requestStopRecording(this);
                recordActionLabel.postDelayed(this::updateStatus, 350);
            } else if (Prefs.isPreRecordDialogEnabled(this) || Prefs.isRecordSysAudio(this)) {
                moveTaskToBack(true);
                Intent dlg = new Intent(this, PreRecordDialogActivity.class);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_AUTO_START, !Prefs.isPreRecordDialogEnabled(this));
                startActivity(dlg);
            } else {
                moveTaskToBack(true);
                CaptureForegroundService.requestToggleRecording(this, Prefs.getDelayMs(this));
            }
        });

        findViewById(R.id.row_quick_gesture).setOnClickListener(v -> showGestureTypePicker(1));
        View rowG2Home = findViewById(R.id.row_quick_gesture2);
        if (rowG2Home != null) rowG2Home.setOnClickListener(v -> showGestureTypePicker(2));
        findViewById(R.id.row_hover_position).setOnClickListener(v -> showHoverPositionPicker());
        refreshHoverPositionLabel();

        bindSwitch(R.id.sw_hover, Prefs.isHoverButtonEnabled(this), v -> {
            if (v && !OverlayHelper.canDrawOverlays(this)) {
                Toast.makeText(this, R.string.toast_need_overlay, Toast.LENGTH_SHORT).show();
                swHover.setChecked(false);
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            Prefs.setHoverButtonEnabled(this, v);
            HoverButtonManager.syncVisibility(this);
        });
    }

    private void wireGalleryTab() {
        galleryAdapter = new GalleryGridAdapter();
        galleryGrid.setAdapter(galleryAdapter);

        galleryGrid.setOnItemClickListener((p, v, pos, id) -> {
            if (pos >= 0 && pos < filteredMedia.size()) {
                MediaItem it = filteredMedia.get(pos);
                if (selectionMode) {
                    toggleSelection(it.uri);
                } else {
                    openBuiltInViewer(it);
                }
            }
        });

        galleryGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            if (pos >= 0 && pos < filteredMedia.size()) {
                MediaItem it = filteredMedia.get(pos);
                if (!selectionMode) {
                    enterSelectionMode();
                }
                toggleSelection(it.uri);
                return true;
            }
            return false;
        });

        findViewById(R.id.btn_main_select_mode).setOnClickListener(v -> {
            if (selectionMode) exitSelectionMode();
            else enterSelectionMode();
        });
        btnSelAll.setOnClickListener(v -> {
            if (selectedUris.size() >= filteredMedia.size() && !filteredMedia.isEmpty()) {
                selectedUris.clear();
            } else {
                for (MediaItem m : filteredMedia) selectedUris.add(m.uri);
            }
            updateSelectionUi();
        });
        findViewById(R.id.btn_sel_cancel).setOnClickListener(v -> exitSelectionMode());
        findViewById(R.id.btn_sel_share).setOnClickListener(v -> shareSelectedItems());
        findViewById(R.id.btn_sel_delete).setOnClickListener(v -> confirmDeleteSelected());

        chipAll.setOnClickListener(v -> setGalleryFilter(0));
        chipImages.setOnClickListener(v -> setGalleryFilter(1));
        chipVideos.setOnClickListener(v -> setGalleryFilter(2));
        styleFilterChips();

        selectionBackCallback = new androidx.activity.OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (selectionMode) {
                    exitSelectionMode();
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, selectionBackCallback);
    }

    private void openBuiltInViewer(MediaItem it) {
        Intent i = new Intent(this, MediaViewerActivity.class);
        i.putExtra(MediaViewerActivity.EXTRA_URI, it.uri.toString());
        i.putExtra(MediaViewerActivity.EXTRA_MIME, it.mime);
        i.putExtra(MediaViewerActivity.EXTRA_NAME, it.name);
        i.putExtra(MediaViewerActivity.EXTRA_IS_VIDEO, it.isVideo);
        startActivity(i);
    }

    private void enterSelectionMode() {
        selectionMode = true;
        selectedUris.clear();
        updateSelectionUi();
    }

    private void exitSelectionMode() {
        selectionMode = false;
        selectedUris.clear();
        updateSelectionUi();
    }

    private void toggleSelection(Uri uri) {
        if (selectedUris.contains(uri)) selectedUris.remove(uri);
        else selectedUris.add(uri);
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        if (selectionBackCallback != null) {
            selectionBackCallback.setEnabled(selectionMode);
        }
        if (gallerySelectionBar != null) {
            gallerySelectionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        }
        if (txtSelCount != null) {
            txtSelCount.setText(selectedUris.size() + " / " + filteredMedia.size());
        }
        if (btnSelAll != null) {
            boolean allSel = !filteredMedia.isEmpty() && selectedUris.size() >= filteredMedia.size();
            btnSelAll.setText(allSel ? R.string.sel_unselect_all : R.string.sel_select_all);
        }
        if (galleryAdapter != null) galleryAdapter.notifyDataSetChanged();
    }

    private void shareSelectedItems() {
        if (selectedUris.isEmpty()) return;
        try {
            ArrayList<Uri> list = new ArrayList<>(selectedUris);
            Intent send = new Intent(list.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
            send.setType("*/*");
            if (list.size() == 1) send.putExtra(Intent.EXTRA_STREAM, list.get(0));
            else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, list);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, getString(R.string.action_share)));
            exitSelectionMode();
        } catch (Throwable ignored) {}
    }

    private void confirmDeleteSelected() {
        if (selectedUris.isEmpty()) return;
        int count = selectedUris.size();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_delete)
                .setMessage(getString(R.string.sel_delete_confirm, count))
                .setPositiveButton(R.string.action_delete, (d, w) -> {
                    List<Uri> chosen = new ArrayList<>(selectedUris);
                    exitSelectionMode();
                    deleteItems(chosen);
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void deleteItems(List<Uri> uris) {
        int deleted = 0;
        ArrayList<Uri> refused = new ArrayList<>();
        for (Uri u : uris) {
            if (CaptureController.deleteMedia(this, u)) deleted++;
            else refused.add(u);
        }
        if (deleted > 0) {
            Toast.makeText(this, getString(R.string.sel_deleted_count, deleted), Toast.LENGTH_SHORT).show();
        }
        // Captures made before a reinstall no longer belong to the app, so Android has to ask
        if (!refused.isEmpty() && !CaptureController.askSystemToDelete(this, refused)) {
            Toast.makeText(this, R.string.toast_delete_failed, Toast.LENGTH_LONG).show();
        }
        refreshMedia();
    }

    private void setGalleryFilter(int f) {
        galleryFilter = f;
        styleFilterChips();
        applyGalleryFilter();
    }

    private void styleFilterChips() {
        styleChip(chipAll, galleryFilter == 0);
        styleChip(chipImages, galleryFilter == 1);
        styleChip(chipVideos, galleryFilter == 2);
    }

    private void styleChip(TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : 0xFF8E939E);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0xFF1A8CFF : 0xFF1C1F26);
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
    }

    private void applyGalleryFilter() {
        filteredMedia.clear();
        for (MediaItem m : allMedia) {
            if (galleryFilter == 0 || (galleryFilter == 1 && !m.isVideo) || (galleryFilter == 2 && m.isVideo)) {
                filteredMedia.add(m);
            }
        }
        // Never keep something selected that is no longer on screen: Delete would remove it unseen
        java.util.Set<Uri> visible = new java.util.HashSet<>();
        for (MediaItem m : filteredMedia) visible.add(m.uri);
        selectedUris.retainAll(visible);
        updateSelectionUi();
        gallerySubtitle.setText(getString(R.string.gallery_items_count, filteredMedia.size(), Prefs.getImageRelativePath(this)));
        galleryEmpty.setVisibility(filteredMedia.isEmpty() ? View.VISIBLE : View.GONE);
        galleryGrid.setVisibility(filteredMedia.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showMediaActions(MediaItem it) {
        String[] actions = {getString(R.string.action_open), getString(R.string.action_share), getString(R.string.action_delete)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(it.name)
                .setItems(actions, (d, which) -> {
                    if (which == 0) OverlayHelper.openMedia(this, it.uri, it.mime);
                    else if (which == 1) OverlayHelper.shareMedia(this, it.uri, it.mime);
                    else if (which == 2) {
                        deleteItems(java.util.Collections.singletonList(it.uri));
                    }
                }).show();
    }

    private void wireSettingsTab() {
        findViewById(R.id.row_res).setOnClickListener(v -> {
            String[] items = {
                    getString(R.string.dlg_res_2k),
                    getString(R.string.dlg_res_1080p),
                    getString(R.string.dlg_res_720p),
                    getString(R.string.dlg_res_480p)
            };
            int[] widths = {1440, 1080, 720, 480};
            int[] rates = {32, 16, 8, 4};
            int curW = Prefs.getRecordMaxWidth(this);
            int cur = curW >= 1200 ? 0 : (curW >= 900 ? 1 : (curW >= 600 ? 2 : 3));
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_quality)
                    .setSingleChoiceItems(items, cur, (d, which) -> {
                        Prefs.setRecordMaxWidth(this, widths[which]);
                        Prefs.setRecordBitrateMbps(this, rates[which]);
                        updateOptionLabels();
                        d.dismiss();
                    }).show();
        });

        findViewById(R.id.row_codec).setOnClickListener(v -> {
            String[] items = {getString(R.string.dlg_codec_h264), getString(R.string.dlg_codec_h265)};
            int cur = Prefs.isUseHevc(this) ? 1 : 0;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_codec)
                    .setSingleChoiceItems(items, cur, (d, which) -> {
                        Prefs.setUseHevc(this, which == 1);
                        updateOptionLabels();
                        d.dismiss();
                    }).show();
        });

        findViewById(R.id.row_fps).setOnClickListener(v -> {
            String[] items = {
                    getString(R.string.dlg_fps_30),
                    getString(R.string.dlg_fps_24),
                    getString(R.string.dlg_fps_20),
                    getString(R.string.dlg_fps_15)
            };
            int[] vals = {30, 24, 20, 15};
            int f = Prefs.getRecordFps(this);
            int cur = f >= 28 ? 0 : (f >= 22 ? 1 : (f >= 18 ? 2 : 3));
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_fps)
                    .setSingleChoiceItems(items, cur, (d, which) -> {
                        Prefs.setRecordFps(this, vals[which]);
                        updateOptionLabels();
                        d.dismiss();
                    }).show();
        });

        findViewById(R.id.row_gesture_type).setOnClickListener(v -> showGestureTypePicker(1));

        findViewById(R.id.row_gesture).setOnClickListener(v -> showGestureActionPicker(false));

        findViewById(R.id.row_gesture2_type).setOnClickListener(v -> showGestureTypePicker(2));

        findViewById(R.id.row_gesture2_action).setOnClickListener(v -> showGestureActionPicker(true));

        findViewById(R.id.row_format).setOnClickListener(v -> {
            String[] items = {getString(R.string.dlg_fmt_png), getString(R.string.dlg_fmt_jpg)};
            int cur = Prefs.isJpegFormat(this) ? 1 : 0;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_format)
                    .setSingleChoiceItems(items, cur, (d, which) -> {
                        Prefs.setJpegFormat(this, which == 1);
                        updateOptionLabels();
                        d.dismiss();
                    }).show();
        });

        findViewById(R.id.row_preview_side).setOnClickListener(v -> {
            String[] items = {getString(R.string.dlg_side_right), getString(R.string.dlg_side_left)};
            int cur = Prefs.isPreviewOnRight(this) ? 0 : 1;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_preview_side)
                    .setSingleChoiceItems(items, cur, (d, which) -> {
                        Prefs.setPreviewOnRight(this, which == 0);
                        updateOptionLabels();
                        d.dismiss();
                    }).show();
        });

        findViewById(R.id.row_language).setOnClickListener(v -> {
            String[] labels = {
                    getString(R.string.lang_system),
                    "English",
                    "עברית (Hebrew)",
                    "العربية (Arabic)",
                    "Español (Spanish)",
                    "Português (Portuguese)",
                    "Français (French)",
                    "Deutsch (German)",
                    "Italiano (Italian)",
                    "Русский (Russian)",
                    "Українська (Ukrainian)",
                    "Polski (Polish)",
                    "Nederlands (Dutch)",
                    "Türkçe (Turkish)",
                    "简体中文 (Chinese Simplified)",
                    "繁體中文 (Chinese Traditional)",
                    "日本語 (Japanese)",
                    "한국어 (Korean)",
                    "हिन्दी (Hindi)",
                    "Tiếng Việt (Vietnamese)",
                    "ไทย (Thai)"
            };
            String[] tags = {"", "en", "iw", "ar", "es", "pt", "fr", "de", "it", "ru", "uk", "pl", "nl", "tr", "zh-CN", "zh-TW", "ja", "ko", "hi", "vi", "th"};
            LocaleListCompat cur = AppCompatDelegate.getApplicationLocales();
            String curTag = cur.isEmpty() ? "" : cur.toLanguageTags();
            int checked = 0;
            for (int i = 1; i < tags.length; i++) {
                if (curTag.startsWith(tags[i]) || (tags[i].equals("iw") && curTag.startsWith("he"))) {
                    checked = i;
                    break;
                }
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.set_language)
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        d.dismiss();
                        LocaleListCompat next = tags[which].isEmpty()
                                ? LocaleListCompat.getEmptyLocaleList()
                                : LocaleListCompat.forLanguageTags(tags[which]);
                        AppCompatDelegate.setApplicationLocales(next);
                    }).show();
        });

        findViewById(R.id.row_save_folder).setOnClickListener(v -> {
            String[] presets = {
                    getString(R.string.folder_preset_default),
                    getString(R.string.folder_preset_dedicated),
                    "DCIM/ShizuShot",
                    getString(R.string.folder_preset_custom)
            };
            String[] vals = {"Screenshots", "ShizuShot", "DCIM/ShizuShot", ""};
            String cur = Prefs.getSaveFolder(this);
            int checked = cur.equals("Screenshots") ? 0 : (cur.equals("ShizuShot") || cur.equals("SecureShot") ? 1 : (cur.equals("DCIM/ShizuShot") || cur.equals("DCIM/SecureShot") ? 2 : 3));
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dlg_save_folder_title)
                    .setSingleChoiceItems(presets, checked, (d, which) -> {
                        d.dismiss();
                        if (which < 3) {
                            Prefs.setSaveFolder(this, vals[which]);
                            updateOptionLabels();
                            refreshMedia();
                        } else {
                            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                            if (Build.VERSION.SDK_INT >= 26) {
                                try {
                                    Uri initial = android.provider.DocumentsContract.buildDocumentUri(
                                            "com.android.externalstorage.documents", "primary:Pictures");
                                    intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initial);
                                } catch (Throwable ignored) {}
                            }
                            try {
                                folderPickerLauncher.launch(intent);
                            } catch (Throwable t) {
                                Toast.makeText(this, R.string.err_no_app_open, Toast.LENGTH_SHORT).show();
                            }
                        }
                    }).show();
        });

        TextView tvFooter = findViewById(R.id.tv_version_footer);
        if (tvFooter != null) {
            tvFooter.setText("ShizuShot · v" + AppUpdater.getInstalledVersionName(this) + " · by Y8765 · MIT");
        }

        View rowUpdates = findViewById(R.id.row_check_updates);
        if (rowUpdates != null) {
            rowUpdates.setOnClickListener(v -> AppUpdater.checkForUpdate(this, true));
        }

        View rowGithub = findViewById(R.id.row_about_github);
        if (rowGithub != null) {
            rowGithub.setOnClickListener(v ->
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Y8765/ShizuShot"))));
        }

        View rowChangelog = findViewById(R.id.row_about_changelog);
        if (rowChangelog != null) {
            rowChangelog.setOnClickListener(v -> AppUpdater.showChangelogScreen(this));
        }

        findViewById(R.id.row_gesture_test).setOnClickListener(v -> showGestureTest());

        View rowHyperOs = findViewById(R.id.row_about_hyperos);
        if (rowHyperOs != null) {
            rowHyperOs.setOnClickListener(v -> showHyperOsHelpDialog());
        }

        View rowIssues = findViewById(R.id.row_about_issues);
        if (rowIssues != null) {
            rowIssues.setOnClickListener(v ->
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Y8765/ShizuShot/issues"))));
        }

        View rowDiag = findViewById(R.id.row_about_diagnostics);
        if (rowDiag != null) {
            rowDiag.setOnClickListener(v -> {
                Toast.makeText(this, R.string.gallery_loading, Toast.LENGTH_SHORT).show();
                CaptureController.get().collectDiagnostics(this, report -> {
                    if (isFinishing() || isDestroyed()) return;
                    android.widget.ScrollView sv = new android.widget.ScrollView(this);
                    TextView tv = new TextView(this);
                    tv.setText(report);
                    tv.setTypeface(android.graphics.Typeface.MONOSPACE);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    tv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.oplus_text_primary));
                    tv.setTextIsSelectable(true);
                    int pad = dp(18);
                    tv.setPadding(pad, dp(12), pad, dp(8));
                    sv.addView(tv);
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.about_diagnostics_title)
                            .setView(sv)
                            .setPositiveButton(R.string.btn_copy, (d, w) -> {
                                android.content.ClipboardManager cm =
                                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("ShizuShot Diagnostics", report));
                                    Toast.makeText(this, R.string.toast_diagnostics_copied, Toast.LENGTH_SHORT).show();
                                }
                            })
                            .setNeutralButton(R.string.action_share, (d, w) -> {
                                Intent send = new Intent(Intent.ACTION_SEND);
                                send.setType("text/plain");
                                send.putExtra(Intent.EXTRA_SUBJECT, "ShizuShot Diagnostics");
                                send.putExtra(Intent.EXTRA_TEXT, report);
                                startActivity(Intent.createChooser(send, getString(R.string.action_share)));
                            })
                            .setNegativeButton(R.string.btn_cancel, null)
                            .show();
                });
            });
        }

        findViewById(R.id.row_setup).setOnClickListener(v -> {
            Intent i = new Intent(this, SetupActivity.class);
            i.putExtra("from_settings", true);
            startActivity(i);
        });

        findViewById(R.id.row_reset_capture).setOnClickListener(v ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.dlg_reset_capture_title)
                        .setMessage(R.string.dlg_reset_capture_msg)
                        .setPositiveButton(R.string.dlg_reset_btn, (d, w) -> {
                            Prefs.resetCaptureDefaults(this);
                            syncAllSwitchesFromPrefs();
                            updateOptionLabels();
                            HoverButtonManager.syncVisibility(this);
                            CaptureController.get().syncThreeFingerGesture(this);
                            Toast.makeText(this, R.string.dlg_reset_capture_done, Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(R.string.btn_cancel, null)
                        .show());

        findViewById(R.id.row_reset_app).setOnClickListener(v ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.dlg_reset_all_title)
                        .setMessage(R.string.dlg_reset_all_msg)
                        .setPositiveButton(R.string.dlg_reset_all_btn, (d, w) -> {
                            Prefs.resetAll(this);
                            HoverButtonManager.syncVisibility(this);
                            CaptureController.get().syncThreeFingerGesture(this);
                            Intent restart = new Intent(this, SetupActivity.class);
                            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                            startActivity(restart);
                            finish();
                        })
                        .setNegativeButton(R.string.btn_cancel, null)
                        .show());

        bindSwitch(R.id.sw_sys_audio, Prefs.isRecordSysAudio(this), v -> {
            Prefs.setRecordSysAudio(this, v);
            updateOptionLabels();
        });
        bindSwitch(R.id.sw_mic, Prefs.isRecordMic(this), v -> {
            Prefs.setRecordMic(this, v);
            updateOptionLabels();
        });
        bindSwitch(R.id.sw_touches, Prefs.isShowTouches(this), v -> Prefs.setShowTouches(this, v));
        bindSwitch(R.id.sw_hide_bars, Prefs.isHideSystemBars(this), v -> Prefs.setHideSystemBars(this, v));
        bindSwitch(R.id.sw_screen_off, Prefs.isStopOnScreenOff(this), v -> Prefs.setStopOnScreenOff(this, v));
        bindSwitch(R.id.sw_pre_dialog, Prefs.isPreRecordDialogEnabled(this), v -> Prefs.setPreRecordDialogEnabled(this, v));
        bindSwitch(R.id.sw_sound, Prefs.isShutterSoundEnabled(this), v -> Prefs.setShutterSoundEnabled(this, v));
        bindSwitch(R.id.sw_floating_preview, Prefs.isFloatingPreviewEnabled(this), v -> Prefs.setFloatingPreviewEnabled(this, v));
    }

    private void showGestureActionPicker(boolean isSecond) {
        String[] items = {
                getString(R.string.act_off),
                getString(R.string.act_full_shot),
                getString(R.string.act_partial_shot),
                getString(R.string.act_full_rec),
                getString(R.string.act_partial_rec),
                getString(R.string.act_scroll_shot)
        };
        int cur = isSecond ? Prefs.getGesture2Action(this) : Prefs.getThreeFingerAction(this);
        new MaterialAlertDialogBuilder(this)
                .setTitle(isSecond ? R.string.set_gesture2_action : R.string.dlg_gesture_action_title)
                .setSingleChoiceItems(items, cur, (d, which) -> {
                    int otherType = gestureTypeOf(isSecond ? 1 : 2);
                    int thisType = isSecond ? Prefs.getGesture2Type(this) : Prefs.getGestureType(this);
                    if (which > 0 && thisType > 0 && thisType == otherType) {
                        int otherAction = isSecond ? Prefs.getThreeFingerAction(this) : Prefs.getGesture2Action(this);
                        Toast.makeText(this, getString(R.string.toast_gesture_already_used, items[otherAction]), Toast.LENGTH_LONG).show();
                        d.dismiss();
                        return;
                    }
                    if (isSecond) Prefs.setGesture2Action(this, which);
                    else Prefs.setThreeFingerAction(this, which);
                    updateOptionLabels();
                    CaptureController.get().syncThreeFingerGesture(this);
                    d.dismiss();
                }).show();
    }

    /** Shows live how many fingers the service sees, the quickest way to tell if gestures can work on a phone. */
    private void showGestureTest() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.oplus_text_primary));
        tv.setPadding(dp(24), dp(16), dp(24), dp(48));
        tv.setText(R.string.gallery_loading);
        final boolean[] open = {true};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.gesture_test_title)
                .setView(tv)
                .setPositiveButton(R.string.btn_cancel, null)
                .setOnDismissListener(d -> open[0] = false)
                .show();
        new Thread(() -> {
            boolean reset = true;
            long startedAt = android.os.SystemClock.elapsedRealtime();
            while (open[0] && !isDestroyed()) {
                int[] s = CaptureController.get().readTouchStats(reset);
                if (s != null) reset = false;
                String text = s != null ? getString(R.string.gesture_test_msg, s[0], s[1], s[2])
                        : getString(whyNoTouchStats(android.os.SystemClock.elapsedRealtime() - startedAt));
                runOnUiThread(() -> tv.setText(text));
                try { Thread.sleep(120); } catch (InterruptedException ignored) { return; }
            }
        }, "GestureTest").start();
    }

    /** Without the service there is nothing to measure, and that must not look like a limit of the phone. */
    private static int whyNoTouchStats(long waitedMs) {
        try {
            if (!Shizuku.pingBinder()) return R.string.toast_shizuku_inactive;
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return R.string.toast_shizuku_perm_needed;
        } catch (Throwable t) {
            return R.string.toast_shizuku_inactive;
        }
        return waitedMs > 8000L ? R.string.toast_shizuku_bind_failed : R.string.gallery_loading;
    }

    private int gestureTypeOf(int slot) {
        if (slot == 2) return Prefs.getGesture2Action(this) > 0 ? Prefs.getGesture2Type(this) : 0;
        return Prefs.getThreeFingerAction(this) > 0 ? Prefs.getGestureType(this) : 0;
    }

    private void openGestureDrawing(int slot) {
        startActivity(new Intent(this, CustomGestureActivity.class).putExtra(CustomGestureActivity.EXTRA_SLOT, slot));
    }

    private void showGestureTypePicker(int slot) {
        String[] items = {
                getString(R.string.g_off),
                getString(R.string.g_3f_down),
                getString(R.string.g_3f_right),
                getString(R.string.g_3f_left),
                getString(R.string.g_3f_up),
                getString(R.string.g_3f_hold),
                getString(R.string.g_4f_down),
                getString(R.string.g_custom_drawn)
        };
        String[] actionLabels = {
                getString(R.string.val_off),
                getString(R.string.card_shot_title),
                getString(R.string.card_partial_title),
                getString(R.string.card_record_title),
                getString(R.string.card_area_record_title),
                getString(R.string.card_scroll_title)
        };
        int curType = slot == 2 ? Prefs.getGesture2Type(this) : Prefs.getGestureType(this);
        java.util.Map<Integer, String> inUseBy = new java.util.HashMap<>();
        int otherType = gestureTypeOf(slot == 2 ? 1 : 2);
        int otherAction = slot == 2 ? Prefs.getThreeFingerAction(this) : Prefs.getGesture2Action(this);
        if (otherType > 0) inUseBy.put(otherType, actionLabels[Math.max(0, Math.min(actionLabels.length - 1, otherAction))]);

        java.util.Set<String> sysConflicts = new java.util.HashSet<>();
        String conflictCsv = CaptureController.get().getSystemGestureConflicts();
        if (conflictCsv != null && !conflictCsv.isEmpty()) {
            for (String part : conflictCsv.split(",")) {
                String t = part.trim();
                if (!t.isEmpty()) sysConflicts.add(t);
            }
        }

        final int[] selected = {Math.max(0, Math.min(items.length - 1, curType))};

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(8), dp(18), dp(14));

        // 1. Pinned live animated gesture preview on top (never scrolls out of view)
        GesturePreviewView preview = new GesturePreviewView(this);
        preview.setGestureType(selected[0]);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(122));
        pLp.bottomMargin = dp(6);
        root.addView(preview, pLp);

        // 2. Compact radio list (only this list scrolls if needed on tiny screens)
        android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        rg.setOrientation(android.widget.RadioGroup.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            String label = items[i];
            if (inUseBy.containsKey(i)) {
                label = label + " (" + getString(R.string.gesture_in_use_by, inUseBy.get(i)) + ")";
            } else if (i > 0 && sysConflicts.contains(String.valueOf(i))) {
                label = label + " (" + getString(R.string.gesture_used_by_system) + ")";
            }
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(label);
            rb.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.oplus_text_primary));
            rb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            rb.setMinHeight(dp(34));
            rb.setMinimumHeight(dp(34));
            rb.setPadding(dp(6), dp(2), dp(6), dp(2));
            rb.setChecked(i == selected[0]);
            rb.setOnClickListener(v -> {
                selected[0] = idx;
                preview.setGestureType(idx);
            });
            rg.addView(rb);
        }

        android.widget.ScrollView listScroll = new android.widget.ScrollView(this);
        listScroll.setScrollbarFadingEnabled(false);
        listScroll.addView(rg);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        root.addView(listScroll, sLp);

        // 3. Pinned non-scrolling action buttons at bottom (Draw Gesture + Cancel / Save)
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(slot == 2 ? R.string.set_gesture2_type : R.string.set_gesture_type)
                .setView(root)
                .create();

        com.google.android.material.button.MaterialButton btnDraw =
                new com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btnDraw.setText(R.string.btn_draw_gesture);
        btnDraw.setAllCaps(false);
        btnDraw.setCornerRadius(dp(12));
        LinearLayout.LayoutParams drawLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        drawLp.topMargin = dp(8);
        btnDraw.setOnClickListener(v -> {
            dialog.dismiss();
            openGestureDrawing(slot);
        });
        root.addView(btnDraw, drawLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(android.view.Gravity.END);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);

        com.google.android.material.button.MaterialButton btnCancel =
                new com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        btnCancel.setText(R.string.btn_cancel);
        btnCancel.setAllCaps(false);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        actionRow.addView(btnCancel, new LinearLayout.LayoutParams(
                0, dp(42), 1f));

        com.google.android.material.button.MaterialButton btnSave =
                new com.google.android.material.button.MaterialButton(this);
        btnSave.setText(R.string.btn_save);
        btnSave.setAllCaps(false);
        btnSave.setCornerRadius(dp(12));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                0, dp(42), 1f);
        saveLp.setMarginStart(dp(8));
        btnSave.setOnClickListener(v -> {
            if (inUseBy.containsKey(selected[0])) {
                Toast.makeText(this, getString(R.string.toast_gesture_already_used, inUseBy.get(selected[0])), Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            if (selected[0] == 7 && Prefs.getCustomGesturePoints(this).isEmpty()) {
                openGestureDrawing(slot);
                return;
            }
            if (slot == 2) Prefs.setGesture2Type(this, selected[0]);
            else Prefs.setGestureType(this, selected[0]);
            if (selected[0] > 0 && sysConflicts.contains(String.valueOf(selected[0]))) {
                Toast.makeText(this, R.string.toast_gesture_system_conflict, Toast.LENGTH_LONG).show();
            }
            updateOptionLabels();
            CaptureController.get().syncThreeFingerGesture(this);
        });
        actionRow.addView(btnSave, saveLp);
        root.addView(actionRow, rowLp);

        dialog.show();
    }

    private void syncAllSwitchesFromPrefs() {
        setSwitchChecked(R.id.sw_hover, Prefs.isHoverButtonEnabled(this));
        refreshHoverPositionLabel();
        setSwitchChecked(R.id.sw_sys_audio, Prefs.isRecordSysAudio(this));
        setSwitchChecked(R.id.sw_mic, Prefs.isRecordMic(this));
        setSwitchChecked(R.id.sw_touches, Prefs.isShowTouches(this));
        setSwitchChecked(R.id.sw_hide_bars, Prefs.isHideSystemBars(this));
        setSwitchChecked(R.id.sw_screen_off, Prefs.isStopOnScreenOff(this));
        setSwitchChecked(R.id.sw_pre_dialog, Prefs.isPreRecordDialogEnabled(this));
        setSwitchChecked(R.id.sw_sound, Prefs.isShutterSoundEnabled(this));
        setSwitchChecked(R.id.sw_floating_preview, Prefs.isFloatingPreviewEnabled(this));
    }

    private void setSwitchChecked(int id, boolean checked) {
        MaterialSwitch sw = findViewById(id);
        if (sw != null) sw.setChecked(checked);
    }

    private void refreshHoverPositionLabel() {
        TextView tv = findViewById(R.id.val_hover_position);
        if (tv == null) return;
        int pos = Prefs.getHoverPosition(this);
        int resId = (pos == Prefs.HOVER_POS_LEFT) ? R.string.hover_pos_left
                : (pos == Prefs.HOVER_POS_TOP) ? R.string.hover_pos_top
                : R.string.hover_pos_right;
        tv.setText(resId);
    }

    private void showHoverPositionPicker() {
        String[] labels = {
                getString(R.string.hover_pos_right),
                getString(R.string.hover_pos_left),
                getString(R.string.hover_pos_top)
        };
        int cur = Prefs.getHoverPosition(this);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.hover_pos_title)
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    Prefs.setHoverPosition(this, which);
                    refreshHoverPositionLabel();
                    HoverButtonManager.refreshDock(this);
                    d.dismiss();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private interface BoolConsumer { void accept(boolean v); }

    private void bindSwitch(int id, boolean initial, BoolConsumer onChanged) {
        MaterialSwitch sw = findViewById(id);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((b, c) -> onChanged.accept(c));
    }

    private boolean checkReady() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, R.string.toast_start_shizuku_first, Toast.LENGTH_SHORT).show();
            return false;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1001);
            return false;
        }
        return true;
    }

    private void updateOptionLabels() {
        int w = Prefs.getRecordMaxWidth(this);
        int mbps = Prefs.getRecordBitrateMbps(this);
        String resLabel = w >= 1200 ? "2K" : (w >= 900 ? "1080p" : (w >= 600 ? "720p" : "480p"));
        resValue.setText(resLabel + " · " + mbps + " Mbps");
        codecValue.setText(getString(Prefs.isUseHevc(this) ? R.string.val_codec_hevc : R.string.val_codec_avc));
        fpsValue.setText(Prefs.getRecordFps(this) + " FPS");
        formatValue.setText(getString(Prefs.isJpegFormat(this) ? R.string.val_fmt_jpg : R.string.val_fmt_png));
        previewSideValue.setText(getString(Prefs.isPreviewOnRight(this) ? R.string.val_side_right : R.string.val_side_left));

        String[] gTypes = {
                getString(R.string.g_off),
                getString(R.string.g_3f_down),
                getString(R.string.g_3f_right),
                getString(R.string.g_3f_left),
                getString(R.string.g_3f_up),
                getString(R.string.g_3f_hold),
                getString(R.string.g_4f_down),
                getString(R.string.g_custom_drawn) + " (" + Prefs.getCustomGestureFingers(this) + ")"
        };
        int gt = Math.max(0, Math.min(gTypes.length - 1, Prefs.getGestureType(this)));
        gestureTypeValue.setText(gTypes[gt]);

        String[] gLabels = {
                getString(R.string.val_off),
                getString(R.string.card_shot_title),
                getString(R.string.card_partial_title),
                getString(R.string.card_record_title),
                getString(R.string.card_area_record_title),
                getString(R.string.card_scroll_title)
        };
        int ga = Math.max(0, Math.min(gLabels.length - 1, Prefs.getThreeFingerAction(this)));
        gestureValue.setText(gLabels[ga]);

        int gt2 = Math.max(0, Math.min(gTypes.length - 1, Prefs.getGesture2Type(this)));
        int ga2 = Math.max(0, Math.min(gLabels.length - 1, Prefs.getGesture2Action(this)));
        if (gesture2TypeValue != null) gesture2TypeValue.setText(gTypes[gt2]);
        if (gesture2ActionValue != null) gesture2ActionValue.setText(gLabels[ga2]);

        saveFolderValue.setText(Prefs.getImageRelativePath(this));
        if (languageValue != null) {
            LocaleListCompat loc = AppCompatDelegate.getApplicationLocales();
            languageValue.setText(loc.isEmpty() ? getString(R.string.lang_system) : loc.get(0).getDisplayLanguage(loc.get(0)));
        }

        subShotCard.setText(getString(R.string.card_shot_sub));
        String audioTxt = Prefs.isRecordSysAudio(this)
                ? getString(Prefs.isRecordMic(this) ? R.string.audio_both : R.string.audio_sys)
                : getString(Prefs.isRecordMic(this) ? R.string.audio_mic : R.string.audio_none);
        subRecordCard.setText(audioTxt + " · " + resLabel);
        if (txtQuickGestureTitle != null) {
            txtQuickGestureTitle.setText(ga > 0
                    ? getString(R.string.quick_gesture_title) + " · " + gLabels[ga]
                    : getString(R.string.quick_gesture_title));
        }
        valQuickGestureSummary.setText((gt > 0 && ga > 0) ? gTypes[gt] : getString(R.string.val_off_tap));

        if (txtQuickGesture2Title != null) {
            txtQuickGesture2Title.setText(ga2 > 0
                    ? getString(R.string.set_gesture2_type) + " · " + gLabels[ga2]
                    : getString(R.string.set_gesture2_type));
        }
        if (valQuickGesture2Summary != null) {
            valQuickGesture2Summary.setText((gt2 > 0 && ga2 > 0) ? gTypes[gt2] : getString(R.string.val_off_tap));
        }
    }

    private void refreshMedia() {
        mediaLoader.execute(() -> {
            List<MediaItem> found = new ArrayList<>();
            ContentResolver cr = getContentResolver();
            queryStore(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, found);
            queryStore(cr, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, found);
            Collections.sort(found, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));
            if (found.size() > 3000) found = new ArrayList<>(found.subList(0, 3000));

            final List<MediaItem> list = found;
            mainHandler.post(() -> {
                allMedia.clear();
                allMedia.addAll(list);
                applyGalleryFilter();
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

    /** Android 9 can only save captures with this permission. */
    static boolean needsWritePermission(android.content.Context ctx) {
        return Build.VERSION.SDK_INT <= 28
                && ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    static String[] storagePermissions() {
        return Build.VERSION.SDK_INT <= 28
                ? new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private boolean askedForStorage = false;

    private void requestMediaPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            boolean imgOk = checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            boolean vidOk = checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
            if (!imgOk || !vidOk) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO
                }, 2050);
            }
        } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                || needsWritePermission(this)) {
            requestPermissions(storagePermissions(), 2050);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (needsWritePermission(this) && !askedForStorage) {
            askedForStorage = true;
            requestPermissions(storagePermissions(), 2050);
        }
        updateStatus();
        updateOptionLabels();
        CaptureController.get().prewarm(this);
        CaptureController.get().setOnMediaChangedListener(this::refreshMedia);
        try {
            getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
            getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
        } catch (Throwable ignored) {}
        refreshMedia();
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && CaptureController.consumeXiaomiBindFailure()) {
                showHyperOsHelpDialog();
            }
        }, 4000);
    }

    private void showHyperOsHelpDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.hyperos_help_title)
                .setMessage(HyperOsHelp.full(this))
                .setPositiveButton(R.string.btn_dev_options, (d, w) -> HyperOsHelp.openDeveloperOptions(this))
                .setNegativeButton(R.string.btn_got_it, null)
                .show();
    }

    @Override
    protected void onPause() {
        CaptureController.get().setOnMediaChangedListener(null);
        try { getContentResolver().unregisterContentObserver(mediaObserver); } catch (Throwable ignored) {}
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mediaLoader.shutdownNow();
        Shizuku.removeRequestPermissionResultListener(this);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionResult(int requestCode, int grantResult) {
        updateStatus();
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            CaptureController.get().prewarm(this);
        }
    }

    private void updateStatus() {
        boolean binderOk = Shizuku.pingBinder();
        boolean permOk = binderOk && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        boolean overlayOk = OverlayHelper.canDrawOverlays(this);
        boolean audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean allOk = permOk && overlayOk && audioOk;

        dotHero.setBackgroundResource(allOk ? R.drawable.dot_green : R.drawable.dot_red);
        if (allOk) {
            txtHeroTitle.setText(R.string.status_ready);
            txtHeroSub.setVisibility(View.GONE);
            btnHeroAction.setText(R.string.btn_permissions);
        } else if (!binderOk) {
            txtHeroTitle.setText(R.string.status_shizuku_off);
            txtHeroSub.setVisibility(View.GONE);
            btnHeroAction.setText(R.string.btn_fix);
        } else {
            txtHeroTitle.setText(R.string.status_missing_perms);
            txtHeroSub.setVisibility(View.GONE);
            btnHeroAction.setText(R.string.btn_grant);
        }

        recordActionLabel.setText(CaptureController.get().isRecording() ? R.string.card_record_stop : R.string.card_record_title);
        if (swHover != null) swHover.setChecked(Prefs.isHoverButtonEnabled(this));
        if (swSysAudio != null) swSysAudio.setChecked(Prefs.isRecordSysAudio(this));
        if (swMic != null) swMic.setChecked(Prefs.isRecordMic(this));
    }

    private final class GalleryGridAdapter extends BaseAdapter {
        @Override public int getCount() { return filteredMedia.size(); }
        @Override public Object getItem(int pos) { return filteredMedia.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            FrameLayout cell;
            ImageView iv;
            TextView badge;
            TextView checkBadge;
            int cellSize = (getResources().getDisplayMetrics().widthPixels - dp(28)) / 3;

            if (convertView == null) {
                cell = new FrameLayout(MainActivity.this);
                cell.setLayoutParams(new GridView.LayoutParams(cellSize, cellSize));
                cell.setBackgroundColor(0xFF1A1D24);
                cell.setClipToOutline(true);
                cell.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(10));
                    }
                });

                iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cell.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                badge = new TextView(MainActivity.this);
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

                checkBadge = new TextView(MainActivity.this);
                checkBadge.setTextColor(Color.WHITE);
                checkBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                checkBadge.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(dp(24), dp(24));
                cLp.gravity = Gravity.TOP | Gravity.END;
                cLp.setMargins(0, dp(6), dp(6), 0);
                cell.addView(checkBadge, cLp);

                cell.setTag(new Object[]{iv, badge, checkBadge});
            } else {
                cell = (FrameLayout) convertView;
                Object[] holder = (Object[]) cell.getTag();
                iv = (ImageView) holder[0];
                badge = (TextView) holder[1];
                checkBadge = (TextView) holder[2];
            }

            MediaItem it = filteredMedia.get(position);
            if (selectionMode) {
                boolean sel = selectedUris.contains(it.uri);
                checkBadge.setVisibility(View.VISIBLE);
                checkBadge.setText(sel ? "✓" : "");
                GradientDrawable cBg = new GradientDrawable();
                cBg.setShape(GradientDrawable.OVAL);
                cBg.setColor(sel ? 0xFF1A8CFF : 0x88000000);
                cBg.setStroke(dp(1), Color.WHITE);
                checkBadge.setBackground(cBg);
                iv.setAlpha(sel ? 0.65f : 1f);
            } else {
                checkBadge.setVisibility(View.GONE);
                iv.setAlpha(1f);
            }
            iv.setTag(it.uri);
            if (it.thumb != null) {
                iv.setImageBitmap(it.thumb);
            } else {
                iv.setImageBitmap(null);
                mediaLoader.execute(() -> {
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
                        mainHandler.post(() -> {
                            if (it.uri.equals(iv.getTag())) iv.setImageBitmap(bmp);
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
