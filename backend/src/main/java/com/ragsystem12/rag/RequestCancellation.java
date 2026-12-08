package com.ragsystem12.rag;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cancellation is scoped to one request, never to a shared servlet thread. */
public final class RequestCancellation {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile CompletableFuture<?> pending;

    public void cancel() {
        cancelled.set(true);
        var future = pending;
        if (future != null) {
            future.cancel(true);
        }
    }

    public void track(CompletableFuture<?> future) {
        pending = future;
        if (cancelled.get()) {
            future.cancel(true);
        }
    }

    public void check() {
        if (cancelled.get()) {
            throw new CancellationException("用户已停止生成");
        }
    }
}
