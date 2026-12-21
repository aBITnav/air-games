// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.graphics;

public class Path {
    public enum Direction { CW, CCW }

    private boolean empty = true;

    public void reset() { empty = true; }
    public void rewind() { empty = true; }
    public boolean isEmpty() { return empty; }
    public void moveTo(float x, float y) { empty = false; }
    public void lineTo(float x, float y) { empty = false; }
    public void quadTo(float x1, float y1, float x2, float y2) { empty = false; }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) { empty = false; }
    public void arcTo(RectF oval, float startAngle, float sweepAngle) { empty = false; }
    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) { empty = false; }
    public void addArc(float left, float top, float right, float bottom, float startAngle, float sweepAngle) { empty = false; }
    public void addArc(RectF oval, float startAngle, float sweepAngle) { empty = false; }
    public void addRect(RectF rect, Direction dir) { empty = false; }
    public void addRoundRect(RectF rect, float rx, float ry, Direction dir) { empty = false; }
    public void addOval(RectF oval, Direction dir) { empty = false; }
    public void addCircle(float x, float y, float radius, Direction dir) { empty = false; }
    public void close() {}
}
