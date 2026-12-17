package com.prasoon.panoramastitching;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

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

    /** 0 follows the system, 1 light, 2 dark. */
    int theme() {
        return preferences.getInt("theme", 0);
    }

    void setTheme(int theme) {
        preferences.edit().putInt("theme", theme).apply();
    }

    static int nightMode(int theme) {
        return theme == 1 ? AppCompatDelegate.MODE_NIGHT_NO
                : theme == 2 ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    /** The "move slowly" tip is shown once, the first time the camera opens. */
    boolean slowTipSeen() {
        return preferences.getBoolean("slow_tip", false);
    }

    void setSlowTipSeen() {
        preferences.edit().putBoolean("slow_tip", true).apply();
    }

    boolean autoCrop() {
        return preferences.getBoolean("autocrop", true);
    }

    void setAutoCrop(boolean crop) {
        preferences.edit().putBoolean("autocrop", crop).apply();
    }
}
