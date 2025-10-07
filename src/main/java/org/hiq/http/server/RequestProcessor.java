package org.hiq.http.server;

import org.hiq.http.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.Arrays;
import java.util.logging.Logger;

public class RequestProcessor {
    private final Logger log = Logger.getLogger("http.server");
    public int maxRequestLineSize = HTTP.MaxRequestLineSize;
    public int maxHeadersSize = HTTP.MaxHeadersSize;

    private final Handler handler;
    private boolean wantsClose = false;

    public RequestProcessor(Handler handler) {
        this.handler = handler;
    }

    public void close() {
        wantsClose = true;
    }

    public void process(HTTP.IO io) {
        log.info("Processing a request");

        Response response = new Response(io.out());

        try {
            while (!wantsClose) {
                Request request;
                try {
                    request = Request.fromIO(io, maxRequestLineSize, maxHeadersSize);
                } catch (HTTP.StatusException e) {
                    response.respondWithStatus(e.getStatus());
                    return;
                }

                if (request == null) break;

                System.out.println(request);

                response.reset();

                response.version(request.version);
                if (request.keepAlive())
                    response.headers.set(Headers.CONNECTION, "keep-alive");

                Context context = new Context(request, response);

                try {
                    this.handler.call(context);
                } catch (Exception e) {
                    log.info(e.toString() + "\n" + Arrays.toString(e.getStackTrace()));
                    if (!response.closed() && !response.wroteHeaders()) {
                        response.respondWithStatus(Status.INTERNAL_SERVER_ERROR);
                    }
                } finally {
                    System.out.println(response.headers);
                    response.close();
                }

                io.out().flush();

                // Close connection if request or response don't say differently
                if (!request.keepAlive() || !HTTP.keepAlive(response)) {
                    break;
                }

                final Content body = request.body;
                if (body instanceof FixedLengthContent) {
                    if (((FixedLengthContent) body).readRemaining() > 0) break;
                } else if (body instanceof ChunkedContent) {
                    if (!body.closed()) break;
                }
            }
        } catch (IOException e) {
            // Ignore
        }
    }
}
