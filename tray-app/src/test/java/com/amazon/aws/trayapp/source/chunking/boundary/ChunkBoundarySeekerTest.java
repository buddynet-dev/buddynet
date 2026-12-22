package com.amazon.aws.trayapp.source.chunking.boundary;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Combinators;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkBoundarySeekerTest {

    private final CsvChunkerService seeker = new CsvChunkerService();

    @TempDir
    Path quotedDir;

    @Test
    void computeBoundaries_splitsFilesWithQuotedFields() throws IOException {
        Path csv = quotedDir.resolve("quoted.csv");
        String row = "1,\"Smith, John\"\n";
        Files.writeString(csv, "id,name\n" + row.repeat(100));

        List<ChunkBoundary> chunks = seeker.computeBoundaries(csv, row.length() * 10L).chunks();

        assertThat(chunks).hasSize(10);
    }

    @Test
    void computeBoundaries_neverSplitsInsideAQuotedNewline() throws IOException {
        Path csv = quotedDir.resolve("multiline.csv");
        String row = "1,\"first line\nsecond line\"\n";
        String header = "id,note\n";
        Files.writeString(csv, header + row.repeat(50));

        // A target of 15 bytes lands inside the quoted field of every record.
        List<ChunkBoundary> chunks = seeker.computeBoundaries(csv, 15).chunks();

        assertThat(chunks).hasSize(50).allSatisfy(chunk ->
                assertThat((chunk.startByte() - header.length()) % row.length()).isZero());
    }

    // ========== ChunkBoundary record contract tests ==========

    @Test
    void Chunk_negativeStart_throwsIllegalArgument() {
        assertThatThrownBy(() -> new ChunkBoundary(-1, 10))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("startByte must be >= 0");
    }

    @Test
    void Chunk_endNotGreaterThanStart_throwsIllegalArgument() {
        // endByte == startByte
        assertThatThrownBy(() -> new ChunkBoundary(10, 10))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("endByte must be > startByte");

        // endByte < startByte
        assertThatThrownBy(() -> new ChunkBoundary(10, 5))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("endByte must be > startByte");
    }

    // ========== ChunkingResult record contract tests ==========

    @Test
    void chunkingResult_nullHeaderBoundary_throwsIllegalArgument() {
        assertThatThrownBy(() -> new ChunkingResult(null, List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("headerBoundary must not be null");
    }

    @Test
    void chunkingResult_nullChunks_throwsIllegalArgument() {
        ChunkBoundary header = new ChunkBoundary(0, 10);
        assertThatThrownBy(() -> new ChunkingResult(header, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("chunks must not be null");
    }

    @Test
    void chunkingResult_chunks_isUnmodifiable() {
        ChunkBoundary header = new ChunkBoundary(0, 10);
        ChunkBoundary ChunkBoundary = new ChunkBoundary(10, 20);
        ChunkingResult result = new ChunkingResult(header, List.of(ChunkBoundary));

        assertThatThrownBy(() -> result.chunks().add(new ChunkBoundary(20, 30)))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void computeBoundaries_isRememberedUntilTheFileChanges(@TempDir Path directory) throws IOException {
        Path csv = Files.writeString(directory.resolve("data.csv"), "id\n1\n2\n3\n");

        ChunkingResult first = seeker.computeBoundaries(csv, 4);
        assertThat(seeker.computeBoundaries(csv, 4)).isSameAs(first);
        assertThat(seeker.computeBoundaries(csv, 100).chunks()).hasSize(1);

        Files.writeString(csv, "id\n1\n2\n3\n4\n5\n");
        List<ChunkBoundary> chunks = seeker.computeBoundaries(csv, 4).chunks();
        assertThat(chunks.get(chunks.size() - 1).endByte()).isEqualTo(Files.size(csv));
    }

    // ========== computeBoundaries input validation tests ==========

    @Test
    void computeBoundaries_nonExistentPath_throwsIllegalArgument(@TempDir Path tempDir) {
        Path nonExistent = tempDir.resolve("does-not-exist.csv");

        assertThatThrownBy(() -> seeker.computeBoundaries(nonExistent, 1024))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("File not found or not readable");
    }

    @Test
    void computeBoundaries_emptyFile_throwsIllegalArgument(@TempDir Path tempDir) throws IOException {
        Path emptyFile = tempDir.resolve("empty.csv");
        Files.writeString(emptyFile, "");

        assertThatThrownBy(() -> seeker.computeBoundaries(emptyFile, 1024))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("File contains no data");
    }

    // ========== computeBoundaries functional tests ==========

    @Test
    void computeBoundaries_validFile_returnsChunkingResult(@TempDir Path tempDir) throws IOException {
        Path csvFile = tempDir.resolve("valid.csv");
        Files.writeString(csvFile, "col1,col2\nval1,val2\nval3,val4\n");

        ChunkingResult result = seeker.computeBoundaries(csvFile, 1024);

        assertThat(result).isNotNull();
        assertThat(result.headerBoundary()).isNotNull();
        assertThat(result.chunks()).isNotNull();
    }

    @Test
    void computeBoundaries_headerOnlyFile_returnsEmptyChunks(@TempDir Path tempDir) throws IOException {
        Path csvFile = tempDir.resolve("header-only.csv");
        Files.writeString(csvFile, "col1,col2,col3\n");

        ChunkingResult result = seeker.computeBoundaries(csvFile, 1024);

        assertThat(result.headerBoundary().startByte()).isEqualTo(0);
        long expectedHeaderEnd = Files.readAllBytes(csvFile).length;
        assertThat(result.headerBoundary().endByte()).isEqualTo(expectedHeaderEnd);
        assertThat(result.chunks()).isEmpty();
    }

    @Test
    void computeBoundaries_dataFitsInOneChunk_returnsOneChunk(@TempDir Path tempDir) throws IOException {
        Path csvFile = tempDir.resolve("small.csv");
        String content = "col1,col2\nval1,val2\nval3,val4\n";
        Files.writeString(csvFile, content);

        long largeChunkSize = 10000; // Much larger than file
        ChunkingResult result = seeker.computeBoundaries(csvFile, largeChunkSize);

        assertThat(result.chunks()).hasSize(1);
        assertThat(result.chunks().get(0).startByte()).isEqualTo(result.headerBoundary().endByte());
        assertThat(result.chunks().get(0).endByte()).isEqualTo(content.length());
    }

    @Test
    void computeBoundaries_rowLongerThan1024Bytes_boundaryStillOnNewline(@TempDir Path tempDir) throws IOException {
        Path csvFile = tempDir.resolve("long-row.csv");
        
        // Create a CSV with header and one very long row (> 1024 bytes)
        StringBuilder longRow = new StringBuilder();
        longRow.append("col1,col2\n");
        longRow.append("a".repeat(2000)); // 2000 'a' characters
        longRow.append(",value\n");
        longRow.append("short,row\n");
        
        Files.writeString(csvFile, longRow.toString());

        // Use a small ChunkBoundary size to force scanning through the long row
        ChunkingResult result = seeker.computeBoundaries(csvFile, 50);

        // Verify all ChunkBoundary boundaries end on newlines or EOF
        byte[] fileBytes = Files.readAllBytes(csvFile);
        for (ChunkBoundary ChunkBoundary : result.chunks()) {
            long endByte = ChunkBoundary.endByte();
            if (endByte < fileBytes.length) {
                // If not at EOF, the byte before endByte should be '\n'
                assertThat(fileBytes[(int) (endByte - 1)])
                    .as("ChunkBoundary ending at byte %d should end on newline", endByte)
                    .isEqualTo((byte) '\n');
            } else {
                // Last ChunkBoundary should end at file size
                assertThat(endByte).isEqualTo(fileBytes.length);
            }
        }
    }

    // ========== Property-based tests ==========

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 1: First ChunkBoundary starts immediately after the header
    // **Validates: Requirements 1.5, 2.1**
    @Property
    void property1_firstChunkStartsAfterHeader(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);

        // If there are any chunks (file has data beyond header), the first ChunkBoundary must start at headerBoundary.endByte
        if (!result.chunks().isEmpty()) {
            assertThat(result.chunks().get(0).startByte())
                .as("First ChunkBoundary should start immediately after header")
                .isEqualTo(result.headerBoundary().endByte());
        }
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 2: Complete and contiguous data coverage
    // **Validates: Requirements 2.2, 2.3**
    @Property
    void property2_completeAndContiguousDataCoverage(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);
        List<ChunkBoundary> chunks = result.chunks();

        // If there are no chunks (header-only file), nothing to validate
        if (chunks.isEmpty()) {
            return;
        }

        long fileSize = Files.size(testCase.filePath);

        // Requirement 2.2: Adjacent chunks are contiguous
        for (int i = 0; i < chunks.size() - 1; i++) {
            ChunkBoundary current = chunks.get(i);
            ChunkBoundary next = chunks.get(i + 1);
            
            assertThat(current.endByte())
                .as("ChunkBoundary %d endByte should equal ChunkBoundary %d startByte (no gaps, no overlaps)", i, i + 1)
                .isEqualTo(next.startByte());
        }

        // Requirement 2.3: Last ChunkBoundary ends at file size
        ChunkBoundary lastChunk = chunks.get(chunks.size() - 1);
        assertThat(lastChunk.endByte())
            .as("Last ChunkBoundary should end at file size")
            .isEqualTo(fileSize);
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 3: ChunkBoundary start bytes follow a row boundary
    // **Validates: Requirements 3.1**
    @Property
    void property3_chunkStartBytesFollowRowBoundary(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);
        List<ChunkBoundary> chunks = result.chunks();

        // If there are no chunks (header-only file), nothing to validate
        if (chunks.isEmpty()) {
            return;
        }

        byte[] fileBytes = Files.readAllBytes(testCase.filePath);

        for (int i = 0; i < chunks.size(); i++) {
            ChunkBoundary ChunkBoundary = chunks.get(i);
            long startByte = ChunkBoundary.startByte();

            if (i == 0) {
                // First ChunkBoundary: startByte must equal headerBoundary.endByte
                assertThat(startByte)
                    .as("First ChunkBoundary startByte should equal headerBoundary.endByte")
                    .isEqualTo(result.headerBoundary().endByte());
            } else {
                // All other chunks: byte at (startByte - 1) must be '\n'
                assertThat(fileBytes[(int) (startByte - 1)])
                    .as("ChunkBoundary %d startByte should follow a newline (byte at position %d should be \\n)", i, startByte - 1)
                    .isEqualTo((byte) '\n');
            }
        }
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 4: ChunkBoundary end bytes land on a newline or EOF
    // **Validates: Requirements 3.2**
    @Property
    void property4_chunkEndBytesLandOnNewlineOrEOF(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);
        List<ChunkBoundary> chunks = result.chunks();

        // If there are no chunks (header-only file), nothing to validate
        if (chunks.isEmpty()) {
            return;
        }

        byte[] fileBytes = Files.readAllBytes(testCase.filePath);
        long fileSize = fileBytes.length;

        for (int i = 0; i < chunks.size(); i++) {
            ChunkBoundary ChunkBoundary = chunks.get(i);
            long endByte = ChunkBoundary.endByte();

            // endByte must either be at EOF or the byte before it must be '\n'
            if (endByte == fileSize) {
                // At EOF - this is valid
                assertThat(endByte)
                    .as("ChunkBoundary %d endByte at EOF is valid", i)
                    .isEqualTo(fileSize);
            } else {
                // Not at EOF - byte at (endByte - 1) must be '\n'
                assertThat(fileBytes[(int) (endByte - 1)])
                    .as("ChunkBoundary %d endByte should land on newline (byte at position %d should be \\n)", i, endByte - 1)
                    .isEqualTo((byte) '\n');
            }
        }
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 5: Header boundary covers exactly the header row
    // **Validates: Requirements 5.2**
    @Property
    void property5_headerBoundaryCoversExactlyHeaderRow(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);
        ChunkBoundary headerBoundary = result.headerBoundary();
        
        byte[] fileBytes = Files.readAllBytes(testCase.filePath);

        // headerBoundary.startByte() must be 0
        assertThat(headerBoundary.startByte())
            .as("Header boundary should start at byte 0")
            .isEqualTo(0);

        // headerBoundary.endByte() must equal the position immediately after the first '\n'
        int firstNewlinePos = -1;
        for (int i = 0; i < fileBytes.length; i++) {
            if (fileBytes[i] == '\n') {
                firstNewlinePos = i;
                break;
            }
        }

        assertThat(firstNewlinePos)
            .as("CSV file should contain at least one newline (header terminator)")
            .isGreaterThanOrEqualTo(0);

        assertThat(headerBoundary.endByte())
            .as("Header boundary endByte should be position after first newline")
            .isEqualTo(firstNewlinePos + 1);
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 6: ChunkBoundary rejects invalid construction
    // **Validates: Requirements 6.2, 6.3**
    @Property
    void property6_ChunkRejectsInvalidConstruction(@ForAll("invalidBoundaryPair") InvalidBoundaryPair pair) {
        assertThatThrownBy(() -> new ChunkBoundary(pair.startByte, pair.endByte))
            .as("ChunkBoundary construction with startByte=%d, endByte=%d should throw IllegalArgumentException", 
                pair.startByte, pair.endByte)
            .isInstanceOf(IllegalArgumentException.class);
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 7: Non-positive ChunkBoundary size is rejected
    // **Validates: Requirements 4.2**
    @Property
    void property7_nonPositiveChunkSizeIsRejected(
            @ForAll("csvFileForValidation") Path csvFile,
            @ForAll("nonPositiveChunkSize") long chunkSize) {
        
        assertThatThrownBy(() -> seeker.computeBoundaries(csvFile, chunkSize))
            .as("computeBoundaries with chunkSize=%d should throw IllegalArgumentException", chunkSize)
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("chunkSizeBytes must be positive");
    }

    // Feature: csv-ChunkBoundary-boundary-seeker, Property 8: Round-trip byte concatenation equals original data
    // **Validates: Requirements 7.1**
    @Property
    void property8_roundTripByteConcatenationEqualsOriginalData(@ForAll("csvFileWithChunkSize") CsvTestCase testCase) throws IOException {
        ChunkingResult result = seeker.computeBoundaries(testCase.filePath, testCase.chunkSize);
        List<ChunkBoundary> chunks = result.chunks();

        // If there are no chunks (header-only file), nothing to validate
        if (chunks.isEmpty()) {
            return;
        }

        byte[] fileBytes = Files.readAllBytes(testCase.filePath);
        long headerEnd = result.headerBoundary().endByte();
        
        // Extract the expected data bytes (from headerBoundary.endByte() to EOF)
        byte[] expectedDataBytes = new byte[(int) (fileBytes.length - headerEnd)];
        System.arraycopy(fileBytes, (int) headerEnd, expectedDataBytes, 0, expectedDataBytes.length);

        // Concatenate bytes from all ChunkBoundary ranges
        int totalChunkBytes = chunks.stream()
            .mapToInt(ChunkBoundary -> (int) (ChunkBoundary.endByte() - ChunkBoundary.startByte()))
            .sum();
        
        byte[] reconstructedBytes = new byte[totalChunkBytes];
        int offset = 0;
        
        for (ChunkBoundary ChunkBoundary : chunks) {
            int chunkLength = (int) (ChunkBoundary.endByte() - ChunkBoundary.startByte());
            System.arraycopy(fileBytes, (int) ChunkBoundary.startByte(), reconstructedBytes, offset, chunkLength);
            offset += chunkLength;
        }

        // Assert that concatenated ChunkBoundary bytes equal the original data bytes
        assertThat(reconstructedBytes)
            .as("Concatenated ChunkBoundary bytes should equal original file data from headerBoundary.endByte() to EOF")
            .isEqualTo(expectedDataBytes);
    }

    // ========== Arbitrary providers for property tests ==========

    @Provide
    Arbitrary<CsvTestCase> csvFileWithChunkSize() {
        return Combinators.combine(
            csvContent(),
            chunkSize()
        ).as((content, chunkSize) -> {
            try {
                Path tempFile = Files.createTempFile("pbt-csv-", ".csv");
                Files.writeString(tempFile, content);
                tempFile.toFile().deleteOnExit();
                return new CsvTestCase(tempFile, chunkSize);
            } catch (IOException e) {
                throw new RuntimeException("Failed to create temp CSV file", e);
            }
        });
    }

    @Provide
    Arbitrary<InvalidBoundaryPair> invalidBoundaryPair() {
        // Generate invalid (startByte, endByte) pairs where:
        // 1. startByte < 0, OR
        // 2. endByte <= startByte
        
        Arbitrary<InvalidBoundaryPair> negativeStart = Arbitraries.longs()
            .between(Long.MIN_VALUE, -1L)
            .flatMap(start -> Arbitraries.longs()
                .between(0L, Long.MAX_VALUE / 2)
                .map(end -> new InvalidBoundaryPair(start, end)));
        
        Arbitrary<InvalidBoundaryPair> endNotGreaterThanStart = Arbitraries.longs()
            .between(0L, Long.MAX_VALUE / 2)
            .flatMap(start -> Arbitraries.longs()
                .between(Long.MIN_VALUE, start)
                .map(end -> new InvalidBoundaryPair(start, end)));
        
        return Arbitraries.oneOf(negativeStart, endNotGreaterThanStart);
    }

    @Provide
    Arbitrary<Path> csvFileForValidation() {
        // Generate a simple valid CSV file for validation tests
        return Arbitraries.just("col1,col2\nval1,val2\n").map(content -> {
            try {
                Path tempFile = Files.createTempFile("validation-csv-", ".csv");
                Files.writeString(tempFile, content);
                tempFile.toFile().deleteOnExit();
                return tempFile;
            } catch (IOException e) {
                throw new RuntimeException("Failed to create temp CSV file", e);
            }
        });
    }

    @Provide
    Arbitrary<Long> nonPositiveChunkSize() {
        // Generate ChunkBoundary sizes <= 0 (both zero and negative values)
        return Arbitraries.longs().between(Long.MIN_VALUE, 0L);
    }

    private Arbitrary<String> csvContent() {
        // Generate random CSV content with:
        // - Random number of columns (1-10)
        // - Random number of data rows (0-200)
        // - Random field values (alphanumeric strings of length 1-50)
        // - Include edge case: rows longer than 1024 bytes
        
        Arbitrary<Integer> numColumns = Arbitraries.integers().between(1, 10);
        Arbitrary<Integer> numRows = Arbitraries.integers().between(0, 200);
        
        return Combinators.combine(numColumns, numRows).as((cols, rows) -> {
            StringBuilder csv = new StringBuilder();
            
            // Generate header
            csv.append(IntStream.range(0, cols)
                .mapToObj(i -> "col" + i)
                .collect(Collectors.joining(",")));
            csv.append("\n");
            
            // Generate data rows
            for (int r = 0; r < rows; r++) {
                // Occasionally generate a very long row (> 1024 bytes) to test extended scan
                boolean makeLongRow = (r % 50 == 0) && (r > 0);
                
                for (int c = 0; c < cols; c++) {
                    if (c > 0) csv.append(",");
                    
                    if (makeLongRow && c == 0) {
                        // Generate a field longer than 1024 bytes
                        csv.append("x".repeat(1500));
                    } else {
                        // Generate normal field (1-50 chars)
                        int fieldLength = 1 + (r * c) % 50;
                        csv.append("a".repeat(fieldLength));
                    }
                }
                csv.append("\n");
            }
            
            return csv.toString();
        });
    }

    private Arbitrary<Long> chunkSize() {
        // Generate ChunkBoundary sizes from 1 byte to 10KB
        // This ensures we test both many-ChunkBoundary and single-ChunkBoundary scenarios
        return Arbitraries.longs().between(1L, 10240L);
    }

    // Helper record to bundle test case data
    private record CsvTestCase(Path filePath, long chunkSize) {}

    // Helper record for invalid boundary pair test cases
    private record InvalidBoundaryPair(long startByte, long endByte) {}

    @Test
    void computeBoundaries_quotedNewlineInField_doesNotSplitInsideQuotedField(@TempDir Path tempDir) throws IOException {
        // A CSV row where the second field contains a newline inside quotes.
        // The chunker must treat the embedded '\n' as data, not a row boundary.
        Path csvFile = tempDir.resolve("quoted-newline.csv");
        String content = "id,description\n"
                + "1,\"first line\nsecond line\"\n"
                + "2,normal row\n";
        Files.write(csvFile, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        // Small chunk size forces a split attempt right inside the quoted field
        ChunkingResult result = seeker.computeBoundaries(csvFile, 20);

        // Every chunk boundary must land on a real record-ending newline, never inside a quoted field.
        // The quoted row "1,\"first line\nsecond line\"\n" must be entirely inside one chunk.
        byte[] fileBytes = Files.readAllBytes(csvFile);
        for (ChunkBoundary chunk : result.chunks()) {
            long end = chunk.endByte();
            if (end < fileBytes.length) {
                assertThat((char) fileBytes[(int) end - 1])
                        .as("chunk ending at byte %d should end on '\\n', not mid-field", end)
                        .isEqualTo('\n');
                // The byte just before the newline must not be inside a quoted region.
                // A simple check: the total number of unescaped quotes before this offset is even.
                long quotesBefore = 0;
                for (int i = 0; i < end; i++) {
                    if (fileBytes[i] == '"') quotesBefore++;
                }
                assertThat(quotesBefore % 2)
                        .as("chunk boundary at byte %d must be outside a quoted field (even quote count before it)", end)
                        .isEqualTo(0L);
            }
        }
    }
}

