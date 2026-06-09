package com.amazon.aws.tray_app.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class IconResourceLoaderTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "  "})
    void loadIcon_returnsStubIcon_whenPathIsNullOrBlank(String path) {
        byte[] expected = readBytes("/icons/icon_green.png");

        byte[] actual = readBytes(IconResourceLoader.loadIcon(path));

        assertArrayEquals(expected, actual);
    }

    @Test
    void loadIcon_returnsStubIcon_whenResourceDoesNotExistAtPath() {
        byte[] expected = readBytes("/icons/icon_green.png");

        byte[] actual = readBytes(IconResourceLoader.loadIcon("/nonexistent/path.png"));

        assertArrayEquals(expected, actual);
    }

    // The test verifies that given a correct path, loadIcon returns a valid input stream.
    // If it returned an invalid stream, the class would have converted it to the stub icon.
    // Therefore, we check for equality against the stub icon.
    @Test
    void loadIcon_returnsCorrectIcon_givenValidResourcePath() {
        byte[] actual = readBytes(IconResourceLoader.loadIcon("/icons/test-icon.png"));

        assertFalse(Arrays.equals(readBytes("/icons/icon_green.png"), actual));
    }

    private byte[] readBytes(String path) {
        try (InputStream is = Objects.requireNonNull(
                IconResourceLoader.class.getResourceAsStream(path))) {
            return is.readAllBytes();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read resource in test setup: " + path, e);
        }
    }

    private byte[] readBytes(InputStream is) {
        try {
            return is.readAllBytes();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read stream in test", e);
        }
    }

}
