package com.prasoon.panoramastitching;

import android.Manifest;
import android.animation.Animator;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.Window;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import android.hardware.camera2.CaptureRequest;
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Takes the photos, guided by how much the live view overlaps the ones already taken. */
public class CameraActivity extends AppCompatActivity {
    private static final String TAG = "Panorama";
    private static final long ANALYSIS_GAP_MS = 150;
    private static final long SLOW_HOLD_MS = 1500;
    /** About 23 degrees a second: faster than the green window can be caught. */
    private static final float TOO_FAST_RAD_PER_S = 0.4f;
    private static final long TIP_MS = 3500;

    private final GalleryImport gallery = new GalleryImport(this, R.id.undo);
    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), this::showCamera);

    private Session session;
    private ExecutorService analysisThread;
    private ImageCapture imageCapture;
    private Camera camera;
    private final MediaActionSound sounds = new MediaActionSound();
    private boolean cameraBound;
    private boolean capturing;
    private long lastAnalysis;

    private GuideLogic.Reading reading;   // what is on screen
    private GuideLogic.Reading pending;   // seen once, shown if the next frame agrees
    private GuideLogic.Reading latest;    // the newest measurement
    private float turnRate;              // how fast the phone is turning, rad/s, smoothed
    private SensorManager sensors;
    private final SensorEventListener gyro = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            // turning the camera sideways or up and down; rolling it does not matter
            float rate = (float) Math.hypot(event.values[0], event.values[1]);
            turnRate = 0.6f * turnRate + 0.4f * rate;
            if (turnRate > TOO_FAST_RAD_PER_S && !session.shots.isEmpty()) {
                showSlow(SLOW_HOLD_MS);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };
    private View orientHint;
    private int heldSideways = -1;   // how the phone is held: 1 sideways, 0 upright, -1 unclear
    private OrientationEventListener holding;
    private View slowCue;
    private final Runnable hideSlow = () -> slowCue.setVisibility(View.GONE);
    private GuideLogic.Cell retakeCell;   // set while a photo is being replaced
    private Session.Shot reviewed;
    private String ghostKey = "";
    private String look = "";
    private Animator badgeMotion;

    private PreviewView preview;
    private GuideOverlayView overlay;
    private GridMapView map;
    private ImageView badge;
    private View badgeCircle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // the camera is always dark, whatever the theme
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.onCreate(savedInstanceState);
        session = Session.get(this);
        // follows how the phone is held until the first photo; after that every photo is the same way up
        setRequestedOrientation(session.orientation);
        setContentView(R.layout.activity_camera);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        analysisThread = Executors.newSingleThreadExecutor();
        sounds.load(MediaActionSound.SHUTTER_CLICK);

        preview = findViewById(R.id.preview);
        // a texture, so that it composes with the views drawn over it
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        overlay = findViewById(R.id.overlay);
        map = findViewById(R.id.map);
        badge = findViewById(R.id.badge);
        badgeCircle = findViewById(R.id.badge_circle);
        slowCue = findViewById(R.id.slow);
        orientHint = findViewById(R.id.orient_hint);
        orientHint.setOnClickListener(v -> confirmDeleteAll());
        holding = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int degrees) {
                if (degrees < 0) {
                    return;
                }
                boolean sideways = (degrees >= 60 && degrees <= 120) || (degrees >= 240 && degrees <= 300);
                boolean upright = degrees <= 30 || degrees >= 330 || (degrees >= 150 && degrees <= 210);
                if (sideways || upright) {
                    heldSideways = sideways ? 1 : 0;
                    updateOrientHint();
                }
            }
        };
        com.prasoon.panoramastitching.Settings settings = new com.prasoon.panoramastitching.Settings(this);
        if (!settings.slowTipSeen()) {
            settings.setSlowTipSeen();
            showSlow(TIP_MS);
        }

        findViewById(R.id.close).setOnClickListener(v -> close());
        findViewById(R.id.start_over).setOnClickListener(v -> confirmDeleteAll());
        findViewById(R.id.denied_close).setOnClickListener(v -> finish());
        findViewById(R.id.shutter).setOnClickListener(v -> capture());
        findViewById(R.id.undo).setOnClickListener(v -> {
            if (session.shots.isEmpty()) {
                gallery.pick();
            } else if (!capturing) {
                session.remove(session.shots.get(session.shots.size() - 1));
                photosChanged();
            }
        });
        findViewById(R.id.stitch).setOnClickListener(v -> {
            if (session.shots.size() >= 2 && !capturing) {
                startActivity(new Intent(this, ResultActivity.class));
            }
        });
        findViewById(R.id.review_close).setOnClickListener(v -> review(null));
        findViewById(R.id.review_delete).setOnClickListener(v -> {
            session.remove(reviewed);
            review(null);
            photosChanged();
        });
        findViewById(R.id.review_retake).setOnClickListener(v -> {
            retakeCell = reviewed.cell;
            session.remove(reviewed);
            review(null);
            photosChanged();
        });
        findViewById(R.id.allow).setOnClickListener(v -> startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))));

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (reviewed != null) {
                    review(null);
                } else {
                    close();
                }
            }
        });

        if (!hasCameraPermission() && savedInstanceState == null) {
            permission.launch(Manifest.permission.CAMERA);
        }
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onResume() {
        super.onResume();
        // also covers a denial whose result callback did not reach showCamera (seen on Android 6)
        showCamera(hasCameraPermission());
        photosChanged();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        Sensor gyroscope = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyroscope != null) {
            sensors.registerListener(gyro, gyroscope, SensorManager.SENSOR_DELAY_GAME);
        }
        if (holding.canDetectOrientation()) {
            holding.enable();
        }
    }

    @Override
    protected void onPause() {
        if (sensors != null) {
            sensors.unregisterListener(gyro);
        }
        holding.disable();
        turnRate = 0;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        analysisThread.shutdown();
        sounds.release();
        super.onDestroy();
    }

    private void showCamera(boolean granted) {
        findViewById(R.id.denied).setVisibility(granted ? View.GONE : View.VISIBLE);
        if (!granted || cameraBound) {
            return;
        }
        cameraBound = true;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                bind(future.get());
            } catch (Exception e) {
                Log.e(TAG, "Camera not available", e);
                cameraBound = false;
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bind(ProcessCameraProvider provider) {
        // preview, photos and analysis share the sensor's 4:3, so what is seen is what is matched
        ResolutionSelector fourThree = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build();
        // photos and guide frames come out the way up the screen shows them
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        Preview previewCase = new Preview.Builder()
                .setResolutionSelector(fourThree)
                .setTargetRotation(rotation)
                .build();
        previewCase.setSurfaceProvider(preview.getSurfaceProvider());
        imageCapture = new ImageCapture.Builder()
                .setResolutionSelector(fourThree)
                .setTargetRotation(rotation)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build();
        ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setResolutionSelector(new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build())
                .setTargetRotation(rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        analysis.setAnalyzer(analysisThread, this::analyze);
        provider.unbindAll();
        camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewCase, imageCapture, analysis);
        holdLook();
    }

    private void analyze(@NonNull ImageProxy image) {
        try {
            long now = SystemClock.elapsedRealtime();
            if (now - lastAnalysis < ANALYSIS_GAP_MS) {
                return;
            }
            lastAnalysis = now;
            ImageProxy.PlaneProxy plane = image.getPlanes()[0];
            float[] match = OverlapGuide.match(plane.getBuffer(), image.getWidth(), image.getHeight(),
                    plane.getRowStride(), image.getImageInfo().getRotationDegrees());
            runOnUiThread(() -> measured(match));
        } finally {
            image.close();
        }
    }

    private void measured(float[] match) {
        if (isDestroyed()) {
            return;
        }
        latest = GuideLogic.read(match, session.shots.size(), latest);
        // one odd frame must not make the guide flicker
        if (reading == null || latest.sameLook(reading) || latest.sameLook(pending)) {
            reading = latest;
            pending = null;
            render();
        } else {
            pending = latest;
        }
    }

    /** Says so when the phone is turned the other way from the photos taken, and offers to start over. */
    private void updateOrientHint() {
        boolean photosSideways = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean differs = !session.shots.isEmpty() && heldSideways >= 0 && (heldSideways == 1) != photosSideways;
        if (differs) {
            ((TextView) orientHint).setText(photosSideways ? R.string.hint_turn_landscape : R.string.hint_turn_portrait);
        }
        orientHint.setVisibility(differs ? View.VISIBLE : View.GONE);
    }

    /**
     * With photos taken, white balance stays as it was for the first, so that the photos
     * do not show as patches of another colour where they join. Exposure is left free, as a locked one
     * comes out too dark or bright for a scene that changes; the stitcher levels the photos instead.
     */
    @androidx.annotation.OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void holdLook() {
        if (camera == null) {
            return;
        }
        Camera2CameraControl control = Camera2CameraControl.from(camera.getCameraControl());
        if (session.shots.isEmpty()) {
            control.clearCaptureRequestOptions();
        } else {
            control.setCaptureRequestOptions(new CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
                    .build());
        }
    }

    private void showSlow(long millis) {
        slowCue.setVisibility(View.VISIBLE);
        slowCue.removeCallbacks(hideSlow);
        slowCue.postDelayed(hideSlow, millis);
    }

    private void photosChanged() {
        latest = session.shots.isEmpty() ? GuideLogic.read(new float[]{0}, 0, null) : null;
        reading = latest;
        pending = null;
        ghostKey = "";
        overlay.setGhosts(Collections.emptyList());
        render();

        int count = session.shots.size();
        session.lockOrientation(getWindowManager().getDefaultDisplay().getRotation());
        updateOrientHint();
        holdLook();
        setRequestedOrientation(session.orientation);
        ImageButton undo = findViewById(R.id.undo);
        undo.setImageResource(count == 0 ? R.drawable.ic_gallery : R.drawable.ic_undo);
        undo.setContentDescription(getString(count == 0 ? R.string.cd_gallery : R.string.cd_undo));
        ((TextView) findViewById(R.id.undo_label)).setText(count == 0 ? R.string.label_gallery : R.string.label_undo);
        findViewById(R.id.start_over).setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        ImageButton stitch = findViewById(R.id.stitch);
        stitch.setEnabled(count >= 2);
        stitch.setBackgroundResource(count >= 2 ? R.drawable.round_accent : R.drawable.round_surface);
        stitch.setImageTintList(getColorStateList(count >= 2 ? R.color.on_color : R.color.mute));
        stitch.setAlpha(count >= 2 ? 1f : 0.6f);
    }

    /** Draws the guide state, ghosts and map. */
    private void render() {
        // right after a photo, before the first frame has been matched against it
        GuideLogic.State state = reading == null ? GuideLogic.State.TAKEN : reading.state;
        GuideLogic.Direction direction = reading == null ? null : reading.direction;
        if (state == GuideLogic.State.GOOD) {
            direction = null;
        }

        int color = R.color.red;
        int icon = R.drawable.ic_move;
        int circle = R.drawable.round_red;
        int tint = R.color.on_color;
        String words;
        switch (state) {
            case FIRST:
                color = 0;
                circle = R.drawable.round_scrim;
                tint = R.color.ink;
                words = getString(R.string.guide_first);
                break;
            case TAKEN:
                color = R.color.accent;
                circle = R.drawable.round_accent;
                words = getString(R.string.guide_taken);
                break;
            case KEEP:
            case BACK:
                // amber while on the way, red only after going too far
                if (state == GuideLogic.State.KEEP) {
                    color = R.color.accent;
                    circle = R.drawable.round_accent;
                }
                icon = R.drawable.ic_chevrons;
                int[] names = {R.string.dir_right, R.string.dir_down, R.string.dir_left, R.string.dir_up};
                words = getString(state == GuideLogic.State.KEEP ? R.string.guide_keep : R.string.guide_back,
                        getString(names[direction.ordinal()]));
                break;
            case GOOD:
                color = R.color.green;
                icon = R.drawable.ic_check;
                circle = R.drawable.round_green;
                words = getString(R.string.guide_good);
                break;
            default:
                color = R.color.unsure;
                icon = R.drawable.ic_unknown;
                circle = R.drawable.round_unsure;
                words = getString(R.string.guide_unsure);
                break;
        }

        // the badge only changes with the state, so that its animation runs smoothly
        String next = state + "/" + direction;
        if (!next.equals(look)) {
            look = next;
            if (badgeMotion != null) {
                badgeMotion.cancel();
                badgeMotion = null;
            }
            badge.setTranslationX(0);
            badge.setTranslationY(0);
            badge.setAlpha(1f);
            badgeCircle.setScaleX(1f);
            badgeCircle.setScaleY(1f);
            badge.setImageResource(icon);
            badge.setImageTintList(getColorStateList(tint));
            badge.setRotation(direction == null ? 0 : direction.degrees);
            badgeCircle.setBackgroundResource(circle);
            badgeCircle.setContentDescription(words);
            if (direction != null) {
                float d = Ui.dp(this, 14);
                badgeMotion = Ui.slide(badge, direction.x * d, direction.y * d);
            } else if (state != GuideLogic.State.UNSURE) {
                badgeMotion = Ui.pulse(badgeCircle);
            }
        }

        overlay.show(color == 0 ? 0 : getColor(color), state == GuideLogic.State.UNSURE);
        ((ImageButton) findViewById(R.id.shutter)).setImageTintList(
                getColorStateList(state == GuideLogic.State.GOOD ? R.color.green : R.color.ink));

        Session.Shot from = reading == null || reading.referenceId < 0 ? null : session.find(reading.referenceId);
        float liveCol = Float.NaN, liveRow = Float.NaN;
        if (retakeCell != null) {
            liveCol = retakeCell.col;
            liveRow = retakeCell.row;
        } else if (from != null) {
            liveCol = from.cell.col + clamp(reading.dx / (1 - GuideLogic.TARGET_OVERLAP));
            liveRow = from.cell.row + clamp(reading.dy / (1 - GuideLogic.TARGET_OVERLAP));
        } else if (session.shots.isEmpty()) {
            liveCol = 0;
            liveRow = 0;
        }
        map.show(session, liveCol, liveRow, getColor(color == 0 ? R.color.ink : color), null, this::review);
        showGhosts(from, state);
    }

    private static float clamp(float cells) {
        return Math.max(-1.5f, Math.min(1.5f, cells));
    }

    // Faded edges of the photos next to the place the camera is heading for
    private void showGhosts(Session.Shot from, GuideLogic.State state) {
        GuideLogic.Cell target = retakeCell;
        if (target == null && from != null && state != GuideLogic.State.TAKEN) {
            target = GuideLogic.neighbour(from.cell, reading.dx, reading.dy);
        }
        // when the view cannot be judged, the last ghosts stay as a hint
        if (target == null && state == GuideLogic.State.UNSURE) {
            return;
        }
        StringBuilder key = new StringBuilder();
        List<GuideOverlayView.Ghost> ghosts = new ArrayList<>();
        for (GuideLogic.Direction side : GuideLogic.Direction.values()) {
            Session.Shot neighbour = target == null ? null : session.at(target.col + side.x, target.row + side.y);
            Bitmap photo = neighbour == null ? null : session.bitmap(neighbour, 480);
            if (photo != null) {
                ghosts.add(new GuideOverlayView.Ghost(photo, side));
                key.append(neighbour.id).append(side);
            }
        }
        if (!key.toString().equals(ghostKey)) {
            ghostKey = key.toString();
            overlay.setGhosts(ghosts);
        }
    }

    private void capture() {
        if (imageCapture == null || capturing || reviewed != null) {
            return;
        }
        if (session.shots.size() >= Session.MAX_PHOTOS) {
            Ui.shake(findViewById(R.id.shutter));
            return;
        }
        capturing = true;
        // where the camera pointed when the button was pressed
        GuideLogic.Reading at = latest;
        sounds.play(MediaActionSound.SHUTTER_CLICK);
        File file = session.newPhotoFile();
        imageCapture.takePicture(new ImageCapture.OutputFileOptions.Builder(file).build(),
                ContextCompat.getMainExecutor(this), new ImageCapture.OnImageSavedCallback() {
                    @Override
                    public void onImageSaved(@NonNull ImageCapture.OutputFileResults results) {
                        capturing = false;
                        Session.Shot from = at == null || at.referenceId < 0 ? null : session.find(at.referenceId);
                        GuideLogic.Cell cell = retakeCell != null ? retakeCell
                                : from != null ? GuideLogic.cellFor(from.cell, at.dx, at.dy, session.cells())
                                : session.nextCell();
                        retakeCell = null;
                        session.add(file, cell);
                        if (!isDestroyed()) {
                            flash();
                            photosChanged();
                        }
                    }

                    @Override
                    public void onError(@NonNull ImageCaptureException e) {
                        capturing = false;
                        Log.e(TAG, "Picture not saved", e);
                        file.delete();
                        Ui.shake(findViewById(R.id.shutter));
                    }
                });
    }

    private void flash() {
        View flash = findViewById(R.id.flash);
        flash.setAlpha(0.8f);
        flash.animate().alpha(0f).setDuration(250);
    }

    /** Opens the delete-or-retake view for a photo, or closes it. */
    private void review(Session.Shot shot) {
        reviewed = shot;
        findViewById(R.id.review).setVisibility(shot == null ? View.GONE : View.VISIBLE);
        if (shot != null) {
            ((ImageView) findViewById(R.id.review_photo)).setImageBitmap(session.bitmap(shot, 720));
            GridMapView reviewMap = findViewById(R.id.review_map);
            reviewMap.post(() -> reviewMap.show(session, Float.NaN, Float.NaN, 0, reviewed, this::review));
        }
    }

    private void close() {
        if (session.shots.isEmpty()) {
            finish();
            return;
        }
        Dialog dialog = dialog(R.string.title_keep);
        dialog.findViewById(R.id.discard).setOnClickListener(v -> {
            dialog.dismiss();
            session.clear();
            finish();
        });
        dialog.findViewById(R.id.keep).setOnClickListener(v -> {
            dialog.dismiss();
            finish();
        });
        dialog.show();
    }

    /** Asks before throwing away every photo taken so far, and stays on the camera. */
    private void confirmDeleteAll() {
        if (capturing || session.shots.isEmpty()) {
            return;
        }
        Dialog dialog = dialog(R.string.title_delete_all);
        ((TextView) dialog.findViewById(R.id.discard_label)).setText(R.string.label_delete_all);
        ((TextView) dialog.findViewById(R.id.keep_label)).setText(R.string.label_cancel);
        ImageButton cancel = dialog.findViewById(R.id.keep);
        cancel.setImageResource(R.drawable.ic_close);
        cancel.setBackgroundResource(R.drawable.round_scrim);
        cancel.setImageTintList(getColorStateList(R.color.ink));
        cancel.setContentDescription(getString(R.string.label_cancel));
        dialog.findViewById(R.id.discard).setOnClickListener(v -> {
            dialog.dismiss();
            retakeCell = null;
            session.clear();
            photosChanged();
        });
        cancel.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private Dialog dialog(int title) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_keep);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        ((TextView) dialog.findViewById(R.id.dialog_title)).setText(title);
        return dialog;
    }
}
