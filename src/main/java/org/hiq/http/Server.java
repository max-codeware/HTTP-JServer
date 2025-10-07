package org.hiq.http;

import com.sun.net.httpserver.HttpServer;
import org.hiq.http.server.Handler;
import org.hiq.http.server.RequestProcessor;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

public class Server {
    private final Logger log = Logger.getLogger("http.server");
    private final List<ServerSocket> serverSockets = new ArrayList<>();
    private boolean closed = false;
    private boolean listening = false;
    private RequestProcessor processor;

    public boolean isClosed() {
        return closed;
    }

    public boolean isListening() {
        return listening;
    }

    public Server(Handler handler) {
        this.processor = new RequestProcessor((handler));
    }

    public Server(List<Handler> handlers) {
        if (handlers.isEmpty()) throw new IllegalArgumentException("At least one handler should be specified");
        for (int i = 0; i < handlers.size() -2; i++) {
            handlers.get(i).next(handlers.get(i + 1));
        }
        this.processor = new RequestProcessor((handlers.getFirst()));
    }

    public void bind(ServerSocket serverSocket) throws Exception {
        if (listening) { throw new Exception("Can't add socket to running server"); }
        if (closed) { throw new Exception("Can't add socket to closed server"); }

        serverSockets.add(serverSocket);
    }

    public void listen() {
        listening = true;
        List<Thread> threads = new ArrayList<>();
        for (ServerSocket serverSocket : serverSockets) {
            Thread thread = Thread.ofVirtual().start(() -> {
                try (serverSocket) {
                    while (true) {
                        try {
                            log.info("Server listening");
                            Socket socket = serverSocket.accept();
                            log.info("Client connected " + socket);
                            dispatch(socket);
                        } catch (Exception e) {
                            handleException(e);
                            if (!(e instanceof SocketTimeoutException)) {
                                break;
                            }
                        }
                    }
                } catch (IOException e) {
                    log.severe("Exception while closing a server socket: " + e);
                }
            });
            threads.add(thread);
        }


        for (Thread thread : threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                // nothing
            }
        }
    }

    private void handleException(Exception e) {
        log.severe("Exception while connecting a new socket: " + e.toString());
    }

    private void dispatch(Socket socket) {
        Thread.ofVirtual().start(() -> {
            handleClient(socket);
        });
    }

    private void handleClient(Socket socket) {
        try (socket) {
            InputStream rawIn = socket.getInputStream();
            BufferedReader in = new BufferedReader(new InputStreamReader(rawIn));
            OutputStream rawOut = socket.getOutputStream();
            PrintWriter out = new PrintWriter(rawOut);

            HTTP.IO io = new HTTP.IO(rawIn, in, rawOut, out);

            this.processor.process(io);
        } catch (IOException e) {
            log.severe("Exception while creating IO streams: " + e);
        }
        log.info("Client handled");
    }
}
