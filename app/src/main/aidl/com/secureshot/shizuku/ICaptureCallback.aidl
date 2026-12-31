package com.secureshot.shizuku;

import android.graphics.Bitmap;

oneway interface ICaptureCallback {
    void onCaptured();
    void onThumbnail(in Bitmap thumb);
}
