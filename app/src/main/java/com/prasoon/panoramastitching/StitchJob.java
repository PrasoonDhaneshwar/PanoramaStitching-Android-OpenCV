package com.prasoon.panoramastitching;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Stitches one set of photos both ways, Panorama first as it is the quicker to show. A Panorama that
 * fails is tried again after Flat, so that nobody waits for the retries. Native stitching cannot be
 * interrupted, so a cancelled job finishes its current step unseen; jobs run one at a time because
 * each needs a lot of memory.
 */
final class StitchJob {
    static final int[] MODES = {NativePanorama.PANORAMA, NativePanorama.FLAT};

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static int count;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final File directory;
    private final String[] paths;
    final int detail;
    private volatile boolean cancelled;
    private volatile int running = -1;
    private volatile boolean improving; // a larger Panorama is being made after the first was shown
    private volatile boolean retrying; // Panorama failed once and waits its turn behind Flat
    private Runnable listener;

    // indexed by mode; only touched on the main thread
    final boolean[] done = new boolean[2];
    final File[] result = new File[2];
    final int[] used = new int[2];
    boolean replaced; // the Panorama was replaced by a larger one; reset by whoever noticed

    StitchJob(Context context, String[] paths, boolean crop) {
        this.context = context.getApplicationContext();
        this.paths = paths;
        detail = Detail.pick(context);
        File root = new File(context.getCacheDir(), "results");
        if (count == 0) {
            delete(root); // left over from an earlier run of the app
        }
        directory = new File(root, "job" + (count++));
        directory.mkdirs();
        for (int mode : MODES) {
            WORKER.execute(() -> run(mode, crop, mode == NativePanorama.PANORAMA ? 1 : 0));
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

    private void run(int mode, boolean crop, int tries) {
        if (cancelled) {
            return;
        }
        // PNG loses nothing; the chosen format is applied when the picture is saved
        File output = new File(directory, "mode" + mode + ".png");
        running = mode;
        boolean quick = mode == NativePanorama.PANORAMA && detail > 0;
        Interrupted.begin(context);
        final int joined;
        try {
            joined = NativePanorama.stitch(paths, output.getPath(), mode, crop, detail, tries, quick ? 1 : 0, 0);
        } finally {
            Interrupted.end(context);
        }
        if (mode == NativePanorama.PANORAMA && joined == 0 && !retrying) {
            // registration is partly chance, so it gets more goes once Flat is done
            retrying = true;
            running = -1;
            WORKER.execute(() -> run(mode, crop, 3));
            return;
        }
        if (quick && joined > 0) {
            // show this now; the larger sizes take their turn behind Flat
            improving = true;
            WORKER.execute(() -> improve(crop, joined));
        }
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

    private void improve(boolean crop, int known) {
        File output = new File(directory, "mode0b.png");
        int stitched = 0;
        if (!cancelled) {
            Interrupted.begin(context);
            try {
                stitched = NativePanorama.stitch(paths, output.getPath(), NativePanorama.PANORAMA,
                        crop, detail, 1, 2, known);
            } finally {
                Interrupted.end(context);
            }
        }
        final int joined = stitched;
        main.post(() -> {
            improving = false;
            if (cancelled) {
                return;
            }
            if (joined > 0) {
                used[NativePanorama.PANORAMA] = joined;
                result[NativePanorama.PANORAMA] = output;
                replaced = true;
            }
            if (listener != null) {
                listener.run();
            }
        });
    }

    /** How far a mode has come, 0 to 100. */
    int percent(int mode) {
        if (done[mode]) {
            return 100;
        }
        return running == mode ? Math.min(99, NativePanorama.progress()) : 0;
    }

    boolean isRunning(int mode) {
        return !done[mode] && running == mode;
    }

    /** The mode that is still being worked on, the one a waiting person is waiting for. */
    int waitingFor() {
        boolean flatNext = done[NativePanorama.PANORAMA] || retrying && !done[NativePanorama.FLAT];
        return flatNext ? NativePanorama.FLAT : NativePanorama.PANORAMA;
    }

    boolean finished() {
        return done[0] && done[1] && !improving;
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
