package org.hiq.http;

import java.io.BufferedReader;
import java.io.IOException;

import org.jetbrains.annotations.NotNull;

public class FixedLengthContent extends Content {
    private int remaining;

    public FixedLengthContent(HTTP.IO io, int contentLength) {
        this.in = io.input();
        this.out = io.out();
        this.remaining = contentLength;
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        if (remaining <= 0) return -1;
        ensureSendContinue();
        int result = in.read(cbuf, off, len);
        if (result != -1) remaining -= result;
        return result;
    }

    public int readRemaining() { return remaining; }
}
