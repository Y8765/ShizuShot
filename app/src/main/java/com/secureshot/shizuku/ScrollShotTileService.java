package com.secureshot.shizuku;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class ScrollShotTileService extends TileService {

    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t != null) {
            boolean active = CaptureController.get().isScrollCapturing();
            t.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.setLabel(getString(R.string.shortcut_scroll_shot));
            t.updateTile();
        }
        CaptureController.get().prewarm(this);
    }

    @Override
    public void onClick() {
        if (CaptureController.get().isScrollCapturing()) {
            CaptureController.get().stopScrollScreenshot();
            return;
        }
        Intent i = new Intent(this, QuickScrollShotActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(QuickScrollShotActivity.EXTRA_DELAY_MS, Math.max(420L, (long) Prefs.getDelayMs(this)));
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 105, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(i);
        }
    }
}
