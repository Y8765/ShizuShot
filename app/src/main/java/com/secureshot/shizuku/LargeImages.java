package com.secureshot.shizuku;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.InputStream;
import java.util.concurrent.Callable;

/** Loads pictures that can be far taller than a screen without running into memory or drawing limits. */
final class LargeImages {
    /** About 80 MB. Android refuses to draw a single bitmap above roughly 100 MB. */
    static final int SCREEN_PIXELS = 20_000_000;

    private static final long MAX_DRAW_BYTES = 100L * 1024 * 1024;

    private LargeImages() {}

    /**
     * For looking at a picture. Long screenshots keep every pixel, so their text stays sharp, and give up
     * color depth instead: 16 bits per pixel need half the memory.
     */
    static Bitmap decodeForViewing(Callable<InputStream> source) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream is = source.call()) {
            BitmapFactory.decodeStream(is, null, o);
        }
        long pixels = (long) o.outWidth * o.outHeight;
        if (pixels > SCREEN_PIXELS && pixels * 2L <= MAX_DRAW_BYTES) {
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream is = source.call()) {
                Bitmap sharp = BitmapFactory.decodeStream(is, null, o);
                if (sharp != null && sharp.getByteCount() > MAX_DRAW_BYTES) {
                    // A file with an alpha channel is decoded with 32 bits whatever we ask for
                    Bitmap smaller = sharp.copy(Bitmap.Config.RGB_565, false);
                    sharp.recycle();
                    sharp = smaller;
                }
                if (sharp != null) return sharp;
            } catch (OutOfMemoryError notEnoughMemory) {
                // Show it with fewer pixels instead
            }
        }
        return decode(source, SCREEN_PIXELS, null);
    }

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
