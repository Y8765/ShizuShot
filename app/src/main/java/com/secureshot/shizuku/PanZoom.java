package com.secureshot.shizuku;

import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Drag and pinch for a picture inside a view. It only moves rect, the place where the picture is drawn. */
final class PanZoom {
    private final View view;
    private final RectF rect;
    private final int contentWidth;
    private final int contentHeight;
    private final float pad;
    private final ScaleGestureDetector scaler;
    private float fitWidth;
    private float lastX, lastY;
    private int dragPointer = -1;

    PanZoom(View view, RectF rect, int contentWidth, int contentHeight, float pad) {
        this.view = view;
        this.rect = rect;
        this.contentWidth = Math.max(1, contentWidth);
        this.contentHeight = Math.max(1, contentHeight);
        this.pad = pad;
        scaler = new ScaleGestureDetector(view.getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float max = Math.max(fitWidth * 4f, Math.max(view.getWidth() * 2f, PanZoom.this.contentWidth * 2f));
                float width = Math.max(fitWidth, Math.min(max, rect.width() * d.getScaleFactor()));
                float k = width / Math.max(1f, rect.width());
                float fx = d.getFocusX();
                float fy = d.getFocusY();
                rect.set(fx - (fx - rect.left) * k, fy - (fy - rect.top) * k,
                        fx + (rect.right - fx) * k, fy + (rect.bottom - fy) * k);
                keepInView();
                return true;
            }
        });
    }

    /** Fits the whole picture, or starts a very tall one at full width so that it can be read. */
    void reset(boolean readableWhenTall) {
        float vw = view.getWidth();
        float vh = view.getHeight();
        if (vw <= 0 || vh <= 0) return;
        float availW = Math.max(1f, vw - pad * 2f);
        float availH = Math.max(1f, vh - pad * 2f);
        float fit = Math.min(availW / contentWidth, availH / contentHeight);
        fitWidth = contentWidth * fit;
        boolean tall = contentHeight * availW / contentWidth > availH * 1.8f;
        float scale = readableWhenTall && tall ? availW / contentWidth : fit;
        float w = contentWidth * scale;
        float h = contentHeight * scale;
        float left = (vw - w) * 0.5f;
        float top = h > availH ? pad : (vh - h) * 0.5f;
        rect.set(left, top, left + w, top + h);
    }

    void onTouch(MotionEvent e) {
        scaler.onTouchEvent(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragPointer = -1;
            return;
        }
        int index = e.findPointerIndex(dragPointer);
        if (index < 0 || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            index = (action == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == 0) ? 1 : 0;
            dragPointer = e.getPointerId(index);
        } else if (action == MotionEvent.ACTION_MOVE && !scaler.isInProgress()) {
            rect.offset(e.getX(index) - lastX, e.getY(index) - lastY);
            keepInView();
        }
        lastX = e.getX(index);
        lastY = e.getY(index);
    }

    private void keepInView() {
        rect.offset(shiftIntoView(rect.left, rect.right, view.getWidth()),
                shiftIntoView(rect.top, rect.bottom, view.getHeight()));
        view.invalidate();
    }

    private float shiftIntoView(float start, float end, float size) {
        if (end - start <= size - pad * 2f) return (size - start - end) * 0.5f; // smaller than the view: center
        if (start > pad) return pad - start;
        if (end < size - pad) return size - pad - end;
        return 0f;
    }
}
