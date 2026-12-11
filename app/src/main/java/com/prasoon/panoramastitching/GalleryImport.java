package com.prasoon.panoramastitching;

import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Picks photos with the system photo picker, which needs no storage permission, makes them the
 * session's photos and stitches them. Create it while the activity is being constructed.
 */
final class GalleryImport {
    private final ComponentActivity activity;
    private final int buttonId;
    private final ActivityResultLauncher<PickVisualMediaRequest> picker;

    GalleryImport(ComponentActivity activity, int buttonId) {
        this.activity = activity;
        this.buttonId = buttonId;
        picker = activity.registerForActivityResult(
                new ActivityResultContracts.PickMultipleVisualMedia(Session.MAX_PHOTOS), this::importPhotos);
    }

    void pick() {
        picker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void importPhotos(List<Uri> uris) {
        if (uris.isEmpty()) {
            return;
        }
        if (uris.size() < 2) {
            refuse(); // one photo makes no panorama
            return;
        }
        Session session = Session.get(activity);
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        session.background.execute(() -> {
            List<File> files = new ArrayList<>();
            for (Uri uri : uris) {
                File file = session.newPhotoFile();
                try (InputStream in = activity.getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(file)) {
                    Files.copy(in, out);
                    files.add(file);
                } catch (IOException | RuntimeException e) {
                    Log.e("Panorama", "Could not read " + uri, e);
                    file.delete();
                }
            }
            activity.runOnUiThread(() -> use(session, files));
        });
    }

    private void use(Session session, List<File> files) {
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (activity.isDestroyed()) {
            return;
        }
        if (files.size() < 2) {
            refuse();
            return;
        }
        session.clear();
        int columns = (int) Math.ceil(Math.sqrt(files.size()));
        for (int i = 0; i < files.size(); i++) {
            // the true layout is unknown; the stitcher works it out
            session.add(files.get(i), new GuideLogic.Cell(i % columns, i / columns));
        }
        activity.startActivity(new Intent(activity, ResultActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void refuse() {
        View button = activity.findViewById(buttonId);
        if (button != null) {
            Ui.shake(button);
        }
    }
}
