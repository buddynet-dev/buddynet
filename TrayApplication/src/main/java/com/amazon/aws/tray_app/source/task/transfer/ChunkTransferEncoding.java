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
        if (acceptEncoding == null || acceptEncoding.isBlank()) {
            return NONE;
        }

        double lz4Quality = qualityFor(acceptEncoding, "lz4");
        double gzipQuality = qualityFor(acceptEncoding, "gzip");
        if (lz4Quality > 0 && lz4Quality >= gzipQuality) {
            return LZ4;
        }
        if (gzipQuality > 0) {
            return GZIP;
        }
        return NONE;
    }

    private static double qualityFor(String acceptEncoding, String supportedEncoding) {
        for (String value : acceptEncoding.split(",")) {
            String[] parts = value.trim().split(";");
            if (!parts[0].trim().toLowerCase(Locale.ROOT).equals(supportedEncoding)) {
                continue;
            }

            double quality = 1.0;
            for (int i = 1; i < parts.length; i++) {
                String parameter = parts[i].trim().toLowerCase(Locale.ROOT);
                if (parameter.startsWith("q=")) {
                    try {
                        quality = Double.parseDouble(parameter.substring(2));
                    } catch (NumberFormatException e) {
                        return 0;
                    }
                }
            }
            return Math.max(0, Math.min(1, quality));
        }
        return 0;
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
