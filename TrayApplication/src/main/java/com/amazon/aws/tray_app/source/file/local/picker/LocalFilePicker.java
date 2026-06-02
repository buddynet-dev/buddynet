package com.amazon.aws.tray_app.source.file.local.picker;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Abstraction for selecting a CSV file from the source node's local machine.
 */
public interface LocalFilePicker {
    Optional<Path> pickCsvFile();
}
