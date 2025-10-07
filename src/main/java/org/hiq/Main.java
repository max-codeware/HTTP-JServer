package org.hiq;

import org.hiq.http.Headers;
import org.hiq.http.Server;
import org.hiq.http.Status;
import org.hiq.http.server.Context;
import org.hiq.http.server.Handler;
import org.hiq.http.server.Response;
import org.hiq.http.server.handlers.StaticFileHandler;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;

class MyHandler extends Handler {
    public void call(Context context) throws IOException {
        Response response = context.getResponse();
        response.respondWithStatus(Status.NOT_FOUND, "Page not found");
        response.headers.set(Headers.CONNECTION, "close");
        System.out.println(context.getRequest().version);
    }
}

public class Main {
    public static void main(String[] args) throws Exception {
        ServerSocket socket = new ServerSocket(8080);
        Server server = new Server( List.of(
                new StaticFileHandler("./pages", true, true),
                new MyHandler()
        ));

        server.bind(socket);
        server.listen();
    }
}