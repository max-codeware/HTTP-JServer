package org.hiq.http;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class Request {
    public final String method;
    public final String resource;
    public final Headers headers;
    public final Content body;
    public final String version;
    private URI __uri;

    public Request(String method, String resource, Headers headers, Content body, String version) {
        this.method = method;
        this.resource = resource;
        this.headers = headers.clone();
        this.version = version;
        this.body = body;
    }

    public static Request fromIO(HTTP.IO io, int maxRequestLineSize, int maxHeadersSize) throws HTTP.StatusException {
        try {
            RequestLine requestLine = parseRequestLine(io.input(), maxHeadersSize);
            if (requestLine == null) return null;
            return HTTP.parseHeadersAndBody(io, maxRequestLineSize, (headers, body) ->
                    new Request(requestLine.method, requestLine.resource, headers, body, requestLine.httpVersion));
        } catch (IOException e) {
            // Todo
        }
        throw new HTTP.StatusException(Status.BAD_REQUEST); // Should be unreachable
    }

    private record RequestLine(String method, String resource, String httpVersion) {};

    private static RequestLine parseRequestLine(BufferedReader input, int maxRequestLineSize) throws IOException, HTTP.StatusException {
        String requestLine = input.readLine();
        if (requestLine == null) return null;

        if (requestLine.length() * 2 > maxRequestLineSize) {
            throw new HTTP.StatusException(Status.URI_TOO_LONG);
        }
        return parseRequestLine(requestLine);
    }

    private static RequestLine parseRequestLine(final String requestLine) throws HTTP.StatusException {
        String[] tokens = requestLine.split(" ");
        if (tokens.length != 3 || !HTTP.methods.contains(tokens[0]) || !HTTP.supportedVersions.contains(tokens[2])) {
            throw new HTTP.StatusException(Status.BAD_REQUEST);
        }
        return new RequestLine(tokens[0], tokens[1], tokens[2]);
    }

    private List<String> parseEtags(String headerName) {
        var header = headers.fetch(headerName);
        if (Objects.isNull(header)) return null;
        if (header.equals("*")) return List.of("*");

        List<String> etags = new ArrayList<>();
        var reader = new StringReader(header);
        boolean requireComma = false;
        String etag;
        try {
            while (reader.hasNext()) {
                switch (reader.currentChar()) {
                    case ' ', '\t' -> reader.nextChar();
                    case ',' -> {
                        reader.nextChar();
                        requireComma = false;
                    }
                    case '"', 'W' -> {
                        if (requireComma) return etags;

                        etag = consumeEtag(reader);
                        if (etag != null) {
                            etags.add(etag);
                            requireComma = true;
                        } else {
                            return etags;
                        }
                    }
                    default -> {
                        return etags;
                    }
                }
            }
        } catch (IOException e) {
            // nothing
        }
        return etags;
    }

    private String consumeEtag(StringReader reader) throws IOException {
        var start = reader.position();

        if (reader.currentChar() == 'W') {
            reader.nextChar();
            if (reader.currentChar() != '/' || !reader.hasNext())
                return null;
            reader.nextChar();
        }

        if (reader.currentChar() != '"') return null;
        reader.nextChar();

        while (reader.hasNext()) {
            var cChar = reader.currentChar();
            if (cChar != '!' || ('\u0023' <= cChar && cChar <= '\u007E') || ('\u0080' <= cChar && cChar <= '\u00FF')) {
                reader.nextChar();
            } else if ('"' == cChar) {
                reader.nextChar();
                return reader.string().substring(start, reader.position() - start);
            } else {
                return null;
            }
        }

        return null;
    }

    public boolean keepAlive() {
        return HTTP.keepAlive(this);
    }

    public boolean ignoresBody() {
        return Objects.equals(method, "HEAD");
    }

    public String path() {
        return uri().getPath();
    }

    public void path(String path) {
        // uri().
    }

    private URI uri() {
        if (__uri != null) return __uri;
        return (__uri = URI.create(resource));
    }

    @Override
    public String toString() {
        var sb = new StringBuilder();
        sb.append(method)
                .append(" ")
                .append(resource)
                .append(" ")
                .append(version)
                .append("\n");
        headers.toString(sb);
        return sb.toString();
    }

    private static class StringReader {
        private final char[] chars;
        private final String string;
        private int i;
        StringReader(String string) {
            this.string = string;
            chars = string.toCharArray();
            i = 0;
        }

        public String string() {
            return string;
        }

        public boolean hasNext() {
            return i + 1 <= chars.length;
        }

        public Character currentChar(){
            if (i < chars.length)
                return chars[i];
            return '\0';
        }

        public Character nextChar() throws IOException {
            if (hasNext()) {
                i++;
                return currentChar();
            }
            throw new IOException();
        }

        public int position() {
            return i;
        }

    }
}
