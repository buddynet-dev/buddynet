package com.amazon.aws.tray_app.source.task.transfer;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class TransferOutputStreamTest {

    @Test
    void countingOutputStream_countsSingleAndBulkWrites() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CountingOutputStream counted = new CountingOutputStream(output);

        counted.write('a');
        counted.write("bcdef".getBytes(StandardCharsets.UTF_8), 1, 3);
        counted.flush();

        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("acde");
        assertThat(counted.bytesWritten()).isEqualTo(4);
    }

    @Test
    void fastGzipOutputStream_producesReadableGzip() throws Exception {
        byte[] content = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        try (FastGzipOutputStream gzip = new FastGzipOutputStream(output)) {
            gzip.write(content);
        }

        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            assertThat(gzip.readAllBytes()).isEqualTo(content);
        }
    }
}
