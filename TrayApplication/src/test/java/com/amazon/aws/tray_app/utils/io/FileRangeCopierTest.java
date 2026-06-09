package com.amazon.aws.tray_app.utils.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileRangeCopierTest {

    @Test
    void copyRange_writesOnlyRequestedBytes(@TempDir Path tempDir) throws Exception {
        Path sourceFile = tempDir.resolve("source.csv");
        Files.writeString(sourceFile, "0123456789");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        try (FileChannel source = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            FileRangeCopier.copyRange(
                    source,
                    Channels.newChannel(output),
                    2,
                    7,
                    ByteBuffer.allocateDirect(3),
                    () -> false);
        }

        assertThat(output.toString()).isEqualTo("23456");
    }

    @Test
    void copyRange_whenBoundaryExceedsFile_throwsEof(@TempDir Path tempDir) throws Exception {
        Path sourceFile = tempDir.resolve("source.csv");
        Files.writeString(sourceFile, "0123456789");

        try (FileChannel source = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            assertThatThrownBy(() -> FileRangeCopier.copyRange(
                    source,
                    Channels.newChannel(new ByteArrayOutputStream()),
                    8,
                    12,
                    ByteBuffer.allocateDirect(3),
                    () -> false))
                    .isInstanceOf(EOFException.class)
                    .hasMessageContaining("Source file ended");
        }
    }

    @Test
    void copyRange_whenRangeIsInvalid_throwsIllegalArgument(@TempDir Path tempDir) throws Exception {
        Path sourceFile = tempDir.resolve("source.csv");
        Files.writeString(sourceFile, "0123456789");

        try (FileChannel source = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            assertThatThrownBy(() -> FileRangeCopier.copyRange(
                    source,
                    Channels.newChannel(new ByteArrayOutputStream()),
                    7,
                    2,
                    ByteBuffer.allocateDirect(3),
                    () -> false))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Invalid file range");
        }
    }

    @Test
    void copyRange_whenCancellationIsRequested_stopsCopying(@TempDir Path tempDir) throws Exception {
        Path sourceFile = tempDir.resolve("source.csv");
        Files.writeString(sourceFile, "0123456789");

        try (FileChannel source = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
            assertThatThrownBy(() -> FileRangeCopier.copyRange(
                    source,
                    Channels.newChannel(new ByteArrayOutputStream()),
                    0,
                    10,
                    ByteBuffer.allocateDirect(3),
                    () -> true))
                    .isInstanceOf(InterruptedIOException.class)
                    .hasMessageContaining("cancelled");
        }
    }
}
