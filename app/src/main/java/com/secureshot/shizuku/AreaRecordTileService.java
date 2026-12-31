package com.secureshot.shizuku;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class AreaRecordTileService extends TileService {

    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t != null) {
            boolean rec = CaptureController.get().isRecording();
            t.setState(rec ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.setLabel(getString(rec ? R.string.card_record_stop : R.string.shortcut_area_record));
            t.updateTile();
        }
        CaptureController.get().prewarm(this);
    }

    @Override
    public void onClick() {
        if (CaptureController.get().isRecording()) {
            CaptureForegroundService.requestStopRecording(this);
            Tile t = getQsTile();
            if (t != null) {
                t.setState(Tile.STATE_INACTIVE);
                t.setLabel(getString(R.string.shortcut_area_record));
                t.updateTile();
            }
            return;
        }
        Intent i = new Intent(this, QuickAreaRecordActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(QuickAreaRecordActivity.EXTRA_DELAY_MS, Math.max(420L, (long) Prefs.getDelayMs(this)));
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 104, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(i);
        }
    }
}
