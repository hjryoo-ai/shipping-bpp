package com.example.bpp.integration.internal.domain;

import com.example.bpp.platform.BppProperties;
import java.util.List;

/**
 * The source systems and the feeds each sends, in load order ({@code docs/05-integration-batch.md}
 * section 1). {@code VOYAGES} comes before {@code ACTUALS} because actual lines point to voyages.
 */
public enum SourceSystem {
    OPS(List.of(Feed.VOYAGES, Feed.ACTUALS)),
    CARGO(List.of(Feed.ACTUALS)),
    FINANCE(List.of(Feed.ACTUALS)),
    CRM(List.of()),
    MARKET(List.of(Feed.FX_RATES));

    private final List<Feed> feeds;

    SourceSystem(List<Feed> feeds) {
        this.feeds = feeds;
    }

    /** The feeds of this source in load order; empty for {@code CRM}. */
    public List<Feed> feeds() {
        return feeds;
    }

    public boolean sends(Feed feed) {
        return feeds.contains(feed);
    }

    /** This source's {@code bpp.integration.sources.<source>} settings. */
    public BppProperties.Source settings(BppProperties properties) {
        BppProperties.Sources sources = properties.integration().sources();
        return switch (this) {
            case OPS -> sources.ops();
            case CARGO -> sources.cargo();
            case FINANCE -> sources.finance();
            case CRM -> sources.crm();
            case MARKET -> sources.market();
        };
    }
}
