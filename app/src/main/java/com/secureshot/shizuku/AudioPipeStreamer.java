package com.secureshot.shizuku;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures real System Audio (via MediaProjection AudioPlaybackCapture — default ON)
 * and/or Microphone Audio (OPT-IN) inside the Foreground Service app process,
 * mixes them in real time, and streams 44.1kHz 16-bit mono PCM over a Binder pipe
 * into SecureCaptureService's AAC MediaMuxer track.
 *
 * Uses NON-BLOCKING reads with a steady 20ms clock so the AAC encoder and MediaMuxer
 * NEVER stall waiting for audio when the device is silent!
 */
public final class AudioPipeStreamer {
    private static final String TAG = "AudioPipeStreamer";
    public static final int SAMPLE_RATE = 44100;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final AtomicBoolean micMuted = new AtomicBoolean(false);
    private final AtomicBoolean sysMuted = new AtomicBoolean(false);

    private Thread thread;
    private MediaProjection activeProjection;

    public void setPaused(boolean p) { paused.set(p); }
    public void setMicMuted(boolean m) { micMuted.set(m); }
    public void setSysMuted(boolean m) { sysMuted.set(m); }

    @SuppressLint("MissingPermission")
    public ParcelFileDescriptor start(Context ctx, MediaProjection projection,
                                      boolean wantSysAudio, boolean wantMic) {
        stop();
        if (!wantSysAudio && !wantMic) return null;
        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO permission not granted — cannot capture audio");
            return null;
        }

        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) return null;
        int bufBytes = Math.max(minBuf * 2, 4096);

        AudioRecord sysRec = null;
        AudioRecord micRec = null;

        if (wantSysAudio && projection != null && android.os.Build.VERSION.SDK_INT >= 29) {
            try {
                // Android 14-17 requires registering a callback before using MediaProjection
                projection.registerCallback(new MediaProjection.Callback() {
                    @Override public void onStop() { Log.d(TAG, "MediaProjection stopped"); }
                }, new Handler(Looper.getMainLooper()));

                AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();
                AudioFormat fmt = new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build();
                AudioRecord ar = new AudioRecord.Builder()
                        .setAudioFormat(fmt)
                        .setBufferSizeInBytes(bufBytes)
                        .setAudioPlaybackCaptureConfig(config)
                        .build();
                if (ar.getState() == AudioRecord.STATE_INITIALIZED) {
                    sysRec = ar;
                    activeProjection = projection;
                } else {
                    ar.release();
                }
            } catch (Throwable t) {
                Log.w(TAG, "System AudioPlaybackCapture init failed: " + t.getMessage());
            }
        }

        if (wantMic) {
            try {
                AudioRecord ar = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
                if (ar.getState() == AudioRecord.STATE_INITIALIZED) {
                    micRec = ar;
                } else {
                    ar.release();
                }
            } catch (Throwable t) {
                Log.w(TAG, "Mic AudioRecord init failed: " + t.getMessage());
            }
        }

        if (sysRec == null && micRec == null) {
            if (projection != null) {
                try { projection.stop(); } catch (Throwable ignored) {}
            }
            Log.w(TAG, "No audio capture source initialized");
            return null;
        }

        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            ParcelFileDescriptor readEnd = pipe[0];
            ParcelFileDescriptor writeEnd = pipe[1];

            running.set(true);
            paused.set(false);
            sysMuted.set(!wantSysAudio);
            micMuted.set(!wantMic);

            final AudioRecord fSys = sysRec;
            final AudioRecord fMic = micRec;
            // 882 samples = exact 20ms at 44100Hz
            final int chunkSamples = 882;
            thread = new Thread(() -> streamLoop(writeEnd, fSys, fMic, chunkSamples), "SecureAudioPipe");
            thread.start();
            Log.i(TAG, "AudioPipeStreamer started: sys=" + (fSys != null) + " mic=" + (fMic != null));
            return readEnd;
        } catch (Throwable t) {
            Log.e(TAG, "Pipe creation failed", t);
            if (sysRec != null) try { sysRec.release(); } catch (Throwable ignored) {}
            if (micRec != null) try { micRec.release(); } catch (Throwable ignored) {}
            return null;
        }
    }

    private void streamLoop(ParcelFileDescriptor writeEnd, AudioRecord sysRec, AudioRecord micRec, int chunkSamples) {
        // Read up to 2x chunkSamples (40ms) per tick so minor scheduler jitter never overflows AudioRecord!
        final int maxReadSamples = chunkSamples * 2;
        short[] sysBuf = new short[maxReadSamples];
        short[] micBuf = new short[maxReadSamples];
        byte[] outBytes = new byte[maxReadSamples * 2];
        final long periodNs = 20_000_000L; // exact 20ms

        try (ParcelFileDescriptor autoClose = writeEnd;
             FileOutputStream fos = new FileOutputStream(autoClose.getFileDescriptor())) {
            if (sysRec != null) sysRec.startRecording();
            if (micRec != null) micRec.startRecording();

            long nextTickNs = System.nanoTime() + periodNs;
            while (running.get()) {
                int nSys = 0;
                int nMic = 0;
                if (sysRec != null) {
                    nSys = Math.max(0, sysRec.read(sysBuf, 0, maxReadSamples, AudioRecord.READ_NON_BLOCKING));
                }
                if (micRec != null) {
                    nMic = Math.max(0, micRec.read(micBuf, 0, maxReadSamples, AudioRecord.READ_NON_BLOCKING));
                }

                if (paused.get()) {
                    try { Thread.sleep(20); } catch (InterruptedException ignored) { break; }
                    nextTickNs = System.nanoTime() + periodNs;
                    continue;
                }

                int n = Math.max(nSys, nMic);
                if (n == 0) {
                    // Emit steady 20ms silence chunk so AAC encoder & MediaMuxer NEVER stall!
                    n = chunkSamples;
                    Arrays.fill(outBytes, 0, n * 2, (byte) 0);
                } else {
                    boolean useSys = (sysRec != null && !sysMuted.get() && nSys > 0);
                    boolean useMic = (micRec != null && !micMuted.get() && nMic > 0);
                    if (!useSys && !useMic) {
                        Arrays.fill(outBytes, 0, n * 2, (byte) 0);
                    } else {
                        for (int i = 0; i < n; i++) {
                            int s = 0;
                            if (useSys && i < nSys) s += sysBuf[i];
                            if (useMic && i < nMic) s += micBuf[i];
                            if (s > 32767) s = 32767;
                            else if (s < -32768) s = -32768;
                            outBytes[i * 2] = (byte) (s & 0xFF);
                            outBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
                        }
                    }
                }
                fos.write(outBytes, 0, n * 2);

                // Pace against an absolute monotonic clock so sleep overshoot never accumulates into audio drift
                long nowNs = System.nanoTime();
                long waitNs = nextTickNs - nowNs;
                if (waitNs > 1_000_000L) {
                    try {
                        Thread.sleep(waitNs / 1_000_000L, (int) (waitNs % 1_000_000L));
                    } catch (InterruptedException ignored) {
                        break;
                    }
                    nextTickNs += periodNs;
                } else if (waitNs < -100_000_000L) {
                    // Reset clock only after a major stall (>100ms)
                    nextTickNs = nowNs + periodNs;
                } else {
                    nextTickNs += periodNs;
                }
            }
            fos.flush();
        } catch (Throwable t) {
            Log.d(TAG, "AudioPipeStreamer loop ended: " + t.getMessage());
        } finally {
            if (sysRec != null) {
                try { sysRec.stop(); } catch (Throwable ignored) {}
                try { sysRec.release(); } catch (Throwable ignored) {}
            }
            if (micRec != null) {
                try { micRec.stop(); } catch (Throwable ignored) {}
                try { micRec.release(); } catch (Throwable ignored) {}
            }
        }
    }

    public void stop() {
        running.set(false);
        Thread t = thread;
        thread = null;
        if (t != null) {
            try { t.join(1500); } catch (InterruptedException ignored) {}
        }
        MediaProjection mp = activeProjection;
        activeProjection = null;
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) {}
        }
    }
}
