package com.amazon.aws.tray_app.source.transfer;

import com.github.luben.zstd.ZstdOutputStreamNoFinalizer;
import net.jpountz.lz4.LZ4FrameOutputStream;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Applies the negotiated chunk encoding and reports the bytes written to the
 * network stream.
 */
@Component
public class ChunkTransferWriter {

    private static final int ZSTD_COMPRESSION_LEVEL = 1;

    public long write(OutputStream output,
                      ChunkTransferEncoding encoding,
                      TransferBody body) throws IOException {
        CountingOutputStream countedOutput = new CountingOutputStream(output);
        OutputStream encodedOutput = encodedOutput(countedOutput, encoding);
        try {
            body.write(encodedOutput);
            finishEncodedOutput(encodedOutput, encoding);
        } catch (Exception failure) {
            finishAfterFailure(encodedOutput, encoding, failure);
            throw failure;
        }
        return countedOutput.bytesWritten();
    }

    private OutputStream encodedOutput(OutputStream output,
                                       ChunkTransferEncoding encoding) throws IOException {
        return switch (encoding) {
            case ZSTD -> new ZstdOutputStreamNoFinalizer(output, ZSTD_COMPRESSION_LEVEL);
            case LZ4 -> new LZ4FrameOutputStream(output);
            case GZIP -> new FastGzipOutputStream(output);
            case NONE -> output;
        };
    }

    private void finishAfterFailure(OutputStream output,
                                    ChunkTransferEncoding encoding,
                                    Exception failure) {
        try {
            finishEncodedOutput(output, encoding);
        } catch (Exception cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    private void finishEncodedOutput(OutputStream output,
                                     ChunkTransferEncoding encoding) throws IOException {
        if (encoding == ChunkTransferEncoding.ZSTD) {
            ((ZstdOutputStreamNoFinalizer) output).closeWithoutClosingParentStream();
        } else if (encoding.isCompressed()) {
            output.close();
        } else {
            output.flush();
        }
    }

    @FunctionalInterface
    public interface TransferBody {
        void write(OutputStream output) throws IOException;
    }
}
