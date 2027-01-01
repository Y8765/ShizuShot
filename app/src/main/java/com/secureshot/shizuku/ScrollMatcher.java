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
     * Finds where floating buttons (chat, AI, back to top) begin. They stay in place while the content
     * under them moves, so a strip that includes them would repeat them on every page.
     * Returns bottom when there are none. Never goes above minTop.
     */
    static int floatingTop(byte[] a, byte[] b, int top, int bottom, int shift, int minTop) {
        final int run = 24;
        int first = Math.max(top + shift, minTop);
        int hits = 0;
        boolean[] recent = new boolean[run];
        for (int y = first; y < bottom; y++) {
            int fixed = 0;
            for (int c = 0; c < COLS; c++) {
                int i = y * COLS + c;
                // unchanged on screen although the scrolled content should have replaced it
                if (diff(a, i, b, i) <= 6 && diff(a, i, b, i - shift * COLS) > CHANGED) fixed++;
            }
            int slot = y % run;
            if (recent[slot]) hits--;
            recent[slot] = fixed >= 3;
            if (recent[slot]) hits++;
            if (hits >= run * 3 / 4) return Math.max(first, y - run - 12);
        }
        return bottom;
    }

    /**
     * Finds how many pixels the content moved up between a and b, or -1 when nothing lines up.
     * Returns 0 when the page did not move, even if something on it (video, typing dots) is animated.
     * Repeating rows can match at several shifts, so near-ties go to the one closest to expected.
     */
    static int findShift(byte[] a, byte[] b, int top, int bottom, int expected) {
        int height = bottom - top;
        int maxShift = height * 4 / 5;
        if (height < 200) return -1;
        float[] scores = new float[maxShift + 1];
        float best = Float.MAX_VALUE;
        for (int s = 0; s <= maxShift; s++) {
            long sum = 0;
            int rows = 0;
            for (int y = top; y + s < bottom; y += 3) {
                int i = (y + s) * COLS;
                int j = y * COLS;
                for (int c = 0; c < COLS; c++) sum += diff(a, i + c, b, j + c);
                rows++;
            }
            scores[s] = (float) sum / (rows * COLS);
            if (s > 0) best = Math.min(best, scores[s]);
        }
        if (scores[0] <= best + 0.05f) return 0;
        // A swipe normally moves the page by the same distance. A sharp dip there is the real alignment,
        // even when a floating video makes some other shift look cheaper overall.
        int lo = expected * 17 / 20;
        int hi = Math.min(maxShift - 9, expected * 23 / 20);
        // (Not needed when some shift fits almost perfectly, such as the short last scroll of a page.)
        if (best > 0.5f && hi - lo > 20) {
            int dip = lo;
            for (int s = lo; s <= hi; s++) if (scores[s] < scores[dip]) dip = s;
            float[] window = java.util.Arrays.copyOfRange(scores, lo, hi + 1);
            java.util.Arrays.sort(window);
            float beside = (scores[dip - 8] + scores[dip + 8]) / 2f;
            if (scores[dip] < 0.85f * beside && scores[dip] < 0.85f * window[window.length / 2]) return dip;
        }        // A page moves about as far as the finger did. Go beyond that (a fling) only for a near perfect
        // match: something moving in the middle of the screen makes large wrong shifts look attractive.
        int reach = Math.min(maxShift, expected * 23 / 20);
        float near = Float.MAX_VALUE;
        for (int s = 1; s <= reach; s++) near = Math.min(near, scores[s]);
        int last = maxShift;
        if (near <= best + 0.1f || best > 0.5f) {
            best = near;
            last = reach;
        }
        if (best > 20f) return -1;
        int chosen = -1;
        for (int s = 1; s <= last; s++) {
            if (scores[s] <= best + 0.1f
                    && (chosen < 0 || Math.abs(s - expected) < Math.abs(chosen - expected))) chosen = s;
        }
        return chosen;
    }
}
