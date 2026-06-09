package com.amazon.aws.tray_app.utils.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CsvChunkStreamWriterTest {

    @Test
    void writePrepared_streamsTheCompletePreparedFile(@TempDir Path tempDir) throws Exception {
        Path preparedFile = tempDir.resolve("prepared.csv");
        String content = "id,value\n1,one\n2,two\n";
        Files.writeString(preparedFile, content);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new CsvChunkStreamWriter().writePrepared(preparedFile, output);

        assertThat(output.toString()).isEqualTo(content);
    }
}
