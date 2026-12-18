package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FeedControlTests {

    static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void readsTheControlValues() {
        assertThat(read("{\"recordCount\": 5, \"valueTotal\": \"16843800\"}"))
                .contains(new FeedControl(5, new BigDecimal("16843800")));
        assertThat(read("{\"recordCount\": 1, \"valueTotal\": null}")).contains(new FeedControl(1, null));
        assertThat(read("{\"recordCount\": 0}")).contains(new FeedControl(0, null));
    }

    @Test
    void rejectsAnythingElse() {
        assertThat(read("{\"valueTotal\": \"1\"}")).isEmpty();
        assertThat(read("{\"recordCount\": \"5\", \"valueTotal\": \"1\"}")).isEmpty();
        assertThat(read("{\"recordCount\": -1, \"valueTotal\": \"1\"}")).isEmpty();
        assertThat(read("{\"recordCount\": 1.5, \"valueTotal\": \"1\"}")).isEmpty();
        assertThat(read("{\"recordCount\": 1, \"valueTotal\": 1}")).isEmpty();
        assertThat(read("{\"recordCount\": 1, \"valueTotal\": \"1e3\"}")).isEmpty();
        assertThat(read("[1]")).isEmpty();
        assertThat(FeedControl.fromJson(null)).isEmpty();
    }

    private static java.util.Optional<FeedControl> read(String json) {
        return FeedControl.fromJson(JSON.readTree(json));
    }
}
