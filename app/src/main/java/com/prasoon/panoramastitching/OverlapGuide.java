package com.prasoon.panoramastitching;

import java.nio.ByteBuffer;

/** Native side of the live overlap guide: matches camera frames against the photos taken so far. */
final class OverlapGuide {
    static {
        System.loadLibrary("MyLibs");
    }

    private OverlapGuide() {
    }

    static native boolean addReference(int id, String imagePath);

    static native void removeReference(int id);

    static native void clear();

    /** @return the feature count, then id, dx, dy and inliers for every photo that matches */
    static native float[] match(ByteBuffer luminance, int width, int height, int rowStride, int rotation);
}
