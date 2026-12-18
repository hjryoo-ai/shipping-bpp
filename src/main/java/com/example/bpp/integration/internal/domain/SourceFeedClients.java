package com.example.bpp.integration.internal.domain;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** The configured client of each source; none for a {@code disabled} source. */
public final class SourceFeedClients {

    private final Map<SourceSystem, SourceFeedClient> clients;

    public SourceFeedClients(Map<SourceSystem, SourceFeedClient> clients) {
        this.clients = clients.isEmpty() ? Map.of() : new EnumMap<>(clients);
    }

    public Optional<SourceFeedClient> find(SourceSystem source) {
        return Optional.ofNullable(clients.get(source));
    }
}
