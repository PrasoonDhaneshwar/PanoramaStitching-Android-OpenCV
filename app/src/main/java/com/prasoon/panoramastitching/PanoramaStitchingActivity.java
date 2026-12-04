package com.prasoon.panoramastitching;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.hardware.Camera;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.highgui.Highgui;
//import org.opencv.imgcodecs.Imgcodecs;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static android.hardware.Camera.open;

public class PanoramaStitchingActivity extends AppCompatActivity {

    static {
        System.loadLibrary("MyLibs");
        System.loadLibrary("opencv_java");
    }

    private TextView mTextViewJni;

    private Button captureBtn, saveBtn; // Capture and Save Button
    private SurfaceView mSurfaceView, mSurfaceViewOnTop; // Used to display the camera frame in UI
    private Camera mCam = null;
    private boolean isPreview; // Is the camera frame displaying?
    private boolean safeToTakePicture = true; // Is it safe to capture a picture?
    private boolean isProcessing = false; // Is a panorama being stitched?

    ProgressDialog ringProgressDialog;


    SurfaceHolder.Callback mSurfaceCallBack = new SurfaceHolder.Callback() {
        @Override
        public void surfaceCreated(@NonNull SurfaceHolder holder) {
            try {
                mCam.setPreviewDisplay(holder);
            } catch (IOException e) {

            }
        }

        @Override
        public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
            // Get the default parameters for Camera
            Camera.Parameters myParameters = mCam.getParameters();
            // Select the best preview size
            Camera.Size myBestSize = getBestPreviewSize(myParameters);
            if (myBestSize != null) {
                // Set the preview size
                myParameters.setPreviewSize(myBestSize.width, myBestSize.height);

                // Set the parameters to the camera
                mCam.setParameters(myParameters);
                // Rotate the display frame 90 degree to view in portrait mode
                mCam.setDisplayOrientation(90);
                // Start the preview
                isPreview = true;
            }
            // Extra added to avoid camera error
            mCam.startPreview();
            safeToTakePicture = true;
        }

