package org.hiq.http.server.handlers;

import jakarta.mail.MessagingException;
import org.hiq.http.Content;
import org.hiq.http.HTTP;
import org.hiq.http.Headers;
import org.hiq.http.Status;
import org.hiq.http.server.Context;
import org.hiq.http.server.Handler;
import org.hiq.http.server.Response;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeBodyPart;

public class StaticFileHandler extends Handler {
    private static final int DEFAULT_BUFFER_SIZE = 16384;

    private final Duration TIME_DRIFT =  Duration.ofMillis(10);
    private Path publicDir;
    private boolean fallThrough;
    private boolean directoryListing;

    public StaticFileHandler(String publicDir, boolean fallThrough, boolean directoryListing) {
        this.publicDir = Paths.get(publicDir).toAbsolutePath().normalize();
        this.fallThrough = fallThrough;
        this.directoryListing = directoryListing;
    }

    @Override
    public void call(Context context) throws IOException {
        String method = context.getRequest().method;
        if (!Objects.equals(method, "GET") && !Objects.equals(method, "HEAD")) {
            if (fallThrough)
                callNext(context);
            else {
                context.getResponse().status(Status.METHOD_NOT_ALLOWED);
                context.getResponse().headers.add("Allow", "GET, HEAD");
            }
            return;
        }

        var originalPath = context.getRequest().path();
        var isDirPath = originalPath.endsWith("/");
        var decodedPath = requestPath(URLDecoder.decode(originalPath, StandardCharsets.UTF_8));

        if (decodedPath.indexOf('\0') > -1) {
            context.getResponse().respondWithStatus(Status.BAD_REQUEST);
            return;
        }


        Path root = Paths.get("/");

        var requestPath = Paths.get(decodedPath);
        var expandedPath = root.resolve(requestPath).normalize();
        var filePath = publicDir.resolve(Paths.get(decodedPath.substring(1))).normalize();

        BasicFileAttributes fileInfo = null;
        try {
            fileInfo = Files.readAttributes(filePath, BasicFileAttributes.class);
        } catch (IOException e) {
            callNext(context);
            return;
        }

        var isDir = directoryListing  && fileInfo != null && fileInfo.isDirectory();
        var isFile = fileInfo != null && fileInfo.isRegularFile();


        if (!requestPath.equals(expandedPath) || isDir && !isDirPath) {
            var redirectPath = expandedPath;
            if (isDir && !isDirPath && !expandedPath.toString().endsWith("/"))
                redirectPath = Paths.get(expandedPath + "/");

            redirectTo(context, redirectPath);
            return;
        }

        context.getResponse().headers.set("Accept-Ranges","bytes");
        
        if (isDir) {
            context.getResponse().setContentType("text/html; charset=utf-8");
            directoryListing(context.getResponse(), requestPath, filePath);
        } else if (isFile) {
           var lastModified = fileInfo.lastModifiedTime();
           addCacheHeaders(context.getResponse().headers, lastModified);

           if (cacheRequest(context, lastModified)) {
               context.getResponse().status(Status.NOT_MODIFIED);
               return;
           }

            var contentType = Files.probeContentType(filePath);
            context.getResponse().setContentType(contentType != null ? contentType : "application/octet-stream");

            if (context.getRequest().headers.includeWord("AcceptEncoding", "gzip")) {
                var gzFilePath = Paths.get(filePath.toString() + ".gz");
                try {
                    var gzFileInfo = Files.readAttributes(gzFilePath, BasicFileAttributes.class);
                    filePath = gzFilePath;
                    fileInfo = gzFileInfo;
                    context.getResponse().headers.set("Content-Encoding", "gzip");
                } catch (IOException e) {
                    // File doesn't exist. Nothing to do.
                }
            }

            try (RandomAccessFile file = new RandomAccessFile(filePath.toString(), "r")) {
                var rangeHeader = context.getRequest().headers.fetch("Range");
                if (rangeHeader != null) {
                    rangeHeader = lchop(rangeHeader, "bytes=");

                    if (rangeHeader == null) {
                        context.getResponse().headers.set("Content-Range", "bytes */" + fileInfo.size());
                        context.getResponse().status(Status.RANGE_NOT_SATISFIABLE);
                        context.getResponse().close();
                        return;
                    }

                    var ranges = parseRange(rangeHeader, fileInfo.size());
                    if (ranges == null) {
                        context.getResponse().respondWithStatus(Status.BAD_REQUEST);
                        return;
                    }

                    if (fileInfo.size() == 0 && ranges.size() == 1 && ranges.getFirst().begin() == 0) {
                        context.getResponse().status(Status.OK);
                        return;
                    }

                    // If any of the ranges start beyond the end of the file, we return an
                    // HTTP 416 Range Not Satisfiable.
                    // See https://www.rfc-editor.org/rfc/rfc9110.html#section-14.1.2-11.1
                    BasicFileAttributes finalFileInfo = fileInfo;
                    if (ranges.stream().anyMatch((range) -> {
                        return range.begin() >= finalFileInfo.size();
                    })) {
                        context.getResponse().headers.set("Content-Range", "bytes */" + fileInfo.size());
                        context.getResponse().status(Status.RANGE_NOT_SATISFIABLE);
                        context.getResponse().close();
                        return;
                    }

                    ranges = ranges.stream().map((range) ->
                            new Range(range.begin(), Math.min(range.end(), finalFileInfo.size()))
                    ).toList();

                    context.getResponse().status(Status.PARTIAL_CONTENT);

                    if (ranges.size() == 1) {
                        var range = ranges.getFirst();
                        file.seek(range.begin());
                        context.getResponse().headers.set("Content-Range", "bytes " + range.begin() + "-" + range.end() + "/" + fileInfo.size());
                        copyContent(file, context.getResponse(), range.size());
                    } else {
                        MimeMultipart multipart = new MimeMultipart("byterange");

                        contentType = context.getResponse().headers.fetch("Content-Type");
                        context.getResponse().headers.set("Content-Type", multipart.getContentType());

                        for (var range : ranges) {
                            try {
                                file.seek(range.begin());
                                var bodypart = new MimeBodyPart();
                                bodypart.setHeader("Content-Range", "bytes " + range.begin() + "-" + range.end() + "/" + fileInfo.size());
                                bodypart.setHeader("Content-Length", String.valueOf(range.size()));
                                if (contentType != null) bodypart.setHeader("Content-Type", contentType);
                                bodypart.setText(getContent(file, range.size()));
                                multipart.addBodyPart(bodypart);
                            } catch (IOException e) {
                            } catch (MessagingException e) {
                            }
                        }
                        try {
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            multipart.writeTo(baos);
                            context.getResponse().setContentLength(baos.size());
                            context.getResponse().write(baos.toString());
                        } catch (MessagingException e) {
                        }
                    }
                } else {
                    System.out.println("Transferring page");
                    context.getResponse().status(Status.OK);
                    context.getResponse().setContentLength((int) fileInfo.size());
                    copyContent(file, context.getResponse());
                }
            }
        } else {
            callNext(context);
        }

    }

