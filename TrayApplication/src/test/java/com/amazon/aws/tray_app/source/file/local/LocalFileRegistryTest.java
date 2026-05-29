package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.file.CsvFilePreparerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileRegistryTest {

    private final LocalFileRegistry registry = new LocalFileRegistry(new CsvFilePreparerService());

    @TempDir
    Path tempDir;

    @Test
    void register_storesMetadataAndSchemaWithoutExposingPathToFrontendRecord() throws Exception {
        Path csv = tempDir.resolve("large.csv");
        Files.writeString(csv, "country,sales\nNL,10\n");

        RegisteredLocalFile registered = registry.register(csv);

        assertThat(registered.fileId()).isNotNull();
        assertThat(registered.path()).isEqualTo(csv.toAbsolutePath().normalize());
        assertThat(registered.fileName()).isEqualTo("large.csv");
        assertThat(registered.sizeBytes()).isEqualTo(Files.size(csv));
        assertThat(registered.schema().columns())
                .extracting("name")
                .containsExactly("country", "sales");
        assertThat(registry.require(registered.fileId())).isEqualTo(registered);
    }

    @Test
    void register_rejectsDirectorySelection() {
        assertThatThrownBy(() -> registry.register(tempDir))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a regular file");
    }

    @Test
    void require_rejectsUnknownFileId() {
        assertThatThrownBy(() -> registry.require(UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Unknown file id");
    }

    @Test
    void remove_forgetsRegisteredFile() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "id\n1\n");
        RegisteredLocalFile registered = registry.register(csv);

        registry.remove(registered.fileId());

        assertThat(registry.size()).isZero();
        assertThatThrownBy(() -> registry.require(registered.fileId()))
                .isInstanceOf(ResponseStatusException.class);
    }
}
