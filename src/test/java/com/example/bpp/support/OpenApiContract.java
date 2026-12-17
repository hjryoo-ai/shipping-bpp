package com.example.bpp.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a JSON response against {@code docs/openapi.yaml} (copied to the test classpath as
 * {@code contract/openapi.yaml}). No validation library: this covers the subset of JSON Schema the
 * contract uses.
 *
 * <ul>
 *   <li>{@code $ref} (schemas and responses), {@code allOf} (merged, so extra-field checks see every
 *       part), {@code oneOf}/{@code anyOf} (for example a {@code Decimal} or {@code null});
 *   <li>{@code type} as a name or a list such as {@code [integer, 'null']};
 *   <li>objects: every {@code required} member present, no member outside {@code properties} unless
 *       {@code additionalProperties: true};
 *   <li>arrays: every item; strings: {@code pattern}, {@code enum}, {@code maxLength} and the formats
 *       {@code date}, {@code date-time} (UTC only) and {@code uuid}; numbers: {@code minimum}.
 * </ul>
 *
 * A {@code Decimal} sent as a JSON number fails the {@code type: string} check.
 *
 * <pre>
 * String body = mvc.perform(get("/api/v1/jobs/{id}", id).with(TestJwts.scopes("bpp.read")))
 *         .andReturn().getResponse().getContentAsString();
 * OpenApiContract.assertMatches(body, "Job");                  // a component schema
 * OpenApiContract.assertMatchesArrayOf(body, "Vessel");        // a JSON array of a component schema
 * OpenApiContract.assertMatchesResponse(body, "listLoads", 200); // whatever the operation declares
 * </pre>
 */
public final class OpenApiContract {

    private static final String LOCATION = "contract/openapi.yaml";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> ROOT = load();

    private OpenApiContract() {}

    /** Fails with every mismatch when {@code json} is not an instance of {@code components/schemas/<schemaName>}. */
    public static void assertMatches(String json, String schemaName) {
        report(violations(json, schemaName), "schema " + schemaName);
    }

    /** Fails when {@code json} is not an array whose items are all {@code components/schemas/<schemaName>}. */
    public static void assertMatchesArrayOf(String json, String schemaName) {
        report(violationsOfArray(json, schemaName), "array of " + schemaName);
    }

    /**
     * Fails when {@code json} does not match the response schema the operation declares for
     * {@code status}, or for {@code default} when the status is not listed.
     */
    public static void assertMatchesResponse(String json, String operationId, int status) {
        report(validate(parse(json), responseSchema(operationId, status)), operationId + " " + status);
    }

    public static List<String> violations(String json, String schemaName) {
        return validate(parse(json), componentSchema(schemaName));
    }

    public static List<String> violationsOfArray(String json, String schemaName) {
        Map<String, Object> schema = Map.of("type", "array", "items", componentSchema(schemaName));
        return validate(parse(json), schema);
    }

    /** Every {@code $ref} in the contract, for a self-check of the file. */
    static List<String> unresolvableReferences() {
        List<String> missing = new ArrayList<>();
        collectReferences(ROOT, missing);
        return missing;
    }

    private static void report(List<String> violations, String what) {
        if (!violations.isEmpty()) {
            throw new AssertionError("Response does not match the contract (" + what + "):\n  - "
                    + String.join("\n  - ", violations));
        }
    }

    private static List<String> validate(JsonNode node, Map<String, Object> schema) {
        List<String> violations = new ArrayList<>();
        validate(node, schema, "$", violations);
        return List.copyOf(violations);
    }

    private static Map<String, Object> componentSchema(String name) {
        Map<String, Object> schemas = map(map(ROOT.get("components")).get("schemas"));
        if (!schemas.containsKey(name)) {
            throw new IllegalArgumentException("No schema " + name + " in " + LOCATION);
        }
        return map(schemas.get(name));
    }

    private static Map<String, Object> responseSchema(String operationId, int status) {
        for (Object pathItem : map(ROOT.get("paths")).values()) {
            for (Object operation : map(pathItem).values()) {
                if (operation instanceof Map<?, ?> op && operationId.equals(op.get("operationId"))) {
                    Map<String, Object> responses = map(op.get("responses"));
                    Object response = responses.getOrDefault(String.valueOf(status), responses.get("default"));
                    if (response == null) {
                        throw new IllegalArgumentException(operationId + " declares no response " + status);
                    }
                    Map<String, Object> content = map(resolve(map(response)).get("content"));
                    if (content == null || content.isEmpty()) {
                        throw new IllegalArgumentException(operationId + " " + status + " has no body");
                    }
                    return map(map(content.values().iterator().next()).get("schema"));
                }
            }
        }
        throw new IllegalArgumentException("No operation " + operationId + " in " + LOCATION);
    }

