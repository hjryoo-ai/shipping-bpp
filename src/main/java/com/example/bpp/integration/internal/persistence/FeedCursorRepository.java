package com.example.bpp.integration.internal.persistence;

import static com.example.bpp.integration.internal.persistence.Timestamps.utc;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.SourceSystem;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for {@code feed_cursor}. Written only when a batch becomes {@code APPLIED} (INV-L6). */
@Repository
public class FeedCursorRepository {

    private final JdbcClient jdbc;

    FeedCursorRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> find(SourceSystem source, Feed feed) {
        return jdbc.sql("select cursor_value from feed_cursor where source_system = :source and feed = :feed")
                .param("source", source.name())
                .param("feed", feed.name())
                .query(String.class)
                .optional();
    }

    public void save(SourceSystem source, Feed feed, String cursor, Instant updatedAt) {
        jdbc.sql("""
                        insert into feed_cursor (source_system, feed, cursor_value, updated_at)
                        values (:source, :feed, :cursor, :updatedAt)
                        on conflict (source_system, feed)
                        do update set cursor_value = excluded.cursor_value, updated_at = excluded.updated_at
                        """)
                .param("source", source.name())
                .param("feed", feed.name())
                .param("cursor", cursor)
                .param("updatedAt", utc(updatedAt))
                .update();
    }
}
