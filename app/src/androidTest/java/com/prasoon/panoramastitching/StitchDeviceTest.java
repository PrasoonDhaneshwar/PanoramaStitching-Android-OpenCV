package com.prasoon.panoramastitching;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.Arrays;

/**
 * Stitches real photos on the device. Copy a set into the app's files/stitch/NAME folder, then run
 * with -e set NAME (and -e mode panorama for the curved mode). Results land in files/stitch.
 */
@RunWith(AndroidJUnit4.class)
public class StitchDeviceTest {
    @Test
    public void stitchPhotoSet() throws IOException {
        String set = InstrumentationRegistry.getArguments().getString("set");
        assumeTrue("no photo set given", set != null);
        boolean panorama = "panorama".equals(InstrumentationRegistry.getArguments().getString("mode"));

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File root = new File(context.getFilesDir(), "stitch");
        File[] photos = new File(root, set).listFiles();
        assertTrue("no photos in " + set, photos != null && photos.length > 1);
        Arrays.sort(photos);
        String[] paths = new String[photos.length];
        for (int i = 0; i < paths.length; i++) {
            paths[i] = photos[i].getPath();
        }

        File output = new File(root, set + (panorama ? "_panorama.jpg" : "_flat.jpg"));
        long start = System.currentTimeMillis();
        String detail = InstrumentationRegistry.getArguments().getString("detail");
        int level = detail == null ? 0 : Integer.parseInt(detail);
        int used;
        if (panorama && InstrumentationRegistry.getArguments().getString("staged") != null) {
            // as the app does it: the careful size to show, then the larger sizes
            used = NativePanorama.stitch(paths, output.getPath(), NativePanorama.PANORAMA, true, level, 1, 1, 0);
            Log.i("Panorama", "set " + set + ": first stage " + used + " in "
                    + (System.currentTimeMillis() - start) / 1000 + " s");
            File better = new File(root, set + "_panorama_larger.jpg");
            int larger = NativePanorama.stitch(paths, better.getPath(), NativePanorama.PANORAMA, true, level, 1, 2, used);
            Log.i("Panorama", "set " + set + ": larger stage " + larger);
        } else {
            used = NativePanorama.stitch(paths, output.getPath(),
                    panorama ? NativePanorama.PANORAMA : NativePanorama.FLAT, true, level);
        }
        Log.i("Panorama", "set " + set + ": used " + used + " of " + paths.length + " in "
                + (System.currentTimeMillis() - start) / 1000 + " s");
        // peak memory of this process, to see how close a set comes to what a phone can spare
        try (BufferedReader status = new BufferedReader(new FileReader("/proc/self/status"))) {
            for (String line = status.readLine(); line != null; line = status.readLine()) {
                if (line.startsWith("VmHWM")) {
                    Log.i("Panorama", "set " + set + " peak " + line);
                }
            }
        }

        assertTrue("stitching returned " + used, used > 1);
    }
}
