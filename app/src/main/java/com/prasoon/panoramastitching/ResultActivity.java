package com.prasoon.panoramastitching;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import androidx.core.util.Consumer;

/** Shows the stitching, then Panorama and Flat of the same photos to choose, save and share. */
public class ResultActivity extends AppCompatActivity {
    private static final int[] CARDS = {R.id.card_panorama, R.id.card_flat};
    private static final int[] THUMBS = {R.id.thumb_panorama, R.id.thumb_flat};
    private static final int[] WAITS = {R.id.wait_panorama, R.id.wait_flat};
    private static final int[] FAILS = {R.id.fail_panorama, R.id.fail_flat};

    private final GalleryImport gallery = new GalleryImport(this, R.id.edit_photos);
    private final ActivityResultLauncher<String> storage = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    save();
                } else {
                    failedToWrite();
                    Toast.makeText(this, R.string.storage_denied, Toast.LENGTH_LONG).show();
                }
            });
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final Bitmap[] previews = new Bitmap[2];

    private Session session;
    private Settings settings;
    private StitchJob job;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable moveBars = new Runnable() {
        @Override
        public void run() {
            showProgress();
            if (job != null && !job.finished()) {
                handler.postDelayed(this, 200);
            }
        }
    };
    private int selected = -1;
    private boolean chosenByUser;
    private int degrees;
    private boolean busy, saved;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_result);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        session = Session.get(this);
        settings = new Settings(this);

        findViewById(R.id.cancel).setOnClickListener(v -> finish());
        findViewById(R.id.back).setOnClickListener(v -> finish());
        findViewById(R.id.failed_back).setOnClickListener(v -> finish());
        findViewById(R.id.fresh).setOnClickListener(v -> startOver());
        findViewById(R.id.retake_all).setOnClickListener(v -> startOver());
        findViewById(R.id.edit_photos).setOnClickListener(v -> gallery.pick());
        findViewById(R.id.rotate).setOnClickListener(v -> {
            degrees = (degrees + 90) % 360;
            saved = false;
            render();
        });
        for (int mode : StitchJob.MODES) {
            findViewById(CARDS[mode]).setOnClickListener(v -> {
                if (job.result[mode] != null) {
                    chosenByUser = true;
                    select(mode);
                }
            });
        }
        findViewById(R.id.save).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && ContextCompat.checkSelfPermission(this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            } else {
                save();
            }
        });
        findViewById(R.id.share).setOnClickListener(v -> export(this::share));

        if (session.shots.size() < 2) {
            // nothing to stitch, as after the system restarted the app
            finish();
            return;
        }
        start();
    }

    // A new gallery pick while this screen is open brings it back to the front with new photos
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        job.cancel();
        start();
    }

    private void start() {
        selected = -1;
        chosenByUser = false;
        degrees = 0;
        saved = false;
        previews[0] = previews[1] = null;
        // Stitching can take minutes; a sleeping screen would slow it down badly
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        animateTiles();
        ((TextView) findViewById(R.id.stitching_text)).setText(
                getResources().getQuantityString(R.plurals.stitching, session.shots.size(), session.shots.size()));
        job = new StitchJob(this, session.paths(), settings.autoCrop());
        job.listen(this::stitched);
        Arrays.fill(shown, 0);
        waitingOn = -1;
        render();
        handler.removeCallbacks(moveBars);
        handler.post(moveBars);
    }

    // What the bars show: the wait screen, Panorama, Flat
    private final float[] shown = new float[3];
    private int waitingOn = -1; // the mode the wait screen's bar is following
    private float waitingFrom; // and where that bar stood when it began to

    /**
     * Moves a bar towards the real figure, and creeps on a little while a long step reports nothing,
     * so that it never stands still for long or goes back.
     */
    private int advance(int bar, float real, boolean working) {
        float next = Math.max(shown[bar], real);
        if (working) {
            next += Math.max(0, Math.min(real + 30, 99) - next) * 0.015f;
        }
        shown[bar] = next;
        return (int) next;
    }

    private void showProgress() {
        // Panorama comes first. If it fails, the wait screen's bar carries on from there with Flat.
        int working = job.waitingFor();
        if (working != waitingOn) {
            waitingOn = working;
            waitingFrom = shown[0];
        }
        float overall = waitingFrom + (100 - waitingFrom) * job.percent(working) / 100;
        int waiting = advance(0, overall, !job.finished());
        ((TextView) findViewById(R.id.progress_text)).setText(getString(R.string.percent, waiting));
        ((ProgressBar) findViewById(R.id.progress_bar)).setProgress(waiting);
        int[] texts = {R.id.pct_panorama, R.id.pct_flat};
        int[] bars = {R.id.bar_panorama, R.id.bar_flat};
        for (int mode : StitchJob.MODES) {
            int percent = advance(mode + 1, job.percent(mode), job.isRunning(mode));
            ((TextView) findViewById(texts[mode])).setText(getString(R.string.percent, percent));
            ((ProgressBar) findViewById(bars[mode])).setProgress(percent);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(moveBars);
        if (job != null) {
            job.cancel();
        }
        files.shutdown();
        super.onDestroy();
    }

    private void startOver() {
        session.clear();
        startActivity(new Intent(this, CameraActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    private void stitched() {
        if (job.replaced) {
            // the larger Panorama takes the place of the first one
            job.replaced = false;
            previews[NativePanorama.PANORAMA] = decodeSmall(job.result[NativePanorama.PANORAMA],
                    job.detail > 0 ? 3200 : 2000);
            if (selected == NativePanorama.PANORAMA) {
                saved = false;
            }
        }
        for (int mode : StitchJob.MODES) {
            if (job.result[mode] != null && previews[mode] == null) {
                previews[mode] = decodeSmall(job.result[mode], job.detail > 0 ? 3200 : 2000);
            }
        }
        // The first picture stays on screen unless the other one fits more of the photos
        if (!chosenByUser) {
            for (int mode : StitchJob.MODES) {
                if (previews[mode] != null && (selected < 0 || job.used[mode] > job.used[selected])) {
                    select(mode);
                }
            }
        }
        if (job.finished()) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        render();
    }

    private static Bitmap decodeSmall(File file, int longest) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > longest) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    private void select(int mode) {
        if (selected != mode) {
            selected = mode;
            degrees = 0;
            saved = false;
        }
        render();
    }

    private void render() {
        boolean failed = job.allFailed();
        boolean ready = selected >= 0;
        show(R.id.stitching, !ready && !failed);
        show(R.id.result, ready);
        show(R.id.failed, failed);
        if (failed) {
            Ui.drift(findViewById(R.id.failed_overlap), 0, 0, -Ui.dp(this, 14), 0);
        }
        if (!ready) {
            return;
        }

        Bitmap bitmap = previews[selected];
        if (degrees != 0) {
            Matrix matrix = new Matrix();
            matrix.postRotate(degrees);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        }
        ((ImageView) findViewById(R.id.picture)).setImageBitmap(bitmap);

        for (int mode : StitchJob.MODES) {
            View card = findViewById(CARDS[mode]);
            card.setBackgroundResource(mode == selected ? R.drawable.card_selected : R.drawable.card);
            card.setSelected(mode == selected);
            card.setEnabled(job.result[mode] != null);
            ((ImageView) findViewById(THUMBS[mode])).setImageBitmap(previews[mode]);
            show(WAITS[mode], !job.done[mode]);
            show(FAILS[mode], job.done[mode] && job.result[mode] == null);
        }


        // some photos may not have fitted
        TextView left = findViewById(R.id.left_out);
        int used = job.used[selected];
        show(R.id.left_out, used < job.total());
        left.setText(getString(R.string.cd_left_out, used, job.total()));
        left.setContentDescription(getString(R.string.cd_left_out, used, job.total()));

        TextView save = findViewById(R.id.save);
        save.setCompoundDrawablesRelativeWithIntrinsicBounds(
                saved ? R.drawable.ic_check : R.drawable.ic_save, 0, 0, 0);
        save.setText(saved ? R.string.cd_saved : R.string.label_save);
        save.setBackgroundResource(saved ? R.drawable.pill_green : R.drawable.pill_accent);
        save.setContentDescription(getString(saved ? R.string.cd_saved : R.string.cd_save));
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** The photos, laid out as taken, closing in on each other and parting again. */
    private void animateTiles() {
        FrameLayout tiles = findViewById(R.id.tiles);
        tiles.removeAllViews();
        boolean wide = session.landscape();
        int width = Ui.dp(this, wide ? 122 : 96), height = Ui.dp(this, wide ? 96 : 122);
        int stepX = width + Ui.dp(this, 4), stepY = height + Ui.dp(this, 6);
        int minCol = Integer.MAX_VALUE, minRow = Integer.MAX_VALUE;
        int maxCol = Integer.MIN_VALUE, maxRow = Integer.MIN_VALUE;
        for (Session.Shot shot : session.shots) {
            minCol = Math.min(minCol, shot.cell.col);
            minRow = Math.min(minRow, shot.cell.row);
            maxCol = Math.max(maxCol, shot.cell.col);
            maxRow = Math.max(maxRow, shot.cell.row);
        }
        float middleX = (maxCol - minCol) / 2f, middleY = (maxRow - minRow) / 2f;
        for (Session.Shot shot : session.shots) {
            ImageView tile = new ImageView(this);
            tile.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.setImageBitmap(session.bitmap(shot, height));
            tile.setBackgroundColor(getColor(R.color.ink));
            int border = Ui.dp(this, 3);
            tile.setPadding(border, border, border, border);
            tile.setAlpha(0.92f);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
            int col = shot.cell.col - minCol, row = shot.cell.row - minRow;
            params.leftMargin = col * stepX;
            params.topMargin = row * stepY;
            tiles.addView(tile, params);
            float x = Math.signum(col - middleX) * Ui.dp(this, 18);
            float y = Math.signum(row - middleY) * Ui.dp(this, 14);
            Ui.drift(tile, x, y, -x / 2, -y / 2);
        }
        int gridWidth = (maxCol - minCol) * stepX + width;
        int gridHeight = (maxRow - minRow) * stepY + height;
        tiles.getLayoutParams().width = gridWidth;
        tiles.getLayoutParams().height = gridHeight;
        float scale = Math.min(1f, Math.min((float) Ui.dp(this, 300) / gridWidth,
                (float) Ui.dp(this, 380) / gridHeight));
        tiles.setScaleX(scale);
        tiles.setScaleY(scale);
        tiles.requestLayout();
    }

    /** Writes the chosen picture in the background, then hands it to {@code then}. */
    private void export(Consumer<File> then) {
        if (busy || selected < 0) {
            return;
        }
        busy = true;
        File result = job.result[selected];
        int turn = degrees;
        boolean png = settings.png();
        int quality = settings.quality();
        files.execute(() -> {
            File file = Export.write(getApplicationContext(), result, turn, png, quality);
            runOnUiThread(() -> {
                busy = false;
                if (isDestroyed()) {
                    return;
                }
                if (file == null) {
                    failedToWrite();
                } else {
                    then.accept(file);
                }
            });
        });
    }

    private void failedToWrite() {
        View save = findViewById(R.id.save);
        Ui.shake(save);
        save.announceForAccessibility(getString(R.string.cd_save_failed));
    }

    private void share(File file) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(Export.mimeType(file))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(null, uri));
        startActivity(Intent.createChooser(send, null));
    }

    private void save() {
        if (saved) {
            return;
        }
        export(file -> files.execute(() -> {
            boolean stored = Export.toPictures(getApplicationContext(), file);
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (!stored) {
                    failedToWrite();
                    return;
                }
                saved = true;
                render();
                celebrate();
            });
        }));
    }

    private void celebrate() {
        View big = findViewById(R.id.saved_badge);
        big.announceForAccessibility(getString(R.string.cd_saved));
        big.setVisibility(View.VISIBLE);
        big.setAlpha(1f);
        big.setScaleX(0.6f);
        big.setScaleY(0.6f);
        big.animate().setStartDelay(0).alpha(1f).scaleX(1.1f).scaleY(1.1f).setDuration(350)
                .withEndAction(() -> big.animate().alpha(0f).setStartDelay(600).setDuration(300)
                        .withEndAction(() -> big.setVisibility(View.GONE)));
    }
}