    private String getContent(RandomAccessFile file, long range) throws IOException {
        try (InputStreamReader in = new InputStreamReader(new FileInputStream(file.getFD())))
        {
            char[] cbuff = new char[(int) range];
            int read = in.read(cbuff, 0, (int) range);
            if (read >= 0)
               return String.valueOf(cbuff);
            else
                throw new IOException("Could not read from file");
        }
    }

    private void copyContent(RandomAccessFile file, Writer writer, long range) throws IOException {
        try (InputStreamReader in = new InputStreamReader(new FileInputStream(file.getFD())))
        {
            char[] cbuff = new char[(int) range];
            int read = in.read(cbuff, 0, (int) range);
            if (read >= 0)
                writer.write(cbuff, 0, read);
        }
    }

    private void copyContent(RandomAccessFile file, Writer writer) throws IOException {
        try (InputStreamReader in = new InputStreamReader(new FileInputStream(file.getFD())))
        {
            char[] cbuff = new char[DEFAULT_BUFFER_SIZE];
            int read;
            while ((read = in.read(cbuff, 0, DEFAULT_BUFFER_SIZE)) >= 0) {
                System.out.println(Arrays.toString(cbuff));
                writer.write(cbuff, 0, read);
            }
        }
    }

    private String lchop(String string, String prefix) {
        if (string.startsWith(prefix))
            return string.substring(prefix.length());
        return null;
    }

    private List<Range> parseRange(String rangeHeader, long fileSize) {
        List<Range> list = new ArrayList<>();
        for (var range : rangeHeader.split(",")) {
            var partitions = partition(range.replaceAll(" ", ""), "-");
            if (partitions[1].isEmpty()) return null;
            Long start, finish;
            try {
                start = Long.parseLong(partitions[0]);
            } catch (NumberFormatException e) {
                if (!partitions[0].isEmpty())
                  return null;
                start = null;
            }
            if (partitions[2].isEmpty()) {
                if (partitions[0].isEmpty()) return null;
                finish = fileSize;
            } else {
                try {
                    finish  = Long.parseLong(partitions[2]);
                } catch (NumberFormatException e) {
                    return null;
                }
            }

            if (fileSize == 0) {
                if (start != null) {
                    list.add(new Range(1, 0));
                    return list;
                } else if (finish == 0) {
                    return null;
                } else {
                    start = finish = 0L;
                }
            } else if (start == null) {
                start = Math.max(fileSize - finish, 0L);
                finish = fileSize - 1;
            }

            if (!(0 <= start && start <= finish)) return null;
            var _range = new Range(Math.toIntExact(start), Math.toIntExact(finish));
            list.add(_range);
        }
        if (list.isEmpty()) return null;
        return list;
    }

    private String[] partition(String string, String separator) {
        var index = string.indexOf(separator);
        if (index < 0) return new String[] {string, "", ""};
        var left = string.substring(0, index);
        var right = string.substring(index + separator.length());
        return new String[] {left, separator, right};
    }

    protected String requestPath(String path) {
        return path;
    }

    private void addCacheHeaders(Headers responseHeaders, FileTime lastModified) {
        responseHeaders.set("Etag", etag(lastModified));
        responseHeaders.set("Last-Modified", HTTP.formatTime(lastModified));
    }

    private String etag(FileTime time) {
        return "W/" + time.toInstant().getEpochSecond();
    }

    private boolean cacheRequest(Context context, FileTime time) {
      return false;
    }

    protected void redirectTo(Context context, Path path) {}

    private void directoryListing(Response out, Path requestPath, Path path) {
    }

    private record Range(long begin, long end) {
        public long size() {
            return end >= begin ? end - begin + 1 : 0;
        }
    }
}
