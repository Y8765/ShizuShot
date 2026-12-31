package com.secureshot.shizuku;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class PartialShotTileService extends TileService {

    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t != null) {
            t.setState(Tile.STATE_INACTIVE);
            t.setLabel(getString(R.string.shortcut_partial));
            t.updateTile();
        }
        CaptureController.get().prewarm(this);
    }

    @Override
    public void onClick() {
        Intent i = new Intent(this, QuickPartialActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(QuickPartialActivity.EXTRA_DELAY_MS, Math.max(420L, (long) Prefs.getDelayMs(this)));
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 103, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(i);
        }
    }
}
