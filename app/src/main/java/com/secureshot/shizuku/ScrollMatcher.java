package com.secureshot.shizuku;

/** Compares two scrolled frames using a brightness grid of COLS samples per pixel row. */
final class ScrollMatcher {
    static final int COLS = 64;
    private static final int CHANGED = 14;

    private ScrollMatcher() {}

    static void sampleRow(int[] argb, byte[] luma, int y) {
        int margin = argb.length * 5 / 100;
        int span = argb.length - 1 - 2 * margin;
        for (int c = 0; c < COLS; c++) {
            int p = argb[margin + c * span / (COLS - 1)];
            int v = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >> 8;
            luma[y * COLS + c] = (byte) v;
        }
    }

    private static int diff(byte[] a, int i, byte[] b, int j) {
        return Math.abs((a[i] & 0xFF) - (b[j] & 0xFF));
    }

    static boolean rowSame(byte[] a, byte[] b, int y) {
        int changed = 0;
        for (int i = y * COLS; i < (y + 1) * COLS; i++) {
            if (diff(a, i, b, i) > CHANGED && ++changed > 1) return false;
        }
        return true;
    }

    /** True when fewer than 0.5% of the samples changed, so a cursor or spinner is not a scroll. */
    static boolean identical(byte[] a, byte[] b, int top, int bottom) {
        int changed = 0;
        for (int i = top * COLS; i < bottom * COLS; i++) {
            if (diff(a, i, b, i) > CHANGED) changed++;
        }
        return changed * 200L < (long) (bottom - top) * COLS;
    }

    /**
     * Finds how many pixels the content moved up between a and b, or -1 when nothing lines up.
     * Repeating rows can match at several shifts, so near-ties go to the one closest to expected.
     */
    static int findShift(byte[] a, byte[] b, int top, int bottom, int expected) {
        int height = bottom - top;
        int maxShift = height * 4 / 5;
        if (height < 200) return -1;
        float[] scores = new float[maxShift + 1];
        float best = Float.MAX_VALUE;
        for (int s = 1; s <= maxShift; s++) {
            long sum = 0;
            int rows = 0;
            for (int y = top; y + s < bottom; y += 3) {
                int i = (y + s) * COLS;
                int j = y * COLS;
                for (int c = 0; c < COLS; c++) sum += diff(a, i + c, b, j + c);
                rows++;
            }
            scores[s] = (float) sum / (rows * COLS);
            best = Math.min(best, scores[s]);
        }
        if (best > 20f) return -1;
        int chosen = -1;
        for (int s = 1; s <= maxShift; s++) {
            if (scores[s] <= best + 0.1f
                    && (chosen < 0 || Math.abs(s - expected) < Math.abs(chosen - expected))) chosen = s;
        }
        return chosen;
    }
}
