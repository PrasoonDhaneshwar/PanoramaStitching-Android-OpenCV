package com.prasoon.panoramastitching;

public class NativePanorama {
    public static final int PANORAMA = 0;
    public static final int FLAT = 1;

    static {
        System.loadLibrary("MyLibs");
    }

    /** Joins and crops the photos. */
    public static int stitch(String[] imagePaths, String outputPath, int mode) {
        return stitch(imagePaths, outputPath, mode, true);
    }

    /**
     * Joins the photos and writes the picture in the format of the output file's extension.
     * Blocks for a long time, so call it off the UI thread.
     *
     * @return the number of photos used, 0 if they could not be joined, -1 on an error
     */
    public static native int stitch(String[] imagePaths, String outputPath, int mode,
                                    boolean crop);
}
