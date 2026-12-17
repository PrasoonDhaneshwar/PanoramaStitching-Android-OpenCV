package com.prasoon.panoramastitching;

import android.app.ActivityManager;
import android.content.Context;

/** How sharp a picture this phone can afford to build: 0 is the careful size for small phones. */
final class Detail {
    private static final long GB = 1L << 30;

    private Detail() {
    }

    static int pick(Context context) {
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        return choose(manager.isLowRamDevice(), memory.totalMem, memory.availMem);
    }

    /** @param free memory that can be had right now without closing other apps */
    static int choose(boolean lowRam, long total, long free) {
        if (lowRam || total < 3.5 * GB || free < 0.8 * GB) {
            return 0;
        }
        if (total < 5 * GB || free < 1.5 * GB) {
            return 1;
        }
        return 2;
    }
}
