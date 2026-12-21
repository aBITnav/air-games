// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.view;

public final class MotionEvent {
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;
    public static final int ACTION_CANCEL = 3;
    public static final int ACTION_OUTSIDE = 4;
    public static final int ACTION_POINTER_DOWN = 5;
    public static final int ACTION_POINTER_UP = 6;
    public static final int ACTION_MASK = 0x00ff;
    public static final int ACTION_POINTER_INDEX_MASK = 0xff00;
    public static final int ACTION_POINTER_INDEX_SHIFT = 8;

    private long downTime;
    private long eventTime;
    private int action;
    private float x;
    private float y;
    private int source;
    private int pointerId;

    private MotionEvent() {}

    public static MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, int metaState) {
        MotionEvent ev = new MotionEvent();
        ev.downTime = downTime;
        ev.eventTime = eventTime;
        ev.action = action;
        ev.x = x;
        ev.y = y;
        ev.source = InputDevice.SOURCE_TOUCHSCREEN;
        ev.pointerId = 0;
        return ev;
    }

    public static MotionEvent obtain(MotionEvent other) {
        MotionEvent ev = new MotionEvent();
        if (other != null) {
            ev.downTime = other.downTime;
            ev.eventTime = other.eventTime;
            ev.action = other.action;
            ev.x = other.x;
            ev.y = other.y;
            ev.source = other.source;
            ev.pointerId = other.pointerId;
        }
        return ev;
    }

    public void recycle() {}

    public int getAction() { return action; }
    public int getActionMasked() { return action & ACTION_MASK; }
    public int getActionIndex() { return (action & ACTION_POINTER_INDEX_MASK) >> ACTION_POINTER_INDEX_SHIFT; }

    public float getX() { return x; }
    public float getY() { return y; }
    public float getX(int pointerIndex) { return x; }
    public float getY(int pointerIndex) { return y; }

    public int getPointerCount() { return 1; }
    public int getPointerId(int pointerIndex) { return pointerId; }
    public int findPointerIndex(int pointerId) { return pointerId == 0 ? 0 : -1; }

    public long getDownTime() { return downTime; }
    public long getEventTime() { return eventTime; }
    public int getSource() { return source; }
    public void setSource(int source) { this.source = source; }
    public void setLocation(float x, float y) { this.x = x; this.y = y; }
}
