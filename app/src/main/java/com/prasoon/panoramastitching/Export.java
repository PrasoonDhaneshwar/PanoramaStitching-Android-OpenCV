package com.prasoon.panoramastitching;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Writes a result in the chosen format, turned as the user left it. Call off the main thread. */
final class Export {
    private Export() {
    }

    /** @return the file to hand to other apps, or null on failure */
    static File write(Context context, File result, int degrees, boolean png, int quality) {
        File directory = new File(context.getCacheDir(), "share");
        directory.mkdirs();
        File[] old = directory.listFiles();
        if (old != null) {
            for (File file : old) {
                file.delete();
            }
        }
        File file = new File(directory, "SuperPanorama_" + System.currentTimeMillis() + (png ? ".png" : ".jpg"));
        try (OutputStream out = new FileOutputStream(file)) {
            Bitmap bitmap = BitmapFactory.decodeFile(result.getPath());
            if (bitmap == null) {
                return null;
            }
            if (degrees != 0) {
                Matrix matrix = new Matrix();
                matrix.postRotate(degrees);
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            }
            boolean written = bitmap.compress(
                    png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, quality, out);
            bitmap.recycle();
            return written ? file : null;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.e("Panorama", "Could not write the picture", e);
            return null;
        }
    }

    /** Puts a copy into the shared Pictures folder. */
    static boolean toPictures(Context context, File image) {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, image.getName());
        values.put(MediaStore.Images.Media.MIME_TYPE, mimeType(image));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
        } else {
            File directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            directory.mkdirs();
            values.put(MediaStore.Images.Media.DATA, new File(directory, image.getName()).getPath());
        }
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return false;
            }
            try (InputStream in = new FileInputStream(image); OutputStream out = resolver.openOutputStream(uri)) {
                Files.copy(in, out);
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                MediaScannerConnection.scanFile(context,
                        new String[]{values.getAsString(MediaStore.Images.Media.DATA)}, null, null);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            Log.e("Panorama", "Could not save the picture", e);
            if (uri != null) {
                resolver.delete(uri, null, null);
            }
            return false;
        }
    }

    static String mimeType(File image) {
        return image.getName().endsWith(".png") ? "image/png" : "image/jpeg";
    }
}
