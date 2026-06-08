package com.amazon.aws.tray_app.source.task.transfer;

import java.io.IOException;
import java.io.OutputStream;

public final class CountingOutputStream extends OutputStream {

    private final OutputStream delegate;
    private long bytesWritten;

    public CountingOutputStream(OutputStream delegate) {
        this.delegate = delegate;
    }

    @Override
    public void write(int value) throws IOException {
        delegate.write(value);
        bytesWritten++;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        delegate.write(buffer, offset, length);
        bytesWritten += length;
    }

    @Override
    public void flush() throws IOException {
        delegate.flush();
    }

    public long bytesWritten() {
        return bytesWritten;
    }
}
