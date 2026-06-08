package com.amazon.aws.tray_app.source.task.transfer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkTransferEncodingTest {

    @Test
    void preferred_selectsZstdByDefaultWhenClientSupportsIt() {
        assertThat(ChunkTransferEncoding.preferred("gzip, lz4, zstd"))
                .isEqualTo(ChunkTransferEncoding.ZSTD);
    }

    @Test
    void preferred_selectsLz4WhenZstdIsAbsent() {
        assertThat(ChunkTransferEncoding.preferred("gzip, lz4"))
                .isEqualTo(ChunkTransferEncoding.LZ4);
    }

    @Test
    void preferred_selectsGzipWhenLz4IsAbsent() {
        assertThat(ChunkTransferEncoding.preferred("br, GZIP"))
                .isEqualTo(ChunkTransferEncoding.GZIP);
    }

    @Test
    void preferred_usesFixedServerPreferenceInsteadOfClientQualityOrder() {
        assertThat(ChunkTransferEncoding.preferred("zstd;q=0.5, lz4;q=1, gzip;q=0.8"))
                .isEqualTo(ChunkTransferEncoding.ZSTD);
        assertThat(ChunkTransferEncoding.preferred("lz4;q=0.5, gzip;q=1"))
                .isEqualTo(ChunkTransferEncoding.LZ4);
    }

    @Test
    void preferred_matchesEncodingTokensRatherThanSubstrings() {
        assertThat(ChunkTransferEncoding.preferred("x-zstd, x-lz4, notgzip"))
                .isEqualTo(ChunkTransferEncoding.NONE);
    }

    @Test
    void preferred_returnsNoneForMissingOrUnsupportedEncoding() {
        assertThat(ChunkTransferEncoding.preferred(null))
                .isEqualTo(ChunkTransferEncoding.NONE);
        assertThat(ChunkTransferEncoding.preferred("br"))
                .isEqualTo(ChunkTransferEncoding.NONE);
    }
}
