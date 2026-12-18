package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.shared.RejectReason;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StagerTests {

    static final Instant RECEIVED_AT = Instant.parse("2027-02-03T01:00:00Z");

    final Stager stager = new Stager(JsonMapper.builder().build());

    @Test
    @DisplayName("INV-L3 같은 sourceKey는 updatedAt이 가장 늦은 것만 남고, 같으면 뒤의 것이 남는다")
    void keepsTheLatestRecordPerKey() {
        StagingResult result = stager.stage(Feed.ACTUALS, List.of(
                record("a", "2027-02-02T00:00:00Z", "1"),
                record("b", "2027-02-02T00:00:00Z", "2"),
                record("a", "2027-02-03T00:00:00Z", "3"),
                record("a", "2027-02-01T00:00:00Z", "4"),
                record("b", "2027-02-02T00:00:00Z", "5")), RECEIVED_AT);

        assertThat(result.records()).extracting(StagedRecord::sourceKey, StagedRecord::payload)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("a", record("a", "2027-02-03T00:00:00Z", "3")),
                        org.assertj.core.groups.Tuple.tuple("b", record("b", "2027-02-02T00:00:00Z", "5")));
        assertThat(result.receivedCount()).isEqualTo(5);
        assertThat(result.receivedTotal()).isEqualByComparingTo("15");
    }

    @Test
    @DisplayName("INV-L4 JSON 객체가 아니거나 sourceKey, updatedAt을 쓸 수 없는 레코드는 원본과 함께 INVALID_PAYLOAD로 남는다")
    void keepsBrokenRecordsAsRejected() {
        StagingResult result = stager.stage(Feed.ACTUALS, List.of(
                "{oops",
                "42",
                "{\"sourceKey\":\"\",\"updatedAt\":\"2027-02-02T00:00:00Z\"}",
                "{\"sourceKey\":\"" + "x".repeat(101) + "\",\"updatedAt\":\"2027-02-02T00:00:00Z\"}",
                "{\"sourceKey\":7,\"updatedAt\":\"2027-02-02T00:00:00Z\"}",
                "{\"sourceKey\":\"k\",\"updatedAt\":1700000000}",
                "{\"sourceKey\":\"k\"}",
                "{\"sourceKey\":\"k\",\"updatedAt\":\"2027-02-02T00:00:00Z\"} trailing",
                "{\"sourceKey\":\"n\\u0000ul\",\"updatedAt\":\"2027-02-02T00:00:00Z\"}"), RECEIVED_AT);

        assertThat(result.records()).allSatisfy(record -> {
            assertThat(record.status()).isEqualTo(StageStatus.REJECTED);
            assertThat(record.rejectReason()).isEqualTo(RejectReason.INVALID_PAYLOAD);
            assertThat(record.sourceUpdatedAt()).isEqualTo(RECEIVED_AT);
        });
        assertThat(result.records()).extracting(StagedRecord::sourceKey)
                .containsExactly("#1", "#2", "#3", "#4", "#5", "#6", "#7", "#8", "#9");
        assertThat(result.records()).extracting(StagedRecord::rejectDetail).containsExactly(
                "Record 1 is not a JSON object",
                "Record 2 is not a JSON object",
                "sourceKey must be a text of 1 to 100 characters",
                "sourceKey must be a text of 1 to 100 characters",
                "sourceKey must be a text of 1 to 100 characters",
                "updatedAt must be an ISO-8601 instant",
                "updatedAt is missing",
                "Record 8 is not a JSON object",
                "Record 9 contains the character U+0000");
        assertThat(result.records().getFirst().payload()).isEqualTo("\"{oops\"");
        assertThat(result.records().get(6).payload()).isEqualTo("{\"sourceKey\":\"k\"}");
        assertThat(result.rejectedCount()).isEqualTo(9);
    }

    @Test
    void aGeneratedKeyNeverTakesTheKeyOfARealRecord() {
        StagingResult result = stager.stage(Feed.VOYAGES, List.of(
                "broken",
                "{\"sourceKey\":\"#1\",\"updatedAt\":\"2027-02-02T00:00:00Z\"}",
                "{\"sourceKey\":\"#1#\",\"updatedAt\":\"2027-02-02T00:00:00Z\"}"), RECEIVED_AT);

        assertThat(result.records()).extracting(StagedRecord::sourceKey).containsExactly("#1##", "#1", "#1#");
    }

    @Test
    @DisplayName("INV-L1 합계는 Decimal 문자열 값만 더하고, 읽을 수 없는 값은 0으로 센다")
    void totalsTheReadableValuesOfEveryReceivedRecord() {
        StagingResult actuals = stager.stage(Feed.ACTUALS, List.of(
                record("a", "2027-02-02T00:00:00Z", "100.25"),
                record("b", "2027-02-02T00:00:00Z", "-0.25"),
                "{\"sourceKey\":\"c\",\"updatedAt\":\"2027-02-02T00:00:00Z\",\"value\":5}",
                "{\"sourceKey\":\"d\",\"updatedAt\":\"2027-02-02T00:00:00Z\",\"value\":\"1e3\"}",
                "{\"sourceKey\":\"e\",\"updatedAt\":\"2027-02-02T00:00:00Z\",\"deleted\":true,\"value\":null}",
                "{\"value\":\"7\"}",
                "not json \"value\":\"9\""), RECEIVED_AT);
        StagingResult rates = stager.stage(Feed.FX_RATES, List.of(
                "{\"sourceKey\":\"r\",\"updatedAt\":\"2027-02-02T00:00:00Z\",\"rateToUsd\":\"1.10000000\",\"value\":\"9\"}"),
                RECEIVED_AT);

        assertThat(actuals.receivedTotal()).isEqualByComparingTo("107");
        assertThat(actuals.receivedCount()).isEqualTo(7);
        assertThat(rates.receivedTotal()).isEqualByComparingTo("1.1");
        assertThat(stager.stage(Feed.VOYAGES, List.of(record("a", "2027-02-02T00:00:00Z", "5")), RECEIVED_AT)
                .receivedTotal()).isEqualByComparingTo("0");
    }

    @Test
    void keepsAValidRecordAsReceived() {
        String raw = record("a", "2027-02-02T09:00:00+09:00", "1");

        StagedRecord staged = stager.stage(Feed.ACTUALS, List.of(raw), RECEIVED_AT).records().getFirst();

        assertThat(staged).isEqualTo(new StagedRecord("a", Instant.parse("2027-02-02T00:00:00Z"), raw,
                StageStatus.RECEIVED, null, null));
    }

    static String record(String key, String updatedAt, String value) {
        return "{\"sourceKey\":\"" + key + "\",\"updatedAt\":\"" + updatedAt + "\",\"value\":\"" + value + "\"}";
    }
}
