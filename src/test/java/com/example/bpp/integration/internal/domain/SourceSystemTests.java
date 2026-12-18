package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The source and feed table of {@code docs/05-integration-batch.md} section 1. */
class SourceSystemTests {

    @Test
    void sendsTheFeedsOfTheTableInLoadOrder() {
        assertThat(SourceSystem.OPS.feeds()).containsExactly(Feed.VOYAGES, Feed.ACTUALS);
        assertThat(SourceSystem.CARGO.feeds()).containsExactly(Feed.ACTUALS);
        assertThat(SourceSystem.FINANCE.feeds()).containsExactly(Feed.ACTUALS);
        assertThat(SourceSystem.MARKET.feeds()).containsExactly(Feed.FX_RATES);
        assertThat(SourceSystem.CRM.feeds()).isEmpty();
        assertThat(SourceSystem.OPS.sends(Feed.FX_RATES)).isFalse();
    }

    @Test
    void namesTheInboxFolderAndTheTotalledField() {
        assertThat(Feed.FX_RATES.folderName()).isEqualTo("fx_rates");
        assertThat(Feed.ACTUALS.totalField()).contains("value");
        assertThat(Feed.FX_RATES.totalField()).contains("rateToUsd");
        assertThat(Feed.VOYAGES.totalField()).isEmpty();
    }
}
