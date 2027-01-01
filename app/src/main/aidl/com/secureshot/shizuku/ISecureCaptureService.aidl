package com.secureshot.shizuku;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import com.secureshot.shizuku.IGestureCallback;
import com.secureshot.shizuku.ICaptureCallback;

interface ISecureCaptureService {
    void destroy() = 16777114;
    String captureToFd(in ParcelFileDescriptor pfd, boolean asJpeg, int cropLeft, int cropTop, int cropRight, int cropBottom) = 1;
    String startRecording(in ParcelFileDescriptor videoOutFd, in ParcelFileDescriptor audioPcmInFd, int fps, int maxWidth, int bitrateMbps, boolean useHevc, boolean showTouches, int cropLeft, int cropTop, int cropRight, int cropBottom, in IBinder clientToken) = 2;
    String stopRecording() = 3;
    boolean isRecording() = 4;
    void setPaused(boolean paused) = 5;
    boolean isPaused() = 6;
    long getElapsedMs() = 7;
    void setGestureMode(int gestureType, IGestureCallback callback) = 8;
    IBinder createSilentProjection(int appUid, String packageName) = 9;
    void setCustomGesturePattern(int fingers, String pointsCsv) = 10;
    String getGestureDiagnostics() = 11;
    void setGestureMode2(int gestureType2, IGestureCallback callback2) = 12;
    String getSystemGestureConflicts() = 13;
    boolean injectScrollSwipe(int x, int yStart, int yEnd, int durationMs) = 14;
    void configureWakeTarget(String appPackage, String daemonToken, int action1, int action2) = 15;
    String captureWithCallback(in ParcelFileDescriptor pfd, boolean asJpeg, int cropLeft, int cropTop, int cropRight, int cropBottom, ICaptureCallback callback) = 16;
    int[] getTouchStats(boolean reset) = 17;
}
