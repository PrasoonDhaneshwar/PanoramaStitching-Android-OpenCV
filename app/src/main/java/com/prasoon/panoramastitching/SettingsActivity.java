package com.prasoon.panoramastitching;

import android.os.Bundle;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SwitchCompat;

public class SettingsActivity extends AppCompatActivity {
    private static final int LOWEST_QUALITY = 60;

    private Settings settings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        settings = new Settings(this);

        findViewById(R.id.back).setOnClickListener(v -> finish());
        int[] themes = {R.id.theme_system, R.id.theme_light, R.id.theme_dark};
        for (int i = 0; i < themes.length; i++) {
            final int theme = i;
            findViewById(themes[i]).setSelected(settings.theme() == i);
            findViewById(themes[i]).setOnClickListener(v -> {
                if (settings.theme() != theme) {
                    settings.setTheme(theme);
                    // recreates the screen in the new look
                    AppCompatDelegate.setDefaultNightMode(Settings.nightMode(theme));
                }
            });
        }
        findViewById(R.id.jpg).setOnClickListener(v -> setPng(false));
        findViewById(R.id.png).setOnClickListener(v -> setPng(true));

        SeekBar quality = findViewById(R.id.quality);
        quality.setMax(100 - LOWEST_QUALITY);
        quality.setProgress(settings.quality() - LOWEST_QUALITY);
        TextView value = findViewById(R.id.quality_value);
        value.setText(getString(R.string.percent, settings.quality()));
        quality.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    settings.setQuality(LOWEST_QUALITY + progress);
                    value.setText(getString(R.string.percent, LOWEST_QUALITY + progress));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        SwitchCompat crop = findViewById(R.id.autocrop);
        crop.setChecked(settings.autoCrop());
        crop.setOnCheckedChangeListener((button, checked) -> settings.setAutoCrop(checked));
        setPng(settings.png());
    }

    private void setPng(boolean png) {
        settings.setPng(png);
        findViewById(R.id.jpg).setSelected(!png);
        findViewById(R.id.png).setSelected(png);
        // PNG is lossless, so quality does not apply
        View row = findViewById(R.id.quality_row);
        row.setAlpha(png ? 0.35f : 1f);
        findViewById(R.id.quality).setEnabled(!png);
    }
}
