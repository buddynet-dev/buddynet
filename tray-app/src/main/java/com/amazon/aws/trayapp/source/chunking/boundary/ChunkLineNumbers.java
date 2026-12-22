package com.amazon.aws.trayapp.source.chunking.boundary;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DuckDB counts lines from the start of the chunk it was given. This turns that
 * number into the line of the file the user selected.
 */
public final class ChunkLineNumbers {

    private static final Pattern ERROR_LINE = Pattern.compile("CSV Error on Line: (\\d+)");
    private static final int BUFFER_SIZE = 1024 * 1024;

    private ChunkLineNumbers() {
    }

    public static String toFileLines(String error, Path file, ChunkBoundary chunk) {
        Matcher matcher = ERROR_LINE.matcher(error);
        if (!matcher.find()) {
            return error;
        }
        try {
            // A chunk starts with a copy of the header, which is counted twice.
            long line = countRecords(file, chunk.startByte()) + Long.parseLong(matcher.group(1)) - 1;
            return matcher.replaceFirst("CSV Error on Line: " + line);
        } catch (IOException e) {
            // No line number is better than a wrong one.
            return matcher.replaceFirst("CSV Error");
        }
    }

    /** Counts like DuckDB, for which a line break inside quotes does not start a new line. */
    private static long countRecords(Path file, long endByte) throws IOException {
        long records = 0;
        long remaining = endByte;
        boolean inQuote = false;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = Files.newInputStream(file)) {
            while (remaining > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read == -1) {
                    break;
                }
                for (int i = 0; i < read; i++) {
                    if (buffer[i] == '"') {
                        inQuote = !inQuote;
                    } else if (buffer[i] == '\n' && !inQuote) {
                        records++;
                    }
                }
                remaining -= read;
            }
        }
        return records;
    }
}
