package com.example.bpp.integration.internal.domain;

import java.util.Optional;
import java.util.Set;

/**
 * The port to one source system ({@code docs/05-integration-batch.md} section 3). One implementation
 * per source, chosen by {@code bpp.integration.sources.<source>.mode}.
 */
public interface SourceFeedClient {

    SourceSystem source();

    Set<Feed> feeds();

    /**
     * Whether this client pages with cursors. A load keeps fetching while a client without cursors
     * returns pages (each {@link #complete} takes the page away), and while a client with cursors
     * returns a page whose {@code nextCursor} moves on.
     */
    boolean usesCursor();

    /**
     * The next page of {@code feed}.
     *
     * @param cursor what the last applied batch left in {@code feed_cursor}, or {@code null}
     * @return empty when there is nothing to load
     * @throws RuntimeException when the source cannot be read; no batch is created
     */
    Optional<FeedPage> fetch(Feed feed, String cursor);

    /** Called once after the batch of {@code page} ended {@code APPLIED}, {@code RECON_FAILED} or {@code FAILED}. */
    void complete(Feed feed, FeedPage page, LoadStatus status);
}
