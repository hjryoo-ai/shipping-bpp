package com.example.bpp.integration.internal.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** A client with cursors whose pages a test lays out in advance: cursor ({@code ""} for none) to page. */
final class StubFeedClient implements SourceFeedClient {

    private final SourceSystem source;
    private final Map<String, FeedPage> pages = new ConcurrentHashMap<>();
    final List<String> requestedCursors = new CopyOnWriteArrayList<>();
    final List<LoadStatus> completed = new CopyOnWriteArrayList<>();

    StubFeedClient(SourceSystem source) {
        this.source = source;
    }

    StubFeedClient page(String cursor, List<String> records, FeedControl control, String nextCursor) {
        pages.put(cursor == null ? "" : cursor, new FeedPage(records, control, nextCursor, "stub?cursor=" + cursor));
        return this;
    }

    @Override
    public SourceSystem source() {
        return source;
    }

    @Override
    public Set<Feed> feeds() {
        return Set.copyOf(source.feeds());
    }

    @Override
    public boolean usesCursor() {
        return true;
    }

    @Override
    public Optional<FeedPage> fetch(Feed feed, String cursor) {
        requestedCursors.add(String.valueOf(cursor));
        return Optional.ofNullable(pages.get(cursor == null ? "" : cursor));
    }

    @Override
    public void complete(Feed feed, FeedPage page, LoadStatus status) {
        completed.add(status);
    }
}
