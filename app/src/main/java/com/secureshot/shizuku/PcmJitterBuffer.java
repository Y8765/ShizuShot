package com.secureshot.shizuku;

/**
 * Smooths bursty audio delivery for one source. Playback starts only after a small cushion has
 * built up, and the cushion grows by itself on devices whose audio arrives in larger bursts.
 * Plain Java with no Android dependencies, used from a single thread.
 */
final class PcmJitterBuffer {
    private final short[] ring;
    private final int step;
    private final int maxCushion;
    private int cushion;
    private int head = 0;
    private int size = 0;
    private boolean primed = false;

    PcmJitterBuffer(int sampleRate) {
        ring = new short[sampleRate]; // 1 second
        step = sampleRate / 50;       // 20ms
        cushion = step * 2;           // 40ms
        maxCushion = step * 10;       // 200ms
    }

    void push(short[] src, int n) {
        for (int i = 0; i < n; i++) {
            if (size == ring.length) {
                head = (head + 1) % ring.length;
                size--;
            }
            ring[(head + size) % ring.length] = src[i];
            size++;
        }
        // Too far behind real time: skip ahead so audio cannot lag the picture
        if (size > cushion + maxCushion) discard(size - cushion);
    }

    /** Consumes n samples, adding them to mix when audible. Missing samples stay silent. */
    void mixInto(int[] mix, int n, boolean audible) {
        if (!primed) {
            if (size < cushion + n) return;
            primed = true;
        }
        int take = Math.min(n, size);
        if (audible) {
            for (int i = 0; i < take; i++) mix[i] += ring[(head + i) % ring.length];
        }
        discard(take);
        if (take < n) {
            primed = false;
            cushion = Math.min(maxCushion, cushion + step);
        }
    }

    void clear() {
        discard(size);
        primed = false;
    }

    private void discard(int n) {
        head = (head + n) % ring.length;
        size -= n;
    }
}
