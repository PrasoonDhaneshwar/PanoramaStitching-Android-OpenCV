package com.prasoon.panoramastitching;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class Files {
    private Files() {
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        if (in == null || out == null) {
            throw new IOException("No stream");
        }
        byte[] buffer = new byte[1 << 16];
        for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
            out.write(buffer, 0, n);
        }
    }
}
