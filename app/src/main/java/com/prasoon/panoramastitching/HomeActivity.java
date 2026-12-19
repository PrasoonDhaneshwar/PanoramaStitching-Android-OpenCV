package com.prasoon.panoramastitching;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.List;

public class HomeActivity extends AppCompatActivity {
    private static final int THUMBS = 3;

    private final GalleryImport gallery = new GalleryImport(this, R.id.gallery);
    private Session session;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        Ui.pulse(findViewById(R.id.arrows));
        session = Session.get(this);

        findViewById(R.id.settings).setOnClickListener(
                v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.camera).setOnClickListener(
                v -> startActivity(new Intent(this, CameraActivity.class)));
        findViewById(R.id.gallery).setOnClickListener(v -> gallery.pick());
        findViewById(R.id.resume_clear).setOnClickListener(v -> {
            session.clear();
            showResume();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        showResume();
        if (Interrupted.take(this)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.interrupted_title)
                    .setMessage(R.string.interrupted_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        }
    }

    /** Photos left over from before are shown, so that they are never a surprise on the camera. */
    private void showResume() {
        List<Session.Shot> shots = session.shots;
        boolean any = !shots.isEmpty();
        findViewById(R.id.resume).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.camera_label).setVisibility(any ? View.VISIBLE : View.GONE);
        if (!any) {
            return;
        }
        ((TextView) findViewById(R.id.resume_count)).setText(
                getResources().getQuantityString(R.plurals.photos, shots.size(), shots.size()));
        LinearLayout thumbs = findViewById(R.id.resume_thumbs);
        thumbs.removeAllViews();
        for (int i = Math.max(0, shots.size() - THUMBS); i < shots.size(); i++) {
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setImageBitmap(session.bitmap(shots.get(i), 160));
            thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 54));
            params.setMarginEnd(Ui.dp(this, 6));
            thumbs.addView(thumb, params);
        }
    }
}
