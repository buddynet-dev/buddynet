package com.amazon.aws.tray_app.source.task.transfer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkTransferEncodingTest {

    @Test
    void preferred_selectsLz4BeforeGzip() {
        assertThat(ChunkTransferEncoding.preferred("gzip, lz4"))
                .isEqualTo(ChunkTransferEncoding.LZ4);
    }

    @Test
    void preferred_selectsGzipWhenLz4IsAbsent() {
        assertThat(ChunkTransferEncoding.preferred("br, GZIP"))
                .isEqualTo(ChunkTransferEncoding.GZIP);
    }

    @Test
    void preferred_returnsNoneForMissingOrUnsupportedEncoding() {
        assertThat(ChunkTransferEncoding.preferred(null))
                .isEqualTo(ChunkTransferEncoding.NONE);
        assertThat(ChunkTransferEncoding.preferred("br"))
                .isEqualTo(ChunkTransferEncoding.NONE);
    }
}
