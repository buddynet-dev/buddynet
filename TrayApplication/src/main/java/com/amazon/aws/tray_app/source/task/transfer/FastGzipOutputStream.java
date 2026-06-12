package com.amazon.aws.tray_app.source.task.transfer;

import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

public final class FastGzipOutputStream extends GZIPOutputStream {

    private static final int BUFFER_BYTES = 1024 * 1024;

    public FastGzipOutputStream(OutputStream output) throws IOException {
        super(output, BUFFER_BYTES);
        def.setLevel(Deflater.BEST_SPEED);
    }
}
