package com.prasoon.panoramastitching;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Remembers that a stitch is under way. When the system runs out of memory it ends the app without any
 * exception to catch, so the only trace is a note that was never cleared: found at the next start, it
 * says the last stitch did not finish.
 */
final class Interrupted {
    private static final String FILE = "stitching";
    private static final String KEY = "under_way";
    /** Stitches running in this process now: those are under way, not interrupted. */
    private static final AtomicInteger RUNNING = new AtomicInteger();

    private Interrupted() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Written at once, not later, as the app may be ended a moment after. */
    static void begin(Context context) {
        RUNNING.incrementAndGet();
        prefs(context).edit().putBoolean(KEY, true).commit();
    }

    static void end(Context context) {
        if (RUNNING.decrementAndGet() == 0) {
            prefs(context).edit().putBoolean(KEY, false).commit();
        }
    }

    /** True once for each interrupted stitch. */
    static boolean take(Context context) {
        if (RUNNING.get() > 0) {
            return false;
        }
        SharedPreferences prefs = prefs(context);
        if (!prefs.getBoolean(KEY, false)) {
            return false;
        }
        prefs.edit().putBoolean(KEY, false).commit();
        return true;
    }
}
