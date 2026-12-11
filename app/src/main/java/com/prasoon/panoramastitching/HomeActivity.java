package com.prasoon.panoramastitching;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

public class HomeActivity extends AppCompatActivity {

    private final GalleryImport gallery = new GalleryImport(this, R.id.gallery);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        Ui.pulse(findViewById(R.id.arrows));

        findViewById(R.id.settings).setOnClickListener(
                v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.camera).setOnClickListener(
                v -> startActivity(new Intent(this, CameraActivity.class)));
        findViewById(R.id.gallery).setOnClickListener(v -> gallery.pick());
    }
}
