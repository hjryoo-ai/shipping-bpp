package com.example.bpp.integration.internal.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * The control values a source sends with a batch ({@code docs/05-integration-batch.md} section 2).
 *
 * @param recordCount how many records the source sent
 * @param valueTotal the sum of the record values; {@code null} for {@code VOYAGES}
 */
public record FeedControl(int recordCount, BigDecimal valueTotal) {

    /** The contract's {@code Decimal} pattern. */
    static final Pattern DECIMAL = Pattern.compile("^-?\\d+(\\.\\d+)?$");

    public FeedControl {
        if (recordCount < 0) {
            throw new IllegalArgumentException("recordCount must not be negative: " + recordCount);
        }
    }

    /**
     * Reads {@code {"recordCount": 5, "valueTotal": "16843800"}}. Empty when the node is not in that
     * shape: {@code recordCount} must be a non-negative JSON integer, {@code valueTotal} a decimal
     * string, {@code null} or absent.
     */
    public static Optional<FeedControl> fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Optional.empty();
        }
        JsonNode count = node.get("recordCount");
        if (count == null || !count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0) {
            return Optional.empty();
        }
        JsonNode total = node.get("valueTotal");
        if (total == null || total.isNull()) {
            return Optional.of(new FeedControl(count.intValue(), null));
        }
        return decimal(total).map(value -> new FeedControl(count.intValue(), value));
    }

    /** A JSON string in the contract's {@code Decimal} format, else empty. */
    static Optional<BigDecimal> decimal(JsonNode node) {
        if (node == null || !node.isString()) {
            return Optional.empty();
        }
        String text = node.stringValue().trim();
        return DECIMAL.matcher(text).matches() ? Optional.of(new BigDecimal(text)) : Optional.empty();
    }
}
