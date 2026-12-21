// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.view;

import android.content.Context;
import android.graphics.Canvas;

public class View {
    private final Context context;
    private int width;
    private int height;

    public View(Context context) {
        this.context = context;
    }

    public Context getContext() { return context; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }

    public void setBoundsForTest(int w, int h) {
        int ow = this.width;
        int oh = this.height;
        this.width = w;
        this.height = h;
        onSizeChanged(w, h, ow, oh);
    }

    public void invalidate() {}
    public void postInvalidate() {}
    public void setBackgroundColor(int color) {}
    public boolean post(Runnable action) { return true; }
    public boolean postDelayed(Runnable action, long delayMillis) { return true; }
    public void postOnAnimation(Runnable action) {}
    public boolean removeCallbacks(Runnable action) { return true; }
    public boolean performHapticFeedback(int feedbackConstant) { return true; }

    protected void onSizeChanged(int w, int h, int oldw, int oldh) {}
    protected void onDraw(Canvas canvas) {}
    public boolean onTouchEvent(MotionEvent event) { return false; }
}
