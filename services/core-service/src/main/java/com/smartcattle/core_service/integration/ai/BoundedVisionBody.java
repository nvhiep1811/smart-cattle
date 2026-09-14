package com.smartcattle.core_service.integration.ai;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Counts delivered bytes; Content-Length is only an early rejection hint. */
final class BoundedVisionBody implements HttpResponse.BodySubscriber<byte[]> {
    private final int limit;
    private final boolean rejectDeclaredLength;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private Flow.Subscription subscription;

    BoundedVisionBody(int limit, boolean rejectDeclaredLength) {
        this.limit = limit;
        this.rejectDeclaredLength = rejectDeclaredLength;
    }

    @Override public CompletionStage<byte[]> getBody() { return result; }

    @Override public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        if (rejectDeclaredLength) fail();
        else subscription.request(1);
    }

    @Override public void onNext(List<ByteBuffer> items) {
        if (result.isDone()) return;
        for (ByteBuffer item : items) {
            if (item.remaining() > limit - bytes.size()) { fail(); return; }
            byte[] chunk = new byte[item.remaining()];
            item.get(chunk);
            bytes.writeBytes(chunk);
        }
        subscription.request(1);
    }

    private void fail() {
        subscription.cancel();
        result.completeExceptionally(new VisionClientException(VisionClientException.Reason.INVALID_RESPONSE));
    }

    @Override public void onError(Throwable error) { result.completeExceptionally(error); }
    @Override public void onComplete() { result.complete(bytes.toByteArray()); }
}
