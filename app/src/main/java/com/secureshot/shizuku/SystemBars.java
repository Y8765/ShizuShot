package com.secureshot.shizuku;

import android.view.View;
import android.view.ViewGroup;

import androidx.core.graphics.Insets;
import androidx.core.util.Consumer;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Keeps buttons out from under the navigation bar, the status bar and the camera cut-out. With a fixed
 * 3-button bar, whatever lies under it cannot be pressed at all.
 */
final class SystemBars {
    private SystemBars() {}

    /** Pads a full-screen container, so that everything inside it stays clear of the bars. */
    static void pad(View container) {
        onChange(container, bars -> container.setPadding(bars.left, bars.top, bars.right, bars.bottom));
    }

    /**
     * For a floating control on a screen whose picture continues under the bars.
     *
     * @param gap distance to keep from a bar; the other values are the margins (in px) when there is no bar
     */
    static void keepClear(View control, int gap, int left, int top, int right, int bottom) {
        onChange(control, bars -> {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) control.getLayoutParams();
            lp.setMargins(Math.max(left, bars.left + gap), Math.max(top, bars.top + gap),
                    Math.max(right, bars.right + gap), Math.max(bottom, bars.bottom + gap));
            control.setLayoutParams(lp);
        });
    }

    private static void onChange(View view, Consumer<Insets> action) {
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            action.accept(insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()));
            return insets;
        });
        // Android reports the bars when a window opens. A view that is added later has to ask for them.
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                ViewCompat.requestApplyInsets(v);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {}
        });
    }
}
