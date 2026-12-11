package com.prasoon.panoramastitching;

import android.content.Context;
import android.content.SharedPreferences;

/** What the settings screen stores. */
final class Settings {
    private final SharedPreferences preferences;

    Settings(Context context) {
        preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    boolean png() {
        return preferences.getBoolean("png", false);
    }

    void setPng(boolean png) {
        preferences.edit().putBoolean("png", png).apply();
    }

    int quality() {
        return preferences.getInt("quality", 92);
    }

    void setQuality(int quality) {
        preferences.edit().putInt("quality", quality).apply();
    }

    boolean autoCrop() {
        return preferences.getBoolean("autocrop", true);
    }

    void setAutoCrop(boolean crop) {
        preferences.edit().putBoolean("autocrop", crop).apply();
    }
}
