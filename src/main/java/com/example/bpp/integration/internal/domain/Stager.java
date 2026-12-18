package com.example.bpp.integration.internal.domain;

import com.example.bpp.shared.RejectReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the raw records of one page into {@code stg_record} rows ({@code docs/05-integration-batch.md}
 * section 4, "스테이징"). Reads only {@code sourceKey}, {@code updatedAt} and the value that the control
 * total adds up; the conversion to a business record happens when the record is applied.
 *
 * <ul>
 *   <li>A line that is not a JSON object, or an object without a usable {@code sourceKey} and
 *       {@code updatedAt}, is kept as {@code REJECTED INVALID_PAYLOAD} under the key {@code #<line>}
 *       (INV-L4).
 *   <li>Of several records with the same {@code sourceKey}, only the one with the latest
 *       {@code updatedAt} is staged; on a tie the later one (INV-L3).
 *   <li>The count and the total cover every received record (INV-L1).
 * </ul>
 */
public final class Stager {

    static final int MAX_SOURCE_KEY_LENGTH = 100;
    private static final char NUL = '\u0000';

    private final JsonMapper json;
    private final ObjectReader treeReader;

    public Stager(JsonMapper json) {
        this.json = json;
        this.treeReader = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /** @param receivedAt stands in for {@code updatedAt} of records that have none */
    public StagingResult stage(Feed feed, List<String> rawRecords, Instant receivedAt) {
        List<Candidate> valid = new ArrayList<>();
        List<Candidate> broken = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;

        for (int index = 0; index < rawRecords.size(); index++) {
            String raw = rawRecords.get(index);
            int line = index + 1;
            Optional<JsonNode> parsed = parseObject(raw);
            if (parsed.isEmpty()) {
                broken.add(Candidate.broken(line, jsonString(raw), receivedAt, "Record " + line + " is not a JSON object"));
                continue;
            }
            JsonNode node = parsed.get();
            total = total.add(feed.totalField().flatMap(field -> FeedControl.decimal(node.get(field))).orElse(BigDecimal.ZERO));
            if (containsNul(node)) {
                broken.add(Candidate.broken(line, jsonString(raw.replace(NUL, '\uFFFD')), receivedAt,
                        "Record " + line + " contains the character U+0000"));
                continue;
            }
            List<String> problems = new ArrayList<>();
            String sourceKey = sourceKey(node, problems);
            Instant updatedAt = updatedAt(node, problems);
            if (!problems.isEmpty()) {
                broken.add(Candidate.broken(line, raw, receivedAt, String.join("; ", problems)));
                continue;
            }
            valid.add(new Candidate(line, sourceKey, updatedAt, raw, null));
        }

        List<Candidate> kept = latestPerKey(valid);
        Set<String> usedKeys = new HashSet<>();
        kept.forEach(candidate -> usedKeys.add(candidate.sourceKey()));
        List<Candidate> all = new ArrayList<>(kept);
        for (Candidate candidate : broken) {
            String key = "#" + candidate.line();
            while (!usedKeys.add(key)) {
                key = key + "#";
            }
            all.add(candidate.withKey(key));
        }
        all.sort(Comparator.comparingInt(Candidate::line));
        return new StagingResult(all.stream().map(Candidate::toStagedRecord).toList(), rawRecords.size(), total);
    }

    private Optional<JsonNode> parseObject(String raw) {
        try {
            JsonNode node = treeReader.readTree(raw);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private static String sourceKey(JsonNode node, List<String> problems) {
        JsonNode value = node.get("sourceKey");
        if (value == null || value.isNull()) {
            problems.add("sourceKey is missing");
            return null;
        }
        if (!value.isString() || value.stringValue().isBlank() || value.stringValue().length() > MAX_SOURCE_KEY_LENGTH) {
            problems.add("sourceKey must be a text of 1 to " + MAX_SOURCE_KEY_LENGTH + " characters");
            return null;
        }
        return value.stringValue();
    }

    private Instant updatedAt(JsonNode node, List<String> problems) {
        JsonNode value = node.get("updatedAt");
        if (value == null || value.isNull()) {
            problems.add("updatedAt is missing");
            return null;
        }
        if (value.isString()) {
            try {
                Instant instant = json.treeToValue(value, Instant.class);
                if (instant != null) {
                    return instant;
                }
            } catch (JacksonException e) {
                // reported below
            }
        }
        problems.add("updatedAt must be an ISO-8601 instant");
        return null;
    }

    /** INV-L3: the latest {@code updatedAt} per key; on a tie the later record. */
    private static List<Candidate> latestPerKey(List<Candidate> valid) {
        Map<String, Candidate> latest = new HashMap<>();
        for (Candidate candidate : valid) {
            latest.merge(candidate.sourceKey(), candidate,
                    (kept, next) -> next.updatedAt().isBefore(kept.updatedAt()) ? kept : next);
        }
        return List.copyOf(latest.values());
    }

    private String jsonString(String raw) {
        return json.writeValueAsString(raw.replace(NUL, '\uFFFD'));
    }

    /** {@code jsonb} cannot store U+0000 in keys or texts. */
    private static boolean containsNul(JsonNode node) {
        if (node.isString()) {
            return node.stringValue().indexOf(NUL) >= 0;
        }
        for (String name : node.propertyNames()) {
            if (name.indexOf(NUL) >= 0) {
                return true;
            }
        }
        for (JsonNode child : node) {
            if (containsNul(child)) {
                return true;
            }
        }
        return false;
    }

    private record Candidate(int line, String sourceKey, Instant updatedAt, String payload, String problem) {

        static Candidate broken(int line, String payload, Instant receivedAt, String problem) {
            return new Candidate(line, null, receivedAt, payload, problem);
        }

        Candidate withKey(String key) {
            return new Candidate(line, key, updatedAt, payload, problem);
        }

        StagedRecord toStagedRecord() {
            return problem == null
                    ? new StagedRecord(sourceKey, updatedAt, payload, StageStatus.RECEIVED, null, null)
                    : new StagedRecord(sourceKey, updatedAt, payload, StageStatus.REJECTED,
                            RejectReason.INVALID_PAYLOAD, problem);
        }
    }
}
