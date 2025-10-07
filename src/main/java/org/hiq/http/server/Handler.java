package org.hiq.http.server;

import org.hiq.http.Status;

import java.io.IOException;

public abstract class Handler {
    private Handler next = null;

    public abstract void call(Context context) throws IOException;

     public void next(Handler handler) {
        next = handler;
     }

     public void callNext(Context context) throws IOException {
        if (next != null) {
            next.call(context);
        } else {
            context.getResponse().respondWithStatus(Status.NOT_FOUND);
        }
    }
}
