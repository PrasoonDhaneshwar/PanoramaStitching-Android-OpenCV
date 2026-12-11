package com.prasoon.panoramastitching;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Stitches one set of photos both ways, the quick panorama first. Native stitching cannot be
 * interrupted, so a cancelled job finishes its current step unseen; jobs run one at a time because
 * each needs a lot of memory.
 */
final class StitchJob {
    static final int[] MODES = {NativePanorama.PANORAMA, NativePanorama.FLAT};

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static int count;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final File directory;
    private final String[] paths;
    private volatile boolean cancelled;
    private Runnable listener;

    // indexed by mode; only touched on the main thread
    final boolean[] done = new boolean[2];
    final File[] result = new File[2];
    final int[] used = new int[2];

    StitchJob(Context context, String[] paths, boolean crop) {
        this.paths = paths;
        File root = new File(context.getCacheDir(), "results");
        if (count == 0) {
            delete(root); // left over from an earlier run of the app
        }
        directory = new File(root, "job" + (count++));
        directory.mkdirs();
        for (int mode : MODES) {
            WORKER.execute(() -> run(mode, crop));
        }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                delete(child);
            }
        }
        file.delete();
    }

    private void run(int mode, boolean crop) {
        if (cancelled) {
            return;
        }
        // PNG loses nothing; the chosen format is applied when the picture is saved
        File output = new File(directory, "mode" + mode + ".png");
        int joined = NativePanorama.stitch(paths, output.getPath(), mode, crop);
        main.post(() -> {
            if (cancelled) {
                return;
            }
            done[mode] = true;
            used[mode] = joined;
            result[mode] = joined > 0 ? output : null;
            if (listener != null) {
                listener.run();
            }
        });
    }

    int total() {
        return paths.length;
    }

    boolean allFailed() {
        return done[0] && done[1] && result[0] == null && result[1] == null;
    }

    void listen(Runnable listener) {
        this.listener = listener;
    }

    void cancel() {
        cancelled = true;
        listener = null;
        // after whatever is running now
        WORKER.execute(() -> delete(directory));
    }
}
