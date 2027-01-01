package com.secureshot.shizuku;

import java.util.Locale;

/**
 * Lightweight $1-style Unistroke shape recognizer (24 resampled unit-normalized points).
 * Supports ANY user-drawn custom gesture: circle, diagonal, V, L, Z, curve, etc.
 */
public final class GestureShapeUtil {
    public static final int NUM_POINTS = 24;

    private GestureShapeUtil() {}

    public static float[] normalize(float[] xs, float[] ys, int count) {
        if (count < 4) return null;
        double totalLen = 0.0;
        for (int i = 1; i < count; i++) {
            totalLen += Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]);
        }
        if (totalLen < 1e-3) return null;

        double step = totalLen / (NUM_POINTS - 1);
        float[] rx = new float[NUM_POINTS];
        float[] ry = new float[NUM_POINTS];
        rx[0] = xs[0];
        ry[0] = ys[0];

        double distSoFar = 0.0;
        int outIdx = 1;
        float prevX = xs[0];
        float prevY = ys[0];

        for (int i = 1; i < count && outIdx < NUM_POINTS; i++) {
            float curX = xs[i];
            float curY = ys[i];
            double d = Math.hypot(curX - prevX, curY - prevY);
            if (distSoFar + d >= step) {
                while (distSoFar + d >= step && outIdx < NUM_POINTS) {
                    double t = (step - distSoFar) / Math.max(1e-6, d);
                    float nx = (float) (prevX + t * (curX - prevX));
                    float ny = (float) (prevY + t * (curY - prevY));
                    rx[outIdx] = nx;
                    ry[outIdx] = ny;
                    outIdx++;
                    prevX = nx;
                    prevY = ny;
                    d = Math.hypot(curX - prevX, curY - prevY);
                    distSoFar = 0.0;
                }
            } else {
                distSoFar += d;
                prevX = curX;
                prevY = curY;
            }
        }
        while (outIdx < NUM_POINTS) {
            rx[outIdx] = xs[count - 1];
            ry[outIdx] = ys[count - 1];
            outIdx++;
        }

        // Center around centroid
        float cx = 0f, cy = 0f;
        for (int i = 0; i < NUM_POINTS; i++) {
            cx += rx[i];
            cy += ry[i];
        }
        cx /= NUM_POINTS;
        cy /= NUM_POINTS;

        double norm = 0.0;
        float[] vec = new float[NUM_POINTS * 2];
        for (int i = 0; i < NUM_POINTS; i++) {
            float vx = rx[i] - cx;
            float vy = ry[i] - cy;
            vec[i * 2] = vx;
            vec[i * 2 + 1] = vy;
            norm += (vx * vx + vy * vy);
        }
        float mag = (float) Math.sqrt(norm);
        if (mag < 1e-4f) return null;
        for (int i = 0; i < vec.length; i++) {
            vec[i] /= mag;
        }
        return vec;
    }

    public static float similarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return -1f;
        float dot = 0f;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }

    public static String serialize(float[] vec) {
        if (vec == null) return "";
        StringBuilder sb = new StringBuilder(vec.length * 7);
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.US, "%.4f", vec[i]));
        }
        return sb.toString();
    }

    public static float[] deserialize(String csv) {
        if (csv == null || csv.trim().isEmpty()) return null;
        String[] parts = csv.split(",");
        if (parts.length != NUM_POINTS * 2) return null;
        float[] out = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                out[i] = Float.parseFloat(parts[i]);
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** @param pts x0, y0, x1, y1, ... */
    static boolean isStraight(float[] pts) {
        double length = 0;
        for (int i = 2; i + 1 < pts.length; i += 2) length += Math.hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1]);
        double direct = Math.hypot(pts[pts.length - 2] - pts[0], pts[pts.length - 1] - pts[1]);
        return length <= 0 || direct / length > 0.9;
    }
}
