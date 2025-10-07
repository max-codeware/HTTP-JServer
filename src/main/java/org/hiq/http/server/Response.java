package org.hiq.http.server;

import org.hiq.http.Headers;
import org.hiq.http.Status;
import org.jetbrains.annotations.NotNull;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public class Response extends Writer {
    private String version;
    public final Headers headers;
    public final PrintWriter io;
    private Status status;
    private String statusMessage;
    private boolean wroteHeaders;
    public Output output;
    private final Output originalOutput;


    public Response(PrintWriter io) {
        this(io, "HTTP/1.1");
    }

    public Response(PrintWriter io, String version) {
        this.io = io;
        this.version = version;
        this.headers = new Headers();
        this.status = Status.OK;
        this.wroteHeaders = false;
        this.output = this.originalOutput = new Output(io);
        this.output.setResponse(this);
    }

    public String version() {
        return this.version;
    }

    public void version(String version) throws IOException {
        checkHeaders();
        this.version = version;
    }

    public Status status() {
        return this.status;
    }

    public void status(Status status) throws IOException {
        checkHeaders();
        this.status = status;
    }

    public String statusMessage() {
        return (statusMessage != null) ? statusMessage : status.description();
    }

    public void statusMessage(String statusMessage) throws IOException {
        checkHeaders();
        this.statusMessage = statusMessage;
    }

    public void reset() {
        headers.clear();
        // cookies
        status = Status.OK;
        statusMessage = null;
        wroteHeaders = false;
        output = originalOutput;
        originalOutput.reset();
    }

    @Override
    public void write(char[] cbuf, int off, int len) throws IOException {
        if (cbuf.length > 0) output.write(cbuf, off, len);
    }

    @Override
    public void write(String message) throws IOException {
        if (!message.isEmpty()) output.write(message);
    }

    @Override
    public void flush() throws IOException {
        output.flush();
    }

    public void close() throws IOException {
        if (!closed()) output.close();
    }

    public boolean closed() { return output.closed(); }

    public void setContentType(String contentType) throws IOException {
        checkHeaders();
        headers.set("Content-Type", contentType);
    }

    public void setContentLength(int contentLength) throws IOException {
        checkHeaders();
        headers.set("Content-Length", String.valueOf(contentLength));
    }


    public void respondWithStatus(Status status) throws IOException {
        respondWithStatus(status, "");
    }

    public void respondWithStatus(Status status, String message) throws IOException {
        checkHeaders();
        reset();
        this.status = status;
        this.statusMessage = message = message.isEmpty() ? this.status.description() : message;
        setContentType("text/plain");
        StringBuilder sb = new StringBuilder();
        sb.append(this.status.value())
                .append(" ")
                .append(message)
                .append('\n');
        try {
            output.write(sb.toString());
        } catch (IOException e) {
            // Nothing
        }
        close();
    }

    private void checkHeaders() throws IOException {
        if (originalOutput.closed()) throw new IOException("Closed stream");
        if (wroteHeaders) throw new IOException("Headers already sent");
    }

    public boolean wroteHeaders() { return this.wroteHeaders; }

    public void writeHeaders() {
        StringBuilder sb = new StringBuilder();
        sb.append(version)
                .append(' ')
                .append(String.valueOf(status.value()))
                .append(' ')
                .append(statusMessage())
                .append("\r\n");
        headers.toString(sb);
        sb.append("\r\n");
        io.append(sb);
        System.out.println(sb);
        wroteHeaders = true;
    }

    static class Output extends Writer {
        private boolean closed;
        private Response response;
        private int outCount;
        private boolean chunked;
        private final PrintWriter io;

        Output(PrintWriter io) {
            this.io = io;
            this.chunked = false;
            this.closed = false;
        }

        void reset() {
            this.outCount = 0;
            this.chunked = false;
            this.closed = false;
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            unbufferedWrite(cbuf, off, len);
        }

        @Override
        public void flush() throws IOException {
            unbufferedFlush();
        }

        @Override
        public void close() throws IOException {
            System.out.println("outcount ->" + outCount);
            if (closed) return;

            Status status = response.status;
            boolean setContentLength = !(status == Status.NOT_MODIFIED || status == Status.NO_CONTENT || status.isInformational());

            if (!response.wroteHeaders() && !response.headers.hasKey("Transfer-Encoding") && !response.headers.hasKey("Content-Length") && setContentLength)
                response.setContentLength(outCount);

            ensureHeadersWritten();

            this.closed = true;

            if (chunked) {
                io.append("0\r\n\r\n");
                io.flush();
            }
        }

        private void unbufferedWrite(char[] cbuf, int off, int len) throws IOException {
            if (cbuf.length == 0) return;
            checkChunked();

            ensureHeadersWritten();

            if (this.chunked) {
                io.write(Integer.toString(len, 16));
                io.write("\r\n");
                io.write(cbuf, off, len);
                io.write("\r\n");
            } else
                io.write(cbuf, off, len);
            outCount += len;
        }

        private void checkChunked() {
            if (Objects.equals(response.headers.fetch("Transfer-Encoding"), "chunked"))
                this.chunked = true;
            else if (!response.wroteHeaders()) {
                if (!Objects.equals(response.version, "HTTP/1.0") && response.headers.hasKey("Content-Length")) {
                    response.headers.set("Transfer-Encoding", "chunked");
                    this.chunked = true;
                }
            }
        }

        private void unbufferedClose() { closed = true; }

        private void unbufferedFlush() throws ClientException{
            if (io.checkError()) {
                unbufferedClose();
                // Cannot catch what exception occurred when flushing IO
                throw new ClientException("Error while flushing data to the client");
            }
        }

        void ensureHeadersWritten() {
            if (!response.wroteHeaders()) {
                // todo Cookies stuff
                response.writeHeaders();
            }
        }

        void setResponse(Response response) {
            this.response = response;
        }

        boolean closed() { return closed; }
    }

    public static class ClientException extends IOException {
        public ClientException(String message) {
            super(message);
        }

        public ClientException(String message, Exception cause) {
            super(message, cause);
        }
    }
}
