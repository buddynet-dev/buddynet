package com.amazon.aws.tray_app.source.task.transfer;

import java.util.Locale;

public enum ChunkTransferEncoding {
    LZ4("lz4", "lz4"),
    GZIP("gzip", "gzip"),
    NONE(null, "none");

    private final String contentEncoding;
    private final String logName;

    ChunkTransferEncoding(String contentEncoding, String logName) {
        this.contentEncoding = contentEncoding;
        this.logName = logName;
    }

    public static ChunkTransferEncoding preferred(String acceptEncoding) {
        if (acceptEncoding == null) {
            return NONE;
        }

        String normalized = acceptEncoding.toLowerCase(Locale.ROOT);
        if (normalized.contains("lz4")) {
            return LZ4;
        }
        if (normalized.contains("gzip")) {
            return GZIP;
        }
        return NONE;
    }

    public boolean isCompressed() {
        return contentEncoding != null;
    }

    public String contentEncoding() {
        return contentEncoding;
    }

    public String logName() {
        return logName;
    }
}
