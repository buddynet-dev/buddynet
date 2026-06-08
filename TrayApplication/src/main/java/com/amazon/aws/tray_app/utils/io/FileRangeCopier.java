package com.amazon.aws.tray_app.utils.io;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;

public final class FileRangeCopier {

    private FileRangeCopier() {
    }

    public static void copyRange(FileChannel source,
                                 WritableByteChannel output,
                                 long startByte,
                                 long endByte,
                                 ByteBuffer buffer) throws IOException {
        if (startByte < 0 || endByte < startByte) {
            throw new IllegalArgumentException(
                    "Invalid file range: startByte=" + startByte + ", endByte=" + endByte);
        }

        source.position(startByte);
        long remaining = endByte - startByte;

        while (remaining > 0) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), remaining));

            int read = source.read(buffer);
            if (read == -1) {
                throw new EOFException("Source file ended before requested range could be read");
            }

            buffer.flip();
            while (buffer.hasRemaining()) {
                output.write(buffer);
            }
            remaining -= read;
        }
    }
}