        @Override
        public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        }
    };

    private Camera.Size getBestPreviewSize(Camera.Parameters parameters) {
        List<Camera.Size> sizeList = parameters.getSupportedPreviewSizes();
        Camera.Size bestSize = sizeList.get(0);

        for (int i = 1; i < sizeList.size(); i++) {
            if ((sizeList.get(i).width * sizeList.get(i).height) > (bestSize.width * bestSize.height)) {
                bestSize = sizeList.get(i);
            }
        }
        return bestSize;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mCam = open(0); // 0 for back camera
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isPreview) {
            mCam.stopPreview();
        }
        mCam.release();
        mCam = null;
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

    // Must be called on the UI thread, like every other access to the list
    private void discardImages(List<Mat> images) {
        for (Mat image : images) {
            image.release();
        }
        images.clear();
    }

    // Stitches the images and writes the panorama. Returns the file name, or null on failure.
    private String stitchAndSave(List<Mat> images) {
        Mat result = new Mat();
        try {
            // Create a long array to store all image address
            long[] addresses = new long[images.size()];
            for (int i = 0; i < addresses.length; i++) {
                addresses[i] = images.get(i).getNativeObjAddr();
            }

            // Call the OpenCV C++ code to perform stitching process
            int ret = NativePanorama.processPanorama(addresses, result.getNativeObjAddr());
            Log.i("Panorama", "ret " + ret);
            if (ret != 1) {
                return null;
            }

            // Save the image to external storage
            File directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            directory.mkdirs();
            String fileName = directory + "/openCV_" + System.currentTimeMillis() + ".png";
            if (!Highgui.imwrite(fileName, result)) {
                Log.i("Panorama", "Fail writing image to external storage " + fileName);
                return null;
            }
            Log.i("Panorama", "SUCCESS writing image to external storage " + fileName);
            return fileName;
        } catch (Exception | OutOfMemoryError e) {
            Log.e("Panorama", "Stitching failed", e);
            return null;
        } finally {
            result.release();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // mTextViewJni = findViewById(R.id.textViewJni);
        // mTextViewJni.setText(NativePanorama.getMessageFromJni());

        isPreview = false;
        mSurfaceView = findViewById(R.id.surfaceView);
        mSurfaceView.getHolder().addCallback(mSurfaceCallBack);

        mSurfaceViewOnTop = findViewById(R.id.surfaceViewOnTop);
        mSurfaceViewOnTop.setZOrderOnTop(true); // Always on top
        mSurfaceViewOnTop.getHolder().setFormat(PixelFormat.TRANSPARENT);

        List<Mat> listImage = new ArrayList<>();

        captureBtn = findViewById(R.id.capture);


        Camera.PictureCallback jpegCallback = new Camera.PictureCallback() {
            @Override
            public void onPictureTaken(byte[] data, Camera camera) {
                // decode the byte array to a bitmap
                Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);

                // Extra maybe added to avoid camera error
                //camera.startPreview();
                // Rotate the picture to fit portrait mode
                Matrix matrix = new Matrix();
                matrix.postRotate(90);
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(),
                        bitmap.getHeight(), matrix, false);

                // TODO: Save the image to a list to pass them to OpenCV method
                Mat mat = new Mat();
                Bitmap bmp32 = bitmap.copy(Bitmap.Config.ARGB_8888, true);

                Utils.bitmapToMat(bmp32, mat);
                listImage.add(mat);

                Canvas canvas = null;
                try {
                    canvas = mSurfaceViewOnTop.getHolder().lockCanvas(null);
                    synchronized (mSurfaceViewOnTop.getHolder()) {
                        // Clear canvas
                        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);

                        // Scale the image to fit the SurfaceView
                        float scale = 1.0f * mSurfaceView.getHeight() / bitmap.getHeight();
                        Bitmap scaleImage = Bitmap.createScaledBitmap(bitmap,
                                (int) (scale * bitmap.getWidth()), mSurfaceView.getHeight(), false);

                        Paint paint = new Paint();
                        // Set the opacity of the image
                        paint.setAlpha(200);

                        // Draw the image with an offset so we only see one third of the image.
                        canvas.drawBitmap(scaleImage, -scaleImage.getWidth() * 2 / 3, 0, paint);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    if (canvas != null) {
                        mSurfaceViewOnTop.getHolder().unlockCanvasAndPost(canvas);
                    }
                }
                if (mCam != null) {
                    mCam.startPreview();
                    safeToTakePicture = true;
                }
            }
        };

        View.OnClickListener captureOnClickLister = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mCam != null && safeToTakePicture && !isProcessing) {
                    // set the flag to false so we don't take 2 pictures at the same time
                    safeToTakePicture = false;
                    mCam.takePicture(null, null, jpegCallback);
                }
            }
        };
        captureBtn.setOnClickListener(captureOnClickLister);


        saveBtn = findViewById(R.id.save);
        View.OnClickListener saveOnClickListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Ignore taps while stitching or while a picture is still being taken
                if (mCam == null || isProcessing || !safeToTakePicture) {
                    return;
                }
                if (listImage.size() < 2) {
                    Toast.makeText(getApplicationContext(), "Capture at least two pictures.", Toast.LENGTH_SHORT).show();
                    return;
                }
                isProcessing = true;
                mCam.stopPreview();
                ringProgressDialog = ProgressDialog.show(PanoramaStitchingActivity.this, "", "Panorama", true);
                ringProgressDialog.setCancelable(false);

                // The worker thread gets its own copy of the list
                List<Mat> images = new ArrayList<>(listImage);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String fileName = stitchAndSave(images);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                onProcessingFinished(fileName);
                            }
                        });
                    }
                }).start();
            }

            private void onProcessingFinished(String fileName) {
                isProcessing = false;
                if (isDestroyed()) {
                    return;
                }
                if (ringProgressDialog != null) {
                    ringProgressDialog.dismiss();
                    ringProgressDialog = null;
                }
                // The camera is null if the app is in the background
                if (mCam != null) {
                    mCam.startPreview();
                    safeToTakePicture = true;
                }
                if (fileName != null) {
                    discardImages(listImage);
                    Toast.makeText(getApplicationContext(), "File saved at: " + fileName, Toast.LENGTH_LONG).show();
                } else if (!isFinishing()) {
                    // Keep the pictures unless the user chooses to start over
                    new AlertDialog.Builder(PanoramaStitchingActivity.this)
                            .setMessage("File NOT saved. Keep the captured pictures?")
                            .setPositiveButton("Keep", null)
                            .setNegativeButton("Discard", (dialog, which) -> discardImages(listImage))
                            .setCancelable(false)
                            .show();
                }
            }
        };
        saveBtn.setOnClickListener(saveOnClickListener);
    }
}
