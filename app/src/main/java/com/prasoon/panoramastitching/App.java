package com.prasoon.panoramastitching;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppCompatDelegate.setDefaultNightMode(Settings.nightMode(new Settings(this).theme()));
    }
}
