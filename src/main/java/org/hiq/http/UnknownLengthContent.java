package org.hiq.http;

import org.jetbrains.annotations.NotNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;

public class UnknownLengthContent extends Content {

    public UnknownLengthContent(HTTP.IO io) {
        this.in = io.input();
        this.out = io.out();
    }

    @Override
    public int read( char[] cbuf, int off, int len) throws IOException {
        ensureSendContinue();
        return in.read(cbuf, off, len);
    }
}
