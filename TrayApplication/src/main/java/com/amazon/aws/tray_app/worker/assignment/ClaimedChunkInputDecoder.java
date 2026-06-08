package com.amazon.aws.tray_app.worker.assignment;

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
class ClaimedChunkInputDecoder {

    private static final int DOWNLOAD_BUFFER_BYTES = 1024 * 1024;

    InputStream decode(ClientHttpResponse response, InputStream encodedInput) throws IOException {
        PushbackInputStream input = new PushbackInputStream(encodedInput, 4);
        byte[] signature = input.readNBytes(4);
        if (signature.length > 0) {
            input.unread(signature);
        }

        String contentEncoding = response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
        if (isLz4ContentEncoding(contentEncoding) || isLz4FrameSignature(signature)) {
            return new LZ4FrameInputStream(input);
        }
        if (isGzipContentEncoding(contentEncoding) || isGzipSignature(signature)) {
            return new GZIPInputStream(input, DOWNLOAD_BUFFER_BYTES);
        }
        return input;
    }

    private boolean isLz4ContentEncoding(String contentEncoding) {
        return contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("lz4");
    }

    private boolean isGzipContentEncoding(String contentEncoding) {
        return contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip");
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
