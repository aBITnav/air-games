// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.graphics;

public class Canvas {
    private int width = 1812;
    private int height = 2176;
    private int saveCount = 0;
    private int drawCount = 0;
    private int nanCount = 0;
    private String lastNanDetail = null;

    public void setSizeForTest(int w, int h) {
        this.width = w;
        this.height = h;
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }

    public void resetTelemetry() {
        saveCount = 0;
        drawCount = 0;
        nanCount = 0;
        lastNanDetail = null;
    }

    public int getDrawCount() { return drawCount; }
    public int getNanCount() { return nanCount; }
    public String getLastNanDetail() { return lastNanDetail; }
    public int getSaveCount() { return saveCount + 1; }

    private void checkFinite(String op, float... vals) {
        for (int i = 0; i < vals.length; i++) {
            float v = vals[i];
            if (Float.isNaN(v) || Float.isInfinite(v)) {
                nanCount++;
                if (lastNanDetail == null) {
                    lastNanDetail = op + " arg[" + i + "]=" + v;
                }
                return;
            }
        }
    }

    private void checkRect(String op, RectF r) {
        if (r != null) checkFinite(op, r.left, r.top, r.right, r.bottom);
    }

    public int save() {
        saveCount++;
        return saveCount;
    }

    public void restore() {
        if (saveCount > 0) saveCount--;
    }

    public void restoreToCount(int count) {
        int target = Math.max(0, count - 1);
        saveCount = Math.min(saveCount, target);
    }

    public void translate(float dx, float dy) {
        checkFinite("translate", dx, dy);
    }

    public void scale(float sx, float sy) {
        checkFinite("scale", sx, sy);
    }

    public void scale(float sx, float sy, float px, float py) {
        checkFinite("scale", sx, sy, px, py);
    }

    public void rotate(float degrees) {
        checkFinite("rotate", degrees);
    }

    public void rotate(float degrees, float px, float py) {
        checkFinite("rotate", degrees, px, py);
    }

    public boolean clipRect(RectF rect) {
        checkRect("clipRect", rect);
        return true;
    }

    public boolean clipRect(float left, float top, float right, float bottom) {
        checkFinite("clipRect", left, top, right, bottom);
        return true;
    }

    public void drawColor(int color) {
        drawCount++;
    }

    public void drawPaint(Paint paint) {
        drawCount++;
    }

    public void drawRect(RectF rect, Paint paint) {
        checkRect("drawRect", rect);
        drawCount++;
    }

    public void drawRect(Rect r, Paint paint) {
        drawCount++;
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        checkFinite("drawRect", left, top, right, bottom);
        drawCount++;
    }

    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        checkRect("drawRoundRect", rect);
        checkFinite("drawRoundRect", rx, ry);
        drawCount++;
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, Paint paint) {
        checkFinite("drawRoundRect", left, top, right, bottom, rx, ry);
        drawCount++;
    }

    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        checkFinite("drawCircle", cx, cy, radius);
        drawCount++;
    }

    public void drawOval(RectF oval, Paint paint) {
        checkRect("drawOval", oval);
        drawCount++;
    }

    public void drawOval(float left, float top, float right, float bottom, Paint paint) {
        checkFinite("drawOval", left, top, right, bottom);
        drawCount++;
    }

    public void drawLine(float startX, float topY, float stopX, float stopY, Paint paint) {
        checkFinite("drawLine", startX, topY, stopX, stopY);
        drawCount++;
    }

    public void drawArc(RectF oval, float startAngle, float sweepAngle, boolean useCenter, Paint paint) {
        checkRect("drawArc", oval);
        checkFinite("drawArc", startAngle, sweepAngle);
        drawCount++;
    }

    public void drawArc(float left, float top, float right, float bottom, float startAngle, float sweepAngle, boolean useCenter, Paint paint) {
        checkFinite("drawArc", left, top, right, bottom, startAngle, sweepAngle);
        drawCount++;
    }

    public void drawPath(Path path, Paint paint) {
        drawCount++;
    }

    public void drawText(String text, float x, float y, Paint paint) {
        checkFinite("drawText", x, y);
        drawCount++;
    }

    public void drawText(CharSequence text, int start, int end, float x, float y, Paint paint) {
        checkFinite("drawText", x, y);
        drawCount++;
    }

    public void drawText(char[] text, int index, int count, float x, float y, Paint paint) {
        checkFinite("drawText", x, y);
        drawCount++;
    }
}
