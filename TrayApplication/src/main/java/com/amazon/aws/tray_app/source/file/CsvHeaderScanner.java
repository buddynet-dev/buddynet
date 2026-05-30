package com.amazon.aws.tray_app.source.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

public final class CsvHeaderScanner {

    private static final int HEADER_SCAN_BUFFER_SIZE = 1024;

    private CsvHeaderScanner() {
    }

    public static long findHeaderEnd(FileChannel channel) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SCAN_BUFFER_SIZE);
        long position = 0;
        long fileSize = channel.size();

        while (position < fileSize) {
            buffer.clear();
            channel.position(position);
            int bytesRead = channel.read(buffer);
            if (bytesRead == -1) {
                break;
            }

            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                if (buffer.get(i) == '\n') {
                    return position + i + 1;
                }
            }
            position += bytesRead;
        }

        throw new IllegalArgumentException("CSV header line is missing");
    }
}
