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
 * - Performs pixel-accurate vertical overlap matching (see ScrollMatcher)
 * - Stitches full-resolution strips cleanly up to 20 pages / 32,000px without OOM
 */
public final class ScrollShotEngine {
    private static final String TAG = "ScrollShotEngine";
    private static final int MAX_PAGES = 35;
    private static final int MAX_TOTAL_HEIGHT = 40000;
    public static volatile String lastDebugSummary = "";

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);

    public void requestStop() {
        stopRequested.set(true);
    }

    public boolean isStopRequested() {
        return stopRequested.get();
    }

    public interface ProgressListener {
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

            int swipeX = frameW / 2;
            // Proven 24% gentle drag over 700ms: zero 120Hz fling overshoot + guaranteed overlap with FAB margin
            int swipeStartY = (int) (frameH * 0.62f);
            int swipeEndY = (int) (frameH * 0.38f);
            int pages = 1;
            int identicalRetries = 0;
            int expectedShift = swipeStartY - swipeEndY;
            byte[] prevLuma = sampleLuma(frame0);
            int fullShift = expectedShift * 9 / 10; // what a swipe moves while there is more content
            boolean endLikely = false;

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

                byte[] curLuma = sampleLuma(curFrame);

                // On first transition (Frame 0 -> Frame 1), detect fixed top bar & bottom bar
                // Reserve an extra 14% FAB margin above bottomFixed so floating buttons (like WhatsApp
                // Meta AI / New Chat FABs) never repeat in middle strips, only once in the final footer.
                if (strips.isEmpty()) {
                    if (ScrollMatcher.identical(prevLuma, curLuma, frameH / 10, frameH * 8 / 10)) {
                        curFrame.recycle();
                        if (identicalRetries++ < 1) continue;
                        stopReason = "nothing_scrolled";
                        break;
                    }
                    topFixed = detectTopFixedHeight(prevLuma, curLuma, frameH);
                    int rawBottom = detectBottomFixedHeight(prevLuma, curLuma, frameH, topFixed);
                    int fabSafeBottom = Math.min((int) (frameH * 0.32f), rawBottom + (int) (frameH * 0.14f));
                    bottomFixed = Math.max(rawBottom, fabSafeBottom);
                    // Stacked floating buttons can reach higher than that margin, so look for them
                    int firstShift = ScrollMatcher.findShift(prevLuma, curLuma, topFixed, frameH - bottomFixed, expectedShift);
                    if (firstShift > 0) {
                        int floating = ScrollMatcher.floatingTop(prevLuma, curLuma, topFixed, frameH - rawBottom,
                                firstShift, topFixed + expectedShift + frameH / 12);
                        bottomFixed = Math.max(bottomFixed, frameH - floating);
                    }
                    int contentBottom = Math.max(topFixed + 200, frameH - bottomFixed);
                    // Save header + first page's scrollable content (above any floating FAB)
                    Bitmap firstStrip = Bitmap.createBitmap(prevFrame, 0, 0, frameW, contentBottom);
                    strips.add(firstStrip);
                    totalHeight += firstStrip.getHeight();
                }

                int contentTop = topFixed;
                int contentBottom = Math.max(contentTop + 200, frameH - bottomFixed);

                // Check if screen barely moved (reached end of scrollable content)
                int shift = ScrollMatcher.findShift(prevLuma, curLuma, contentTop, contentBottom, expectedShift);
                if (shift >= 0 && shift < fullShift * 7 / 10) {
                    // Near the end the page moves less, and Android stretches it and lets it spring back.
                    // Look again once it has come to rest, or the bounce would count as new content.
                    sleepQuiet(450);
                    Bitmap settled = captureFrame(svc, workDir, pages, crop, listener);
                    if (settled != null && settled.getWidth() == frameW && settled.getHeight() == frameH) {
                        curFrame.recycle();
                        curFrame = settled;
                        curLuma = sampleLuma(curFrame);
                        shift = ScrollMatcher.findShift(prevLuma, curLuma, contentTop, contentBottom, expectedShift);
                    } else if (settled != null) {
                        settled.recycle();
                    }
                }
                if (shift == 0) {
                    if (identicalRetries < 1 && !endLikely) {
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
                endLikely = shift >= 0 && shift < fullShift * 7 / 10;
                fullShift = Math.max(fullShift, shift);
                if (shift < 0) {
                    stopReason = "no_overlap_found";
                    footerBmp = extractFooter(prevFrame, contentBottom, frameH);
                    curFrame.recycle();
                    break;
                }

                int newRowsStart = contentBottom - shift;
                int newRows = shift;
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

                prevFrame.recycle();
                prevFrame = curFrame;
                prevLuma = curLuma;
            }
            if (stopRequested.get()) stopReason = "user_stop";
            lastDebugSummary = "pages=" + pages + ", reason=" + stopReason
                    + ", top=" + topFixed + ", bot=" + bottomFixed + ", h=" + totalHeight;
            Log.i(TAG, "Scroll capture finished: " + lastDebugSummary);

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

    private static byte[] sampleLuma(Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int[] row = new int[w];
        byte[] luma = new byte[h * ScrollMatcher.COLS];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            ScrollMatcher.sampleRow(row, luma, y);
        }
        return luma;
    }

    private static int detectTopFixedHeight(byte[] a, byte[] b, int h) {
        int maxTop = (int) (h * 0.22f);
        int fixed = 0;
        while (fixed < maxTop && ScrollMatcher.rowSame(a, b, fixed)) fixed++;
        return fixed;
    }

    private static int detectBottomFixedHeight(byte[] a, byte[] b, int h, int topFixed) {
        // Always reserve at least 4.5% bottom margin so gesture nav pill never pollutes stitching
        int fixed = (int) (h * 0.045f);
        int maxBottom = (int) (h * 0.22f);
        while (fixed < maxBottom && h - 1 - fixed > topFixed + 160
                && ScrollMatcher.rowSame(a, b, h - 1 - fixed)) fixed++;
        return fixed;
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
