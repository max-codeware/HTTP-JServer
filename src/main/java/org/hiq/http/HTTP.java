package org.hiq.http;

import org.hiq.http.server.Response;
import org.jetbrains.annotations.NotNull;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.attribute.FileTime;
import java.sql.Time;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public final class HTTP {
    // Default maximum permitted size (in bytes) of the request line in an HTTP request.
    public static final int MaxRequestLineSize = 8192; // 8 KB

    // Default maximum permitted combined size (in bytes) of the headers in an HTTP request.
    public static final int MaxHeadersSize = 16_384; // 16 KB

    public static final Charset encoding = Charset.defaultCharset();

    public static final List<String> methods = Arrays.asList("GET", "HEAD", "POST", "PUT", "DELETE", "CONNECT", "OPTIONS", "PATCH", "TRACE");
    public static final List<String> supportedVersions = Arrays.asList("HTTP/1.0", "HTTP/1.1");

    public enum BodyType {
        OnDemand,
        Prohibited,
        Mandatory
    }

    private HTTP() {}

    public static boolean keepAlive(Response message) {
        String connHeader = message.headers.fetch(Headers.CONNECTION);
        return implKeepAlive(connHeader, message.version());
    }

    public static boolean keepAlive(Request message) {
        String connHeader = message.headers.fetch(Headers.CONNECTION);
        return implKeepAlive(connHeader, message.version);
    }

    private static boolean implKeepAlive(String connHeader, String version) {
        String connection = (connHeader != null ? connHeader : "") .toLowerCase();

        return switch (connection) {
            case "keep-alive" -> true;
            case "close", "upgrade" -> false;
            default -> !version.equals("HTTP/1.0");
        };
    }

    public static HeaderLine readHeaderLine(BufferedReader input, int maxSize) {
        try {
            String line = input.readLine();
            if (line != null) {
                int bytesize;
                if ((bytesize = stringBytesize(line)) > maxSize)
                    return new HeaderLine("", "", maxSize);

                if (line.isEmpty())
                    return new EndOfRequest();

                return parseHeader(line, bytesize);
            }
        } catch (IOException e) {
            // Nothing to do
        }
        return null;
    }

    public static Request parseHeadersAndBody(IO io, int maxHeadersSize, RequestFactory factory) throws StatusException, Response.ClientException {
        return parseHeadersAndBody(io, BodyType.OnDemand, true, maxHeadersSize, factory);
    }

    public static Request parseHeadersAndBody(IO io, BodyType bodyType, boolean decompress, int maxHeadersSize, RequestFactory factory) throws StatusException, Response.ClientException {
       Headers headers = new Headers();

       int maxSize = maxHeadersSize;

       HeaderLine line;
       while ((line = readHeaderLine(io.input(), maxSize)) != null) {
           if (line instanceof EndOfRequest) {
               Class<?> bodyClass = null;
               Content body = null;
               Integer contentLength = contentLength(headers);

               if (bodyType == BodyType.Prohibited) {
                   // bodyClass = null;
               } else if (contentLength != null) {
                   bodyClass = FixedLengthContent.class;
               } else if (Objects.equals(headers.fetch("Transfer-Encoding"), "chunked")) {
                   bodyClass = ChunkedContent.class;
               } else if (bodyType == BodyType.Mandatory) {
                   bodyClass = UnknownLengthContent.class;
               }

               if (decompress && bodyClass != null) {
                   String encoding = headers.fetch("Content-Encoding");
                   InflaterInputStream reader = null;
                   switch (encoding) {
                       case "gzip": {
                           try {
                               reader = new GZIPInputStream(io.rawIn());
                           } catch (NullPointerException e) {
                               // Shall not happen
                           } catch (Exception e) {
                               throw new Response.ClientException("Error while decompressing request body", e);
                           }
                           break;
                       }
                       case "deflate": {
                           reader = new InflaterInputStream(io.rawIn());
                           break;
                       }
                       default: {
                           // nothing
                       }
                   }
                   body = makeBody(
                           bodyClass,
                           io,
                           contentLength
                   );
               } else if (bodyClass != null)
                   body = makeBody(bodyClass, io, contentLength);

               if (body != null && expectsContinue(headers))
                   body.expectsContinue = true;

               return factory.call(headers, body);
           } else { // it's a header line
               maxSize -= line.bytesize;

               if (maxSize <= 0)
                   throw new StatusException(Status.REQUEST_HEADER_FIELDS_TOO_LARGE);

               if (!headers.add(line.name, line.value))
                   throw new StatusException(Status.BAD_REQUEST);
           }
       }
       return null;
    }

    public static HeaderLine parseHeader(final String header) {
        return parseHeader(header, -1);
    }

    private static HeaderLine parseHeader(final String header, int bytesize) {
        // Header format: "Server: nginx"
        int index = header.indexOf(':');
        String name = header.substring(0, index);

        index = header.lastIndexOf(' ', index + 1);
        String value = header.substring(index + 1);

        return new HeaderLine(name, value, bytesize);
    }

    private static Content makeBody(Class<?> bodyClass, HTTP.IO io, Integer contentLength) {
        if (bodyClass != null) {
            try {
                if (contentLength != null && bodyClass == FixedLengthContent.class)
                    return (FixedLengthContent) bodyClass.getConstructor(HTTP.IO.class, int.class)
                            .newInstance(io, contentLength);
                else
                    return (FixedLengthContent) bodyClass.getConstructor(HTTP.IO.class)
                            .newInstance(io);
            } catch (Exception e) {
                // Nothing to do. Shall we stay silent?
            }
        }
        return null;
    }

    public static Integer contentLength(Headers headers) {
        var lengthHeaders = headers.get("Content-Length");
        if (lengthHeaders != null) {
            var firstHeader = lengthHeaders.getFirst();
            if (lengthHeaders.size() > 1 && lengthHeaders.stream().anyMatch(header -> !Objects.equals(header, firstHeader))) {
                throw new IllegalArgumentException("Multiple Content-Length headers received did not match: " + lengthHeaders);
            }
            return Integer.valueOf(firstHeader);
        }
        return null;
    }

    public static int stringBytesize(final String string) {
        return string.getBytes(encoding).length;
    }

    public static String formatTime(FileTime time) {
        return "";
    }

    public static boolean expectsContinue(Headers headers) {
        var expect = headers.fetch("Expect");
        return expect != null && expect.equalsIgnoreCase("100-continue");
    }

    public static class HeaderLine {
        public final String name;
        public final String value;
        public final int bytesize;

        public HeaderLine(String name, String value, int bytesize) {
            this.name = name;
            this.value = value;
            this.bytesize = bytesize;
        }
    }

    public static final class EndOfRequest extends HeaderLine {
        public EndOfRequest() {
            super("", "", 0);
        }
    }

    public interface RequestFactory {
        Request call(Headers headers, Content content);
    }

    public static class StatusException extends Exception {
        private final Status status;
        public StatusException(Status status) {
            this.status = status;
        }

        public Status getStatus() { return status; }
    }

    public record IO(InputStream rawIn, BufferedReader input, OutputStream rawOut, PrintWriter out) {}
}
