package com.amazon.aws.tray_app.source.file.local.web;

import com.amazon.aws.tray_app.source.file.CsvSchemaService;
import com.amazon.aws.tray_app.source.chunking.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.file.local.picker.LocalFilePicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LocalFileControllerTest {

    private LocalFilePicker localFilePicker;
    private LocalFileRegistry localFileRegistry;
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        localFilePicker = mock(LocalFilePicker.class);
        localFileRegistry = new LocalFileRegistry(
                new CsvSchemaService(),
                mock(PreparedCsvChunkService.class));
        mockMvc = MockMvcBuilders
                .standaloneSetup(new LocalFileController(
                        localFilePicker,
                        localFileRegistry,
                        DataSize.ofMegabytes(256)))
                .build();
    }

    @Test
    void selectLocalFile_registersPickedCsvAndReturnsSafeMetadata() throws Exception {
        Path csv = tempDir.resolve("large.csv");
        Files.writeString(csv, "country,sales\nNL,10\n");
        when(localFilePicker.pickCsvFile()).thenReturn(Optional.of(csv));

        mockMvc.perform(post("/local-files/select")
                        .contentType("application/json")
                        .content("{\"chunkSizeBytes\":67108864}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileId").isNotEmpty())
                .andExpect(jsonPath("$.fileName").value("large.csv"))
                .andExpect(jsonPath("$.sizeBytes").value((int) Files.size(csv)))
                .andExpect(jsonPath("$.schema.columns[0].name").value("country"))
                .andExpect(jsonPath("$.schema.columns[0].type").value("VARCHAR"))
                .andExpect(jsonPath("$.schema.columns[1].name").value("sales"))
                .andExpect(jsonPath("$.path").doesNotExist());
    }

    @Test
    void getLocalFile_returnsSafeMetadataForExistingFileId() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "id,name\n1,Alice\n");
        RegisteredLocalFile registered = localFileRegistry.register(csv, 64 * 1024 * 1024L);

        mockMvc.perform(get("/local-files/{fileId}", registered.fileId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileId").value(registered.fileId().toString()))
                .andExpect(jsonPath("$.fileName").value("data.csv"))
                .andExpect(jsonPath("$.schema.columns[0].name").value("id"))
                .andExpect(jsonPath("$.schema.columns[1].name").value("name"))
                .andExpect(jsonPath("$.path").doesNotExist());
    }

    @Test
    void getLocalFile_rejectsUnknownFileId() throws Exception {
        mockMvc.perform(get("/local-files/{fileId}", UUID.randomUUID()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deleteLocalFile_forgetsRegisteredFile() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "id\n1\n");
        RegisteredLocalFile registered = localFileRegistry.register(csv, 64 * 1024 * 1024L);

        mockMvc.perform(delete("/local-files/{fileId}", registered.fileId()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/local-files/{fileId}", registered.fileId()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void selectLocalFile_whenSelectedFileCannotBeRead_returns500WithMessage() throws Exception {
        Path csv = tempDir.resolve("broken.csv");
        LocalFileRegistry failingRegistry = mock(LocalFileRegistry.class);
        MockMvc failingMockMvc = MockMvcBuilders
                .standaloneSetup(new LocalFileController(
                        localFilePicker,
                        failingRegistry,
                        DataSize.ofMegabytes(256)))
                .build();
        when(localFilePicker.pickCsvFile()).thenReturn(Optional.of(csv));
        when(failingRegistry.register(eq(csv), eq(256 * 1024 * 1024L)))
                .thenThrow(new IOException("disk error"));

        failingMockMvc.perform(post("/local-files/select"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Failed to read selected file: disk error"));
    }
}
