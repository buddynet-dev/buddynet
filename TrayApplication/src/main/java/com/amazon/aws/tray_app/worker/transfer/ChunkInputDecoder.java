package com.amazon.aws.tray_app.worker.transfer;

import com.github.luben.zstd.ZstdInputStream;
import net.jpountz.lz4.LZ4FrameInputStream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

@Component
public class ChunkInputDecoder {

    private static final int DOWNLOAD_BUFFER_BYTES = 1024 * 1024;

    public InputStream decode(ClientHttpResponse response,
                              InputStream encodedInput) throws IOException {
        PushbackInputStream input = new PushbackInputStream(encodedInput, 4);
        byte[] signature = input.readNBytes(4);
        if (signature.length > 0) {
            input.unread(signature);
        }

        String contentEncoding = response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
        if (contentEncoding != null) {
            return switch (contentEncoding.trim().toLowerCase(Locale.ROOT)) {
                case "zstd" -> new ZstdInputStream(input);
                case "lz4" -> new LZ4FrameInputStream(input);
                case "gzip" -> new GZIPInputStream(input, DOWNLOAD_BUFFER_BYTES);
                default -> decodedBySignature(input, signature);
            };
        }
        return decodedBySignature(input, signature);
    }

    private InputStream decodedBySignature(PushbackInputStream input,
                                           byte[] signature) throws IOException {
        if (isZstdFrameSignature(signature)) {
            return new ZstdInputStream(input);
        }
        if (isLz4FrameSignature(signature)) {
            return new LZ4FrameInputStream(input);
        }
        if (isGzipSignature(signature)) {
            return new GZIPInputStream(input, DOWNLOAD_BUFFER_BYTES);
        }
        return input;
    }

    private boolean isZstdFrameSignature(byte[] signature) {
        return signature.length >= 4
                && (signature[0] & 0xff) == 0x28
                && (signature[1] & 0xff) == 0xb5
                && (signature[2] & 0xff) == 0x2f
                && (signature[3] & 0xff) == 0xfd;
    }

    private boolean isLz4FrameSignature(byte[] signature) {
        return signature.length >= 4
                && (signature[0] & 0xff) == 0x04
                && (signature[1] & 0xff) == 0x22
                && (signature[2] & 0xff) == 0x4d
                && (signature[3] & 0xff) == 0x18;
    }

    private boolean isGzipSignature(byte[] signature) {
        return signature.length >= 2
                && (signature[0] & 0xff) == 0x1f
                && (signature[1] & 0xff) == 0x8b;
    }
}
