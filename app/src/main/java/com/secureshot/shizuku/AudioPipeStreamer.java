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
 * Output length follows the wall clock, and each source passes through a PcmJitterBuffer,
 * so devices that deliver audio in large bursts neither stretch nor shorten the track.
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
    private volatile boolean hasSys = false;
    private volatile boolean hasMic = false;
    private volatile Runnable onSystemAudioLost;

    /** False when there is no real source behind the button: not requested, refused or failed to open. */
    public boolean hasSystemAudio() { return hasSys; }
    public boolean hasMicrophone() { return hasMic; }
    public void setOnSystemAudioLost(Runnable r) { onSystemAudioLost = r; }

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
        int bufBytes = Math.max(minBuf * 4, SAMPLE_RATE); // at least 500ms of 16-bit mono

        AudioRecord sysRec = null;
        AudioRecord micRec = null;

        if (wantSysAudio && projection != null && android.os.Build.VERSION.SDK_INT >= 29) {
            try {
                // Android 14-17 requires registering a callback before using MediaProjection
                projection.registerCallback(new MediaProjection.Callback() {
                    @Override public void onStop() {
                        Log.d(TAG, "MediaProjection stopped");
                        // Android or the user ended it while we are still recording
                        Runnable lost = onSystemAudioLost;
                        if (running.get() && hasSys && activeProjection == projection) {
                            hasSys = false;
                            if (lost != null) lost.run();
                        }
                    }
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

            hasSys = sysRec != null;
            hasMic = micRec != null;
            running.set(true);
            paused.set(false);
            sysMuted.set(!wantSysAudio);
            micMuted.set(!wantMic);

            final AudioRecord fSys = sysRec;
            final AudioRecord fMic = micRec;
            thread = new Thread(() -> streamLoop(writeEnd, fSys, fMic), "SecureAudioPipe");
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

    private void streamLoop(ParcelFileDescriptor writeEnd, AudioRecord sysRec, AudioRecord micRec) {
        final int maxChunk = SAMPLE_RATE / 5; // 200ms, only reached when catching up after a stall
        short[] readBuf = new short[4096];
        int[] mix = new int[maxChunk];
        byte[] outBytes = new byte[maxChunk * 2];
        PcmJitterBuffer sysJitter = new PcmJitterBuffer(SAMPLE_RATE);
        PcmJitterBuffer micJitter = new PcmJitterBuffer(SAMPLE_RATE);

        try (ParcelFileDescriptor autoClose = writeEnd;
             FileOutputStream fos = new FileOutputStream(autoClose.getFileDescriptor())) {
            if (sysRec != null) sysRec.startRecording();
            if (micRec != null) micRec.startRecording();

            long startNs = System.nanoTime();
            long written = 0L;
            while (running.get()) {
                drain(sysRec, readBuf, sysJitter);
                drain(micRec, readBuf, micJitter);

                if (paused.get()) {
                    sysJitter.clear();
                    micJitter.clear();
                    try { Thread.sleep(20); } catch (InterruptedException ignored) { break; }
                    // Freeze the audio clock at the samples already written
                    startNs = System.nanoTime() - written * 1_000_000_000L / SAMPLE_RATE;
                    continue;
                }

                long due = (System.nanoTime() - startNs) * SAMPLE_RATE / 1_000_000_000L - written;
                int n = (int) Math.min(maxChunk, due);
                if (n > 0) {
                    Arrays.fill(mix, 0, n, 0);
                    // Muted sources are still consumed so they stay in sync when unmuted
                    sysJitter.mixInto(mix, n, !sysMuted.get());
                    micJitter.mixInto(mix, n, !micMuted.get());
                    for (int i = 0; i < n; i++) {
                        int s = Math.max(-32768, Math.min(32767, mix[i]));
                        outBytes[i * 2] = (byte) (s & 0xFF);
                        outBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
                    }
                    fos.write(outBytes, 0, n * 2);
                    written += n;
                }
                if (due <= maxChunk) {
                    try { Thread.sleep(20); } catch (InterruptedException ignored) { break; }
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

    private static void drain(AudioRecord rec, short[] buf, PcmJitterBuffer into) {
        if (rec == null) return;
        int n;
        while ((n = rec.read(buf, 0, buf.length, AudioRecord.READ_NON_BLOCKING)) > 0) {
            into.push(buf, n);
            if (n < buf.length) break;
        }
    }

    public void stop() {
        running.set(false);
        hasSys = false;
        hasMic = false;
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