    private static void validate(JsonNode node, Map<String, Object> rawSchema, String path, List<String> out) {
        Map<String, Object> schema = resolve(rawSchema);
        if (schema.containsKey("allOf")) {
            validate(node, mergeAllOf(schema), path, out);
            return;
        }
        Object alternatives = schema.containsKey("oneOf") ? schema.get("oneOf") : schema.get("anyOf");
        if (alternatives != null) {
            List<String> collected = new ArrayList<>();
            for (Object alternative : list(alternatives)) {
                List<String> attempt = new ArrayList<>();
                validate(node, map(alternative), path, attempt);
                if (attempt.isEmpty()) {
                    return;
                }
                collected.addAll(attempt);
            }
            out.add(path + ": matches no alternative (" + String.join("; ", collected) + ")");
            return;
        }

        if (schema.containsKey("enum")) {
            List<Object> allowed = list(schema.get("enum"));
            boolean ok = node.isNull() ? allowed.contains(null) : node.isString() && allowed.contains(node.stringValue());
            if (!ok) {
                out.add(path + ": " + node + " is not one of " + allowed);
                return;
            }
        }

        Set<String> types = types(schema);
        if (!types.isEmpty() && types.stream().noneMatch(type -> hasType(node, type))) {
            out.add(path + ": expected " + String.join(" or ", types) + " but was " + describe(node));
            return;
        }
        if (node.isNull()) {
            return;
        }
        if (node.isString()) {
            checkString(node.stringValue(), schema, path, out);
        } else if (node.isNumber()) {
            checkNumber(node, schema, path, out);
        } else if (node.isObject()) {
            checkObject(node, schema, path, out);
        } else if (node.isArray() && schema.containsKey("items")) {
            for (int i = 0; i < node.size(); i++) {
                validate(node.get(i), map(schema.get("items")), path + "[" + i + "]", out);
            }
        }
    }

    private static void checkObject(JsonNode node, Map<String, Object> schema, String path, List<String> out) {
        Map<String, Object> properties = schema.containsKey("properties") ? map(schema.get("properties")) : Map.of();
        for (Object required : list(schema.getOrDefault("required", List.of()))) {
            if (!node.has((String) required)) {
                out.add(path + ": missing required field '" + required + "'");
            }
        }
        Object additional = schema.get("additionalProperties");
        for (String name : node.propertyNames()) {
            String child = path + "." + name;
            if (properties.containsKey(name)) {
                validate(node.get(name), map(properties.get(name)), child, out);
            } else if (additional instanceof Map<?, ?> additionalSchema) {
                validate(node.get(name), map(additionalSchema), child, out);
            } else if (!Boolean.TRUE.equals(additional)) {
                out.add(child + ": field is not in the contract");
            }
        }
    }

    private static void checkString(String value, Map<String, Object> schema, String path, List<String> out) {
        if (schema.get("pattern") instanceof String pattern && !Pattern.compile(pattern).matcher(value).find()) {
            out.add(path + ": \"" + value + "\" does not match " + pattern);
        }
        if (schema.get("maxLength") instanceof Integer max && value.length() > max) {
            out.add(path + ": longer than " + max);
        }
        if (schema.get("format") instanceof String format) {
            String problem = switch (format) {
                case "date-time" -> checkDateTime(value);
                case "date" -> parses(() -> LocalDate.parse(value)) ? null : "is not a date yyyy-MM-dd";
                case "uuid" -> parses(() -> UUID.fromString(value)) && value.length() == 36 ? null : "is not a UUID";
                default -> null;
            };
            if (problem != null) {
                out.add(path + ": \"" + value + "\" " + problem);
            }
        }
    }

    private static String checkDateTime(String value) {
        try {
            return OffsetDateTime.parse(value).getOffset().equals(ZoneOffset.UTC) ? null : "is not in UTC";
        } catch (DateTimeParseException e) {
            return "is not an ISO-8601 date-time";
        }
    }

    private static void checkNumber(JsonNode node, Map<String, Object> schema, String path, List<String> out) {
        if (schema.get("minimum") instanceof Number minimum
                && node.decimalValue().compareTo(new BigDecimal(minimum.toString())) < 0) {
            out.add(path + ": " + node + " is below the minimum " + minimum);
        }
        if (schema.get("maximum") instanceof Number maximum
                && node.decimalValue().compareTo(new BigDecimal(maximum.toString())) > 0) {
            out.add(path + ": " + node + " is above the maximum " + maximum);
        }
    }

