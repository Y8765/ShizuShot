package com.secureshot.shizuku;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * High-quality FLAG_SECURE-bypassing Scrolling Screenshot Engine:
 * - Captures full-resolution frames via Shizuku (ISecureCaptureService.captureToFd)
 * - Injects smooth vertical swipes via Shizuku (injectScrollSwipe)
 * - Automatically detects static top header & bottom footer by comparing Frame 0 vs Frame 1
 * - Performs fast pixel-accurate vertical overlap matching (sampled SAD)
 * - Stitches full-resolution strips cleanly up to 20 pages / 32,000px without OOM
 */
public final class ScrollShotEngine {
    private static final String TAG = "ScrollShotEngine";
    private static final int MAX_PAGES = 35;
    private static final int MAX_TOTAL_HEIGHT = 40000;
    private static final int SAMPLE_COLS = 40;
    private static final int TEMPLATE_HEIGHT = 140;
    public static volatile String lastDebugSummary = "";

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);

    public void requestStop() {
        stopRequested.set(true);
    }

    public boolean isStopRequested() {
        return stopRequested.get();
    }

    public interface ProgressListener {
        void onPageCaptured(int pageCount);
        void onBeforeFrameCapture();
        void onAfterFrameCapture();
    }

    /**
     * Runs the full scroll-capture-stitch pipeline on a background thread.
     * Returns the path to the final stitched PNG/JPG file in cache, or null on failure.
     */
    public File captureAndStitch(Context appCtx, ISecureCaptureService svc,
                                 boolean asJpeg, int[] crop, ProgressListener listener) {
        File workDir = new File(appCtx.getCacheDir(), "scrollshot_" + System.currentTimeMillis());
        if (!workDir.mkdirs() && !workDir.exists()) return null;

        List<Bitmap> strips = new ArrayList<>();
        Bitmap prevFrame = null;
        Bitmap footerBmp = null;
        int totalHeight = 0;
        int frameW = 0;
        int frameH = 0;
        int topFixed = 0;
        int bottomFixed = 0;

        String stopReason = "max_pages";
        try {
            // Capture Frame 0
            Bitmap frame0 = captureFrame(svc, workDir, 0, crop, listener);
            if (frame0 == null) {
                lastDebugSummary = "frame0=null";
                return null;
            }
            frameW = frame0.getWidth();
            frameH = frame0.getHeight();
            prevFrame = frame0;
            if (listener != null) listener.onPageCaptured(1);

            int swipeX = frameW / 2;
            // Proven 24% gentle drag over 700ms: zero 120Hz fling overshoot + guaranteed overlap with FAB margin
            int swipeStartY = (int) (frameH * 0.62f);
            int swipeEndY = (int) (frameH * 0.38f);
            int pages = 1;
            int identicalRetries = 0;

            while (pages < MAX_PAGES && !stopRequested.get()) {
                // Inject controlled upward drag to scroll cleanly without fling
                boolean swiped = svc.injectScrollSwipe(swipeX, swipeStartY, swipeEndY, 700);
                if (!swiped) {
                    stopReason = "swipe_failed";
                    Log.w(TAG, "injectScrollSwipe returned false at page " + pages);
                    break;
                }

                // Wait for UI repaint to settle
                sleepQuiet(280);
                if (stopRequested.get()) {
                    stopReason = "user_stop";
                    break;
                }

                Bitmap curFrame = captureFrame(svc, workDir, pages, crop, listener);
                if (curFrame == null || curFrame.getWidth() != frameW || curFrame.getHeight() != frameH) {
                    stopReason = "frame_null_or_resized";
                    if (curFrame != null) curFrame.recycle();
                    break;
                }

                // On first transition (Frame 0 -> Frame 1), detect fixed top bar & bottom bar
                // Reserve an extra 14% FAB margin above bottomFixed so floating buttons (like WhatsApp
                // Meta AI / New Chat FABs) never repeat in middle strips, only once in the final footer.
                if (pages == 1) {
                    topFixed = detectTopFixedHeight(prevFrame, curFrame);
                    int rawBottom = detectBottomFixedHeight(prevFrame, curFrame, topFixed);
                    int fabSafeBottom = Math.min((int) (frameH * 0.32f), rawBottom + (int) (frameH * 0.14f));
                    bottomFixed = Math.max(rawBottom, fabSafeBottom);
                    int contentBottom = Math.max(topFixed + 200, frameH - bottomFixed);
                    // Save header + first page's scrollable content (above any floating FAB)
                    Bitmap firstStrip = Bitmap.createBitmap(prevFrame, 0, 0, frameW, contentBottom);
                    strips.add(firstStrip);
                    totalHeight += firstStrip.getHeight();
                }

                int contentTop = topFixed;
                int contentBottom = Math.max(contentTop + 200, frameH - bottomFixed);

                // Check if screen barely moved (reached end of scrollable content)
                if (framesIdenticalInRegion(prevFrame, curFrame, contentTop, contentBottom)) {
                    if (identicalRetries < 1) {
                        identicalRetries++;
                        curFrame.recycle();
                        continue;
                    }
                    stopReason = "end_of_scroll_identical";
                    footerBmp = extractFooter(curFrame, contentBottom, frameH);
                    curFrame.recycle();
                    break;
                }
                identicalRetries = 0;

                int newRowsStart = findStitchOffset(prevFrame, curFrame, contentTop, contentBottom);
                if (newRowsStart < 0) {
                    stopReason = "no_overlap_found";
                    footerBmp = extractFooter(prevFrame, contentBottom, frameH);
                    curFrame.recycle();
                    break;
                }

                int newRows = contentBottom - newRowsStart;
                if (newRows < 24) {
                    stopReason = "end_of_scroll_small_shift";
                    footerBmp = extractFooter(curFrame, contentBottom, frameH);
                    curFrame.recycle();
                    break;
                }

                if (totalHeight + newRows + bottomFixed > MAX_TOTAL_HEIGHT) {
                    stopReason = "max_height";
                    newRows = Math.max(0, MAX_TOTAL_HEIGHT - totalHeight - bottomFixed);
                    if (newRows > 0) {
                        strips.add(Bitmap.createBitmap(curFrame, 0, newRowsStart, frameW, newRows));
                        totalHeight += newRows;
                    }
                    footerBmp = extractFooter(curFrame, contentBottom, frameH);
                    curFrame.recycle();
                    break;
                }

                Bitmap strip = Bitmap.createBitmap(curFrame, 0, newRowsStart, frameW, newRows);
                strips.add(strip);
                totalHeight += strip.getHeight();
                pages++;
                if (listener != null) listener.onPageCaptured(pages);

                prevFrame.recycle();
                prevFrame = curFrame;
            }
            if (stopRequested.get()) stopReason = "user_stop";
            lastDebugSummary = "pages=" + pages + ", reason=" + stopReason
                    + ", top=" + topFixed + ", bot=" + bottomFixed + ", h=" + totalHeight;

            // If only 1 page was captured (user stopped immediately or non-scrollable screen)
            if (strips.isEmpty() && prevFrame != null) {
                strips.add(prevFrame);
                totalHeight = prevFrame.getHeight();
                prevFrame = null;
            } else if (footerBmp == null && prevFrame != null && bottomFixed > 0) {
                int contentBottom = Math.max(topFixed + 100, frameH - bottomFixed);
                footerBmp = extractFooter(prevFrame, contentBottom, frameH);
            }

            if (footerBmp != null) {
                strips.add(footerBmp);
                totalHeight += footerBmp.getHeight();
                footerBmp = null;
            }

            if (strips.isEmpty() || totalHeight <= 0 || frameW <= 0) return null;

            // Allocate final stitched bitmap (use RGB_565 only for gigantic >18,000px captures to prevent OOM)
            Bitmap.Config cfg = (totalHeight > 18000) ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            Bitmap stitched = null;
            try {
                stitched = Bitmap.createBitmap(frameW, totalHeight, cfg);
            } catch (OutOfMemoryError oom) {
                Log.w(TAG, "OOM with " + cfg + ", retrying with RGB_565");
                stitched = Bitmap.createBitmap(frameW, totalHeight, Bitmap.Config.RGB_565);
            }

            Canvas canvas = new Canvas(stitched);
            int y = 0;
            for (Bitmap s : strips) {
                canvas.drawBitmap(s, new Rect(0, 0, s.getWidth(), s.getHeight()),
                        new Rect(0, y, frameW, y + s.getHeight()), null);
                y += s.getHeight();
            }

            File outFile = new File(appCtx.getCacheDir(),
                    "scroll_out_" + System.currentTimeMillis() + (asJpeg ? ".jpg" : ".png"));
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                if (asJpeg) {
                    stitched.compress(Bitmap.CompressFormat.JPEG, 95, fos);
                } else {
                    stitched.compress(Bitmap.CompressFormat.PNG, 100, fos);
                }
                fos.flush();
            }
            stitched.recycle();
            return outFile;
        } catch (Throwable t) {
            Log.e(TAG, "captureAndStitch failed", t);
            return null;
        } finally {
            if (prevFrame != null && !prevFrame.isRecycled()) prevFrame.recycle();
            if (footerBmp != null && !footerBmp.isRecycled()) footerBmp.recycle();
            for (Bitmap s : strips) {
                if (s != null && !s.isRecycled()) s.recycle();
            }
            deleteRecursive(workDir);
        }
    }

    private static Bitmap captureFrame(ISecureCaptureService svc, File dir, int idx,
                                       int[] crop, ProgressListener listener) {
        File tmp = new File(dir, "f_" + idx + ".png");
        try {
            if (listener != null) listener.onBeforeFrameCapture();
            // Give WindowManager + SurfaceFlinger 140ms to commit hiding the floating stop pill
            sleepQuiet(140);
            String res;
            try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(
                    tmp, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE)) {
                res = svc.captureToFd(pfd, false, crop[0], crop[1], crop[2], crop[3]);
            }
            if (listener != null) listener.onAfterFrameCapture();
            if (res == null || !res.startsWith("OK:")) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(tmp.getAbsolutePath(), opts);
        } catch (Throwable t) {
            if (listener != null) listener.onAfterFrameCapture();
            Log.e(TAG, "captureFrame " + idx + " failed", t);
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static Bitmap extractFooter(Bitmap frame, int contentBottom, int frameH) {
        int footerH = frameH - contentBottom;
        if (footerH <= 0) return null;
        return Bitmap.createBitmap(frame, 0, contentBottom, frame.getWidth(), footerH);
    }

    private static int detectTopFixedHeight(Bitmap a, Bitmap b) {
        int w = a.getWidth();
        int maxTop = (int) (a.getHeight() * 0.22f);
        int fixed = 0;
        for (int y = 0; y < maxTop; y += 2) {
            if (rowDiff(a, y, b, y, w) <= 6) {
                fixed = y + 2;
            } else {
                break;
            }
        }
        return Math.min(fixed, maxTop);
    }

    private static int detectBottomFixedHeight(Bitmap a, Bitmap b, int topFixed) {
        int w = a.getWidth();
        int h = a.getHeight();
        // Always reserve at least 4.5% bottom margin so gesture nav pill never pollutes stitching
        int minNav = (int) (h * 0.045f);
        int maxBottom = (int) (h * 0.22f);
        int fixed = minNav;
        for (int offset = minNav; offset < maxBottom; offset += 2) {
            int y = h - 1 - offset;
            if (y <= topFixed + 160) break;
            if (rowDiff(a, y, b, y, w) <= 6) {
                fixed = offset + 2;
            } else {
                break;
            }
        }
        return Math.min(fixed, maxBottom);
    }

    private static boolean framesIdenticalInRegion(Bitmap a, Bitmap b, int top, int bottom) {
        int w = a.getWidth();
        int margin = (w * 5) / 100;
        int span = Math.max(1, w - 2 * margin);
        int rows = 48;
        int cols = 40;
        int hSpan = Math.max(1, (bottom - top) - 16);
        int changedPixels = 0;
        int totalPixels = 0;
        long totalDiff = 0;
        for (int r = 0; r < rows; r++) {
            int y = top + 8 + (r * hSpan) / Math.max(1, rows - 1);
            if (y >= bottom - 4) break;
            for (int c = 0; c < cols; c++) {
                int x = margin + (c * span) / (cols - 1);
                int p1 = a.getPixel(x, y);
                int p2 = b.getPixel(x, y);
                int dr = Math.abs(((p1 >> 16) & 0xFF) - ((p2 >> 16) & 0xFF));
                int dg = Math.abs(((p1 >> 8) & 0xFF) - ((p2 >> 8) & 0xFF));
                int db = Math.abs((p1 & 0xFF) - (p2 & 0xFF));
                totalDiff += dr + dg + db;
                if (dr > 18 || dg > 18 || db > 18) {
                    changedPixels++;
                }
                totalPixels++;
            }
        }
        if (totalPixels == 0) return true;
        // Consider identical only when <0.8% of sampled pixels changed AND avg channel diff <= 3
        return (changedPixels * 1000 < totalPixels * 8) && (totalDiff / (totalPixels * 3L)) <= 3;
    }

    /**
     * Full-overlap shift alignment: compares 36 evenly spaced rows across the ENTIRE overlapping
     * region [contentTop + dy .. contentBottom] in prev against [contentTop .. contentBottom - dy]
     * in cur across 6%..94% width (bottom FABs are already excluded by contentBottom).
     */
    private static int findStitchOffset(Bitmap prev, Bitmap cur, int contentTop, int contentBottom) {
        int w = prev.getWidth();
        int contentH = contentBottom - contentTop;
        if (contentH < 200) return -1;

        final int cols = 36;
        int[] xs = new int[cols];
        int marginX = (w * 6) / 100;
        int spanX = Math.max(1, w - 2 * marginX);
        for (int c = 0; c < cols; c++) {
            xs[c] = marginX + (c * spanX) / (cols - 1);
        }

        int minDy = 36;
        int maxDy = (contentH * 72) / 100;
        if (maxDy <= minDy) return -1;

        // Coarse search (step 8px) across all plausible scroll shifts
        int bestDy = -1;
        long bestAvg = Long.MAX_VALUE;
        for (int dy = minDy; dy <= maxDy; dy += 8) {
            long avg = fullOverlapDiff(prev, cur, xs, contentTop, contentBottom, dy);
            if (avg < bestAvg) {
                bestAvg = avg;
                bestDy = dy;
            }
        }
        if (bestDy < 0) return -1;

        // Fine search (1px precision) around bestDy
        int refineStart = Math.max(minDy, bestDy - 10);
        int refineEnd = Math.min(maxDy, bestDy + 10);
        for (int dy = refineStart; dy <= refineEnd; dy++) {
            long avg = fullOverlapDiff(prev, cur, xs, contentTop, contentBottom, dy);
            if (avg < bestAvg) {
                bestAvg = avg;
                bestDy = dy;
            }
        }

        if (bestAvg > 40) {
            Log.w(TAG, "Low full-overlap match confidence: bestAvg=" + bestAvg + " bestDy=" + bestDy);
            return -1;
        }

        int newContentStart = contentBottom - bestDy;
        if (newContentStart >= contentBottom) return contentBottom;
        return Math.max(contentTop, newContentStart);
    }

    private static long fullOverlapDiff(Bitmap prev, Bitmap cur, int[] xs,
                                        int contentTop, int contentBottom, int dy) {
        int ovH = (contentBottom - contentTop) - dy;
        if (ovH < 80) return Long.MAX_VALUE;
        final int samples = 36;
        long sum = 0;
        int cols = xs.length;
        for (int i = 0; i < samples; i++) {
            int relY = (i * (ovH - 1)) / (samples - 1);
            int py = contentTop + dy + relY;
            int cy = contentTop + relY;
            for (int c = 0; c < cols; c++) {
                int x = xs[c];
                int p1 = prev.getPixel(x, py);
                int p2 = cur.getPixel(x, cy);
                sum += Math.abs(((p1 >> 16) & 0xFF) - ((p2 >> 16) & 0xFF))
                        + Math.abs(((p1 >> 8) & 0xFF) - ((p2 >> 8) & 0xFF))
                        + Math.abs((p1 & 0xFF) - (p2 & 0xFF));
            }
        }
        return sum / (samples * cols * 3L);
    }

    private static int rowDiff(Bitmap a, int ya, Bitmap b, int yb, int w) {
        int margin = (w * 5) / 100;
        int span = Math.max(1, w - 2 * margin);
        int sum = 0;
        for (int i = 0; i < SAMPLE_COLS; i++) {
            int x = margin + (i * span) / (SAMPLE_COLS - 1);
            int p1 = a.getPixel(x, ya);
            int p2 = b.getPixel(x, yb);
            sum += Math.abs(((p1 >> 16) & 0xFF) - ((p2 >> 16) & 0xFF))
                    + Math.abs(((p1 >> 8) & 0xFF) - ((p2 >> 8) & 0xFF))
                    + Math.abs((p1 & 0xFF) - (p2 & 0xFF));
        }
        return sum / (SAMPLE_COLS * 3);
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRecursive(k);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
