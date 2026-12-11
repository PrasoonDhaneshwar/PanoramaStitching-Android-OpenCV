package com.prasoon.panoramastitching;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.hardware.Camera;
import android.media.ExifInterface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("deprecation") // the camera screen is due to move to CameraX
public class PanoramaStitchingActivity extends AppCompatActivity {

    private static final String TAG = "Panorama";
    private static final int MAX_PHOTOS = 30;

    private SurfaceView mSurfaceView, mSurfaceViewOnTop; // Used to display the camera frame in UI
    private Camera mCam = null;
    private boolean isPreview; // Is the camera frame displaying?
    private boolean safeToTakePicture = true; // Is it safe to capture a picture?
    private boolean isProcessing = false; // Is a panorama being stitched?

    private ProgressDialog ringProgressDialog;

    private final List<File> photos = new ArrayList<>();
    private File photoDir;
    private int photoNumber;

    private final ActivityResultLauncher<PickVisualMediaRequest> picker = registerForActivityResult(
            new ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS), this::importPhotos);

    private final SurfaceHolder.Callback mSurfaceCallBack = new SurfaceHolder.Callback() {
        @Override
        public void surfaceCreated(@NonNull SurfaceHolder holder) {
            if (mCam == null) {
                return;
            }
            try {
                mCam.setPreviewDisplay(holder);
            } catch (IOException e) {
                Log.e(TAG, "No camera preview", e);
            }
        }

        @Override
        public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
            if (mCam == null) {
                return;
            }
            // Get the default parameters for Camera
            Camera.Parameters myParameters = mCam.getParameters();
            Camera.Size preview = largest(myParameters.getSupportedPreviewSizes());
            myParameters.setPreviewSize(preview.width, preview.height);
            Camera.Size picture = largest(myParameters.getSupportedPictureSizes());
            myParameters.setPictureSize(picture.width, picture.height);
            // Store pictures upright, as they are held
            myParameters.setRotation(90);

            mCam.setParameters(myParameters);
            // Rotate the display frame 90 degree to view in portrait mode
            mCam.setDisplayOrientation(90);
            mCam.startPreview();
            isPreview = true;
            safeToTakePicture = true;
        }

        @Override
        public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        }
    };

    private static Camera.Size largest(List<Camera.Size> sizes) {
        Camera.Size best = sizes.get(0);
        for (Camera.Size size : sizes) {
            if (size.width * size.height > best.width * best.height) {
                best = size;
            }
        }
        return best;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        photoDir = new File(getCacheDir(), "captures");
        photoDir.mkdirs();
        discardPhotos();

        mSurfaceView = findViewById(R.id.surfaceView);
        mSurfaceView.getHolder().addCallback(mSurfaceCallBack);

        mSurfaceViewOnTop = findViewById(R.id.surfaceViewOnTop);
        mSurfaceViewOnTop.setZOrderOnTop(true); // Always on top
        mSurfaceViewOnTop.getHolder().setFormat(PixelFormat.TRANSPARENT);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.controls), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, 0, bars.right, bars.bottom);
            return insets;
        });

        findViewById(R.id.capture).setOnClickListener(this::capture);
        findViewById(R.id.gallery).setOnClickListener(v -> {
            if (!isProcessing) {
                picker.launch(new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build());
            }
        });
        findViewById(R.id.save).setOnClickListener(v -> chooseMode());
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            mCam = Camera.open(0); // 0 for back camera
        } catch (RuntimeException e) {
            Log.e(TAG, "Camera not available", e);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mCam != null) {
            if (isPreview) {
                mCam.stopPreview();
            }
            mCam.release();
            mCam = null;
        }
        isPreview = false;
    }

    @Override
    protected void onDestroy() {
        if (ringProgressDialog != null) {
            ringProgressDialog.dismiss();
            ringProgressDialog = null;
        }
        super.onDestroy();
    }

    private File newPhotoFile() {
        return new File(photoDir, "photo_" + (photoNumber++) + ".jpg");
    }

    private void discardPhotos() {
        File[] files = photoDir.listFiles();
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
        photos.clear();
    }

    private void capture(View view) {
        if (mCam == null || !safeToTakePicture || isProcessing) {
            return;
        }
        if (photos.size() >= MAX_PHOTOS) {
            toast("That is the most photos one picture can use.");
            return;
        }
        // set the flag to false so we don't take 2 pictures at the same time
        safeToTakePicture = false;
        mCam.takePicture(null, null, (data, camera) -> {
            File file = newPhotoFile();
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(data);
                photos.add(file);
                showGhost(file);
                toast(photos.size() + " 📷");
            } catch (IOException e) {
                Log.e(TAG, "Could not keep the picture", e);
                toast("Picture not saved. Is the storage full?");
            }
            if (mCam != null) {
                mCam.startPreview();
                safeToTakePicture = true;
            }
        });
    }

    // Draws the right third of the last picture over the left of the preview, as an overlap guide
    private void showGhost(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null || mSurfaceView.getHeight() == 0) {
            return;
        }
        try {
            int orientation = new ExifInterface(file.getPath())
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            Matrix matrix = new Matrix();
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
                matrix.postRotate(90);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                matrix.postRotate(180);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
                matrix.postRotate(270);
            }
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        } catch (IOException e) {
            Log.w(TAG, "No orientation for the overlap guide", e);
        }

        Canvas canvas = mSurfaceViewOnTop.getHolder().lockCanvas(null);
        if (canvas == null) {
            return;
        }
        try {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            float scale = 1.0f * mSurfaceView.getHeight() / bitmap.getHeight();
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                    (int) (scale * bitmap.getWidth()), mSurfaceView.getHeight(), true);
            Paint paint = new Paint();
            paint.setAlpha(200);
            canvas.drawBitmap(scaled, -scaled.getWidth() * 2 / 3f, 0, paint);
        } finally {
            mSurfaceViewOnTop.getHolder().unlockCanvasAndPost(canvas);
        }
    }

    private void importPhotos(List<Uri> uris) {
        for (Uri uri : uris) {
            if (photos.size() >= MAX_PHOTOS) {
                break;
            }
            File file = newPhotoFile();
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(file)) {
                copy(in, out);
                photos.add(file);
            } catch (IOException | SecurityException e) {
                Log.e(TAG, "Could not read " + uri, e);
            }
        }
        if (!uris.isEmpty()) {
            toast(photos.size() + " 📷");
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[1 << 16];
        for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
            out.write(buffer, 0, n);
        }
    }

    private void chooseMode() {
        // Ignore taps while stitching or while a picture is still being taken
        if (isProcessing || !safeToTakePicture) {
            return;
        }
        if (photos.size() < 2) {
            toast("Capture at least two pictures.");
            return;
        }
        new AlertDialog.Builder(this)
                .setItems(new String[]{"▭  Flat", "↔  Panorama"}, (dialog, which) ->
                        stitch(which == 0 ? NativePanorama.FLAT : NativePanorama.PANORAMA))
                .show();
    }

    private void stitch(int mode) {
        isProcessing = true;
        // Stitching can take minutes; a sleeping screen would slow it down badly
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ringProgressDialog = ProgressDialog.show(this, "", "⏳", true);
        ringProgressDialog.setCancelable(false);

        // The worker thread gets its own copy of the list
        String[] paths = new String[photos.size()];
        for (int i = 0; i < paths.length; i++) {
            paths[i] = photos.get(i).getPath();
        }
        new Thread(() -> {
            File output = new File(getCacheDir(), "result.jpg");
            int used = NativePanorama.stitch(paths, output.getPath(), mode);
            Uri saved = used > 0 ? publish(output) : null;
            output.delete();
            runOnUiThread(() -> onProcessingFinished(saved, used, paths.length));
        }).start();
    }

    // Puts the result into the shared Pictures folder. Returns null on failure.
    private Uri publish(File image) {
        String name = "SuperPanorama_" + System.currentTimeMillis() + ".jpg";
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
        } else {
            File directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            directory.mkdirs();
            values.put(MediaStore.Images.Media.DATA, new File(directory, name).getPath());
        }
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return null;
            }
            try (InputStream in = new FileInputStream(image); OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("No output stream");
                }
                copy(in, out);
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                MediaScannerConnection.scanFile(this,
                        new String[]{values.getAsString(MediaStore.Images.Media.DATA)}, null, null);
            }
            return uri;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Could not save the picture", e);
            if (uri != null) {
                resolver.delete(uri, null, null);
            }
            return null;
        }
    }

    private void onProcessingFinished(Uri saved, int used, int total) {
        isProcessing = false;
        if (isDestroyed()) {
            return;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (ringProgressDialog != null) {
            ringProgressDialog.dismiss();
            ringProgressDialog = null;
        }
        if (saved != null) {
            discardPhotos();
            toast(used < total ? "Saved. " + (total - used) + " photos did not fit." : "Saved to Pictures.");
            try {
                startActivity(new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(saved, "image/jpeg")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (RuntimeException e) {
                Log.w(TAG, "No app to show the picture", e);
            }
        } else if (!isFinishing()) {
            // Keep the pictures unless the user chooses to start over
            new AlertDialog.Builder(this)
                    .setMessage("File NOT saved. Keep the captured pictures?")
                    .setPositiveButton("Keep", null)
                    .setNegativeButton("Discard", (dialog, which) -> discardPhotos())
                    .setCancelable(false)
                    .show();
        }
    }

    private void toast(String message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }
}
