package com.amazon.aws.trayapp.source.chunking.boundary;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkLineNumbersTest {

    private static final String CSV = "id,note\n1,a\n2,\"b\nb\"\n3,c\n4,bad\n5,e\n";

    @TempDir
    Path directory;

    @Test
    void countsFromTheStartOfTheFile() throws IOException {
        Path file = Files.writeString(directory.resolve("data.csv"), CSV);
        ChunkBoundary chunk = new ChunkBoundary(CSV.indexOf("3,c"), CSV.length());

        // In the chunk, line 1 is the header and "4,bad" is line 3.
        assertThat(ChunkLineNumbers.toFileLines("CSV Error on Line: 3\nOriginal Line: 4,bad", file, chunk))
                .isEqualTo("CSV Error on Line: 5\nOriginal Line: 4,bad");
    }

    @Test
    void firstChunkAlreadyHasTheRightNumber() throws IOException {
        Path file = Files.writeString(directory.resolve("data.csv"), CSV);
        List<ChunkBoundary> chunks = new CsvChunkerService().computeBoundaries(file, 1000).chunks();

        assertThat(ChunkLineNumbers.toFileLines("CSV Error on Line: 5", file, chunks.get(0)))
                .isEqualTo("CSV Error on Line: 5");
    }

    @Test
    void leavesOtherErrorsAlone() {
        assertThat(ChunkLineNumbers.toFileLines("Out of Memory", Path.of("missing.csv"), new ChunkBoundary(5, 9)))
                .isEqualTo("Out of Memory");
    }

    @Test
    void dropsTheNumberWhenTheFileIsGone() {
        assertThat(ChunkLineNumbers.toFileLines(
                "CSV Error on Line: 3\nOriginal Line: x", directory.resolve("missing.csv"), new ChunkBoundary(5, 9)))
                .isEqualTo("CSV Error\nOriginal Line: x");
    }
}
