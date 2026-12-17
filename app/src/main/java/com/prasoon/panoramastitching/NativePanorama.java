package com.prasoon.panoramastitching;

public class NativePanorama {
    public static final int PANORAMA = 0;
    public static final int FLAT = 1;

    static {
        System.loadLibrary("MyLibs");
    }

    /** Joins and crops the photos. */
    public static int stitch(String[] imagePaths, String outputPath, int mode) {
        return stitch(imagePaths, outputPath, mode, true, 0);
    }

    /**
     * Joins the photos and writes the picture in the format of the output file's extension.
     * Blocks for a long time, so call it off the UI thread.
     *
     * @param detail 0, 1 or 2: how much memory may go into a larger, sharper picture
     * @return the number of photos used, 0 if they could not be joined, -1 on an error
     */
    public static int stitch(String[] imagePaths, String outputPath, int mode,
                             boolean crop, int detail) {
        return stitch(imagePaths, outputPath, mode, crop, detail, 4, 0, 0);
    }

    /**
     * As above, giving a Panorama whose photos do not join at most {@code tries} goes. A Panorama can be
     * done in two stages: 1 is the careful size only, then 2 the larger sizes, which are written only if
     * they join at least {@code known} photos, as stage 1 did. Stage 0 is both in one.
     */
    public static native int stitch(String[] imagePaths, String outputPath, int mode,
                                    boolean crop, int detail, int tries, int stage, int known);

    /** How far the stitching running now has come, 0 to 100. Safe to ask from any thread. */
    public static native int progress();
}
