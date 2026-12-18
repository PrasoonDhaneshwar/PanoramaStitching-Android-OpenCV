package com.prasoon.panoramastitching;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.view.Surface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Log;
import android.util.LruCache;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The photos of the panorama being made. Used from the main thread; lives as long as the process. */
final class Session {
    static final int MAX_PHOTOS = 30;

    static final class Shot {
        final int id;
        final File file;
        final GuideLogic.Cell cell;

        private Shot(int id, File file, GuideLogic.Cell cell) {
            this.id = id;
            this.file = file;
            this.cell = cell;
        }
    }

    private static Session instance;

    /** For slow work on the photos, one task at a time, off the main thread. */
    final ExecutorService background = Executors.newSingleThreadExecutor();

    final List<Shot> shots = new ArrayList<>();
    /** The screen orientation the camera is held to: free before the first photo, then the one it was in. */
    int orientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
    private final File directory;
    private int nextId;
    private int nextFile;
    private final LruCache<String, Bitmap> bitmaps = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    static Session get(Context context) {
        if (instance == null) {
            instance = new Session(context.getApplicationContext());
        }
        return instance;
    }

    private Session(Context context) {
        directory = new File(context.getCacheDir(), "captures");
        directory.mkdirs();
        File[] old = directory.listFiles();
        if (old != null) {
            for (File file : old) {
                file.delete();
            }
        }
    }

    /** Safe to call from any thread. */
    synchronized File newPhotoFile() {
        return new File(directory, "photo_" + (nextFile++) + ".jpg");
    }

    /** With photos taken, keeps the screen the way it was for the first one; with none, frees it again. */
    void lockOrientation(int displayRotation) {
        if (shots.isEmpty()) {
            orientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
        } else if (orientation == ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR) {
            switch (displayRotation) {
                case Surface.ROTATION_90:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
                    break;
                case Surface.ROTATION_180:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;
                    break;
                case Surface.ROTATION_270:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
                    break;
                default:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            }
        }
    }

    /** Whether the photos are wider than tall, judged by the first one. */
    boolean landscape() {
        if (shots.isEmpty()) {
            return false;
        }
        Bitmap first = bitmap(shots.get(0), 96);
        return first != null && first.getWidth() > first.getHeight();
    }

    Shot add(File file, GuideLogic.Cell cell) {
        Shot shot = new Shot(nextId++, file, cell);
        shots.add(shot);
        background.execute(() -> OverlapGuide.addReference(shot.id, file.getPath()));
        return shot;
    }

    /** Where a photo of unknown position goes: next to the last one. */
    GuideLogic.Cell nextCell() {
        if (shots.isEmpty()) {
            return new GuideLogic.Cell(0, 0);
        }
        return GuideLogic.cellFor(shots.get(shots.size() - 1).cell, 0.65f, 0, cells());
    }

    List<GuideLogic.Cell> cells() {
        List<GuideLogic.Cell> cells = new ArrayList<>();
        for (Shot shot : shots) {
            cells.add(shot.cell);
        }
        return cells;
    }

    Shot find(int id) {
        for (Shot shot : shots) {
            if (shot.id == id) {
                return shot;
            }
        }
        return null;
    }

    Shot at(int col, int row) {
        for (Shot shot : shots) {
            if (shot.cell.col == col && shot.cell.row == row) {
                return shot;
            }
        }
        return null;
    }

    void remove(Shot shot) {
        shots.remove(shot);
        background.execute(() -> {
            OverlapGuide.removeReference(shot.id);
            shot.file.delete();
        });
    }

    void clear() {
        orientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
        for (Shot shot : new ArrayList<>(shots)) {
            remove(shot);
        }
        bitmaps.evictAll();
    }

    String[] paths() {
        String[] paths = new String[shots.size()];
        for (int i = 0; i < paths.length; i++) {
            paths[i] = shots.get(i).file.getPath();
        }
        return paths;
    }

    /** The photo, upright and at least {@code size} pixels on its shorter side where it can be. */
    Bitmap bitmap(Shot shot, int size) {
        String key = shot.id + "@" + size;
        Bitmap cached = bitmaps.get(key);
        if (cached != null) {
            return cached;
        }
        Bitmap bitmap = decode(shot.file, size);
        if (bitmap != null) {
            bitmaps.put(key, bitmap);
        }
        return bitmap;
    }

    private static Bitmap decode(File file, int size) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        int shorter = Math.min(options.outWidth, options.outHeight);
        options.inSampleSize = 1;
        while (shorter / (options.inSampleSize * 2) >= size) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) {
            return null;
        }
        Matrix matrix = new Matrix();
        try {
            int orientation = new ExifInterface(file.getPath())
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
                matrix.postRotate(90);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                matrix.postRotate(180);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
                matrix.postRotate(270);
            }
        } catch (IOException e) {
            Log.w("Panorama", "No orientation in " + file, e);
        }
        return matrix.isIdentity() ? bitmap
                : Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }
}
