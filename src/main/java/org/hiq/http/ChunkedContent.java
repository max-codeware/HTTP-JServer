package org.hiq.http;

import org.jetbrains.annotations.NotNull;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.PrintWriter;

public class ChunkedContent extends Content {
    public final Headers headers;
    private boolean receivedFinalChunk;
    public final int maxHeadersSize;
    private int chunkRemaining;

    public ChunkedContent(HTTP.IO io) {
        this(io, HTTP.MaxHeadersSize);
    }

    public ChunkedContent(HTTP.IO io, int maxHeadersSize) {
        this.in = io.input();
        this.out = io.out();
        this.maxHeadersSize = maxHeadersSize;
        chunkRemaining = -1;
        receivedFinalChunk = false;
        headers = new Headers();
        closed = false;
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        ensureSendContinue();
        if (len == 0) return 0;

        nextChunk();

        if (receivedFinalChunk) return 0;

        int toRead = Math.min(len, chunkRemaining);
        int bytesRead = in.read(cbuf, off, toRead);

        if (bytesRead == 0)
            throw new EOFException("Invalid HTTP chunked content");

        chunkRemaining -= bytesRead;

        return bytesRead;
    }

    private void nextChunk() throws IOException {
        if (chunkRemaining > 0 || receivedFinalChunk) return;

        if (chunkRemaining != -1) readCrlf();

        chunkRemaining = readChunkSize();

        if (chunkRemaining == 0) {
            readTrailer();
            receivedFinalChunk = true;
        }
    }

    private void  readCrlf() throws IOException {
        char ch = (char) in.read();

        if (ch == '\r')
            ch = (char) in.read();
        if (ch != '\n')
            throw new IOException("Invalid HTTP chunked content: expected CRLF");
    }

    private int readChunkSize() throws IOException {
        String chunkSize;
        String line = readLine(maxHeadersSize);

        var index = line.indexOf(';');
        if (index > -1)
            chunkSize = line.substring(0, index);
        else
            chunkSize = line;

        try {
            return Integer.valueOf(chunkSize, 16);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid HTTP chunked content: invalid chunk size");
        }
    }

    private String readLine(int maxChars) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while (sb.length() < maxChars && (c = in.read()) != -1) {
            if (c == '\n')
                break;
            sb.append((char) c);
        }
        return sb.toString();
    }

    private void readTrailer() throws IOException {
        var maxSize = maxHeadersSize;

        while (true) {
            String line = readLine(maxSize + 1);
            if (line.isEmpty()) break;
            // The line length actually assumed as the number of bytes read;
            maxSize -= line.length();

            if (maxSize == 0)
                throw new IOException("Trailing headers too long");

            var headerLine = HTTP.parseHeader(line);
            if (!headers.add(headerLine.name, headerLine.value)) break;
        }
    }

    @Override
    public boolean closed() {
        return receivedFinalChunk || super.closed();
    }
}