    private static boolean hasType(JsonNode node, String type) {
        return switch (type) {
            case "string" -> node.isString();
            case "integer" -> node.isIntegralNumber();
            case "number" -> node.isNumber();
            case "boolean" -> node.isBoolean();
            case "object" -> node.isObject();
            case "array" -> node.isArray();
            case "null" -> node.isNull();
            default -> throw new IllegalStateException("Unknown type in contract: " + type);
        };
    }

    private static Set<String> types(Map<String, Object> schema) {
        Object type = schema.get("type");
        Set<String> types = new LinkedHashSet<>();
        if (type instanceof String single) {
            types.add(single);
        } else if (type instanceof List<?> many) {
            many.forEach(t -> types.add(String.valueOf(t)));
        } else if (schema.containsKey("properties") || schema.containsKey("required")) {
            types.add("object");
        }
        return types;
    }

    private static Map<String, Object> mergeAllOf(Map<String, Object> schema) {
        Map<String, Object> properties = new LinkedHashMap<>();
        Set<Object> required = new LinkedHashSet<>();
        Object additional = schema.get("additionalProperties");
        List<Map<String, Object>> parts = new ArrayList<>();
        list(schema.get("allOf")).forEach(part -> parts.add(map(part)));
        Map<String, Object> own = new LinkedHashMap<>(schema);
        own.remove("allOf");
        parts.add(own);
        for (Map<String, Object> rawPart : parts) {
            Map<String, Object> part = resolve(rawPart);
            if (part.containsKey("allOf")) {
                part = mergeAllOf(part);
            }
            if (part.containsKey("properties")) {
                properties.putAll(map(part.get("properties")));
            }
            required.addAll(list(part.getOrDefault("required", List.of())));
            if (part.containsKey("additionalProperties")) {
                additional = part.get("additionalProperties");
            }
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        merged.put("type", "object");
        merged.put("properties", properties);
        merged.put("required", List.copyOf(required));
        if (additional != null) {
            merged.put("additionalProperties", additional);
        }
        return merged;
    }

    /** Follows {@code $ref} chains such as {@code #/components/schemas/Decimal}. */
    private static Map<String, Object> resolve(Map<String, Object> schema) {
        Map<String, Object> current = schema;
        int hops = 0;
        while (current.get("$ref") instanceof String ref) {
            if (++hops > 20) {
                throw new IllegalStateException("Reference cycle at " + ref);
            }
            current = lookup(ref);
        }
        return current;
    }

    private static Map<String, Object> lookup(String ref) {
        if (!ref.startsWith("#/")) {
            throw new IllegalArgumentException("Only local references are supported: " + ref);
        }
        Object current = ROOT;
        for (String segment : ref.substring(2).split("/")) {
            current = current instanceof Map<?, ?> m ? m.get(segment.replace("~1", "/").replace("~0", "~")) : null;
            if (current == null) {
                throw new IllegalArgumentException("Unresolvable reference " + ref);
            }
        }
        return map(current);
    }

    private static void collectReferences(Object node, List<String> missing) {
        if (node instanceof Map<?, ?> m) {
            if (m.get("$ref") instanceof String ref) {
                try {
                    lookup(ref);
                } catch (IllegalArgumentException e) {
                    missing.add(ref);
                }
            }
            m.values().forEach(value -> collectReferences(value, missing));
        } else if (node instanceof List<?> l) {
            l.forEach(value -> collectReferences(value, missing));
        }
    }

    private static JsonNode parse(String json) {
        Objects.requireNonNull(json, "json");
        return JSON.readTree(json);
    }

    private static boolean parses(Runnable parse) {
        try {
            parse.run();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String describe(JsonNode node) {
        if (node.isNull()) {
            return "null";
        }
        if (node.isString()) {
            return "string \"" + node.stringValue() + "\"";
        }
        if (node.isNumber()) {
            return "number " + node;
        }
        return node.getNodeType().name().toLowerCase();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    private static Map<String, Object> load() {
        try (InputStream in = OpenApiContract.class.getClassLoader().getResourceAsStream(LOCATION)) {
            if (in == null) {
                throw new IllegalStateException(LOCATION + " is not on the test classpath (see processTestResources)");
            }
            return new Yaml().load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
