package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.tray_app.source.file.CsvSchemaService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class LocalFileRegistryTest {

    private final PreparedCsvChunkService preparedCsvChunkService =
            mock(PreparedCsvChunkService.class);
    private final StagingAssignmentService stagingAssignmentService =
            mock(StagingAssignmentService.class);
    private final LocalFileRegistry registry =
            new LocalFileRegistry(
                    new CsvSchemaService(),
                    preparedCsvChunkService,
                    stagingAssignmentService);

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
        verify(preparedCsvChunkService).prepareAsync(registered);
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
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown file id");
    }

    @Test
    void remove_forgetsRegisteredFile() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "id\n1\n");
        RegisteredLocalFile registered = registry.register(csv);

        registry.remove(registered.fileId());

        assertThat(registry.size()).isZero();
        verify(stagingAssignmentService).invalidateFile(registered.fileId());
        verify(preparedCsvChunkService).discard(registered.fileId());
        assertThatThrownBy(() -> registry.require(registered.fileId()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
