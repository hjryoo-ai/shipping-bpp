package com.example.bpp.integration.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * One page of a feed: one load batch.
 *
 * @param rawRecords one JSON text per record, as received; never parsed before staging
 * @param control the control values, or {@code null} when the source sent none that could be read
 *     (the batch then fails reconciliation)
 * @param nextCursor the cursor to pass next time, or {@code null}
 * @param origin where the page came from (a file name, a URL), for logs
 */
public record FeedPage(List<String> rawRecords, FeedControl control, String nextCursor, String origin) {

    public FeedPage {
        rawRecords = List.copyOf(rawRecords);
        Objects.requireNonNull(origin, "origin");
    }
}
