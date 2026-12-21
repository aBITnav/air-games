// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.os;

public final class SystemClock {
    private static final long START_NS = System.nanoTime();

    public static long uptimeMillis() {
        return Math.max(1L, (System.nanoTime() - START_NS) / 1_000_000L);
    }

    public static long elapsedRealtime() {
        return uptimeMillis();
    }
}
