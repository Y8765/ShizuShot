package com.secureshot.shizuku;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.InputStream;
import java.util.concurrent.Callable;

/** Loads pictures that can be far taller than a screen without running into memory or drawing limits. */
final class LargeImages {
    /** About 80 MB. Android refuses to draw a single bitmap above roughly 100 MB. */
    static final int SCREEN_PIXELS = 20_000_000;

    private LargeImages() {}

    /** @param fullSize receives the real width and height, may be null */
    static Bitmap decode(Callable<InputStream> source, int maxPixels, int[] fullSize) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream is = source.call()) {
            BitmapFactory.decodeStream(is, null, o);
        }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        if (fullSize != null) {
            fullSize[0] = o.outWidth;
            fullSize[1] = o.outHeight;
        }
        int sample = 1;
        while ((long) (o.outWidth / sample) * (o.outHeight / sample) > maxPixels) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        o.inMutable = true;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream is = source.call()) {
            return BitmapFactory.decodeStream(is, null, o);
        }
    }
}
