package com.example.bpp.support;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Keeps every span that ended, in memory. Spring Boot adds each {@link SpanProcessor} bean to the
 * auto-configured {@code SdkTracerProvider}, so this sees the application's spans in the shared test
 * context while export stays off ({@code application-test.yaml}). Emptied before each test by
 * {@link ResetTestStateExtension}.
 */
public final class RecordingSpanProcessor implements SpanProcessor {

    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    private final ConcurrentLinkedQueue<SpanData> ended = new ConcurrentLinkedQueue<>();

    RecordingSpanProcessor() {}

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {}

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        ended.add(span.toSpanData());
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    public List<SpanData> ended() {
        return List.copyOf(ended);
    }

    void clear() {
        ended.clear();
    }

    /**
     * Waits for the ended span with this name and attribute value. A job's span ends just after the job
     * row is updated, so it can still be open when {@link JobAwaiter} returns.
     *
     * @throws AssertionError when no such span has ended within {@link JobAwaiter#DEFAULT_TIMEOUT}
     */
    public <T> SpanData awaitEnded(String name, AttributeKey<T> key, T value) {
        long deadline = System.nanoTime() + JobAwaiter.DEFAULT_TIMEOUT.toNanos();
        while (true) {
            Optional<SpanData> span = find(name, key, value);
            if (span.isPresent()) {
                return span.get();
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("No span " + name + " with " + key + "=" + value + " ended within "
                        + Duration.ofNanos(JobAwaiter.DEFAULT_TIMEOUT.toNanos()) + "; ended: " + ended());
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    private <T> Optional<SpanData> find(String name, AttributeKey<T> key, T value) {
        return ended.stream()
                .filter(span -> span.getName().equals(name))
                .filter(span -> Objects.equals(span.getAttributes().get(key), value))
                .findFirst();
    }
}
