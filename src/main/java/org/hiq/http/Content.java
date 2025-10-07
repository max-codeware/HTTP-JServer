package org.hiq.http;

import java.io.*;

public abstract class Content extends Reader {
    public final String CONTINUE = "HTTP/1.1 100 Continue\r\n\r\n";
    public boolean expectsContinue = false;
    private boolean continueSent = false;
    protected PrintWriter out;
    protected BufferedReader in;
    protected boolean closed = false;

    public void close() throws IOException {
        expectsContinue = false;
        in.close();
        closed = true;
    }

    public boolean closed() { return closed; }

    protected void ensureSendContinue() {
        if (!expectsContinue || continueSent) return;
        out.write(CONTINUE);
        out.flush();
        continueSent = true;
    }
}

