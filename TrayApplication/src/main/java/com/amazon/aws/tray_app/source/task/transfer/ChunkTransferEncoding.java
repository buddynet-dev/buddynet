package com.amazon.aws.tray_app.source.task.transfer;

import java.util.Locale;

public enum ChunkTransferEncoding {
    ZSTD("zstd", "zstd"),
    LZ4("lz4", "lz4"),
    GZIP("gzip", "gzip"),
    NONE(null, "none");

    private static final ChunkTransferEncoding[] SERVER_PREFERENCE = {
            ZSTD,
            LZ4,
            GZIP
    };

    private final String contentEncoding;
    private final String logName;

    ChunkTransferEncoding(String contentEncoding, String logName) {
        this.contentEncoding = contentEncoding;
        this.logName = logName;
    }

    public static ChunkTransferEncoding preferred(String acceptEncoding) {
        if (acceptEncoding == null || acceptEncoding.isBlank()) {
            return NONE;
        }

        for (ChunkTransferEncoding encoding : SERVER_PREFERENCE) {
            if (accepts(acceptEncoding, encoding.contentEncoding)) {
                return encoding;
            }
        }
        return NONE;
    }

    private static boolean accepts(String acceptEncoding, String supportedEncoding) {
        for (String value : acceptEncoding.split(",")) {
            String encoding = value.trim().split(";", 2)[0].trim();
            if (encoding.toLowerCase(Locale.ROOT).equals(supportedEncoding)) {
                return true;
            }
        }
        return false;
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
