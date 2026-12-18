package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The evidence for "integration does not write business tables" (M3): every SQL text in the module's
 * sources names only its own tables ({@code load_batch}, {@code stg_record}, {@code feed_cursor}), and
 * only its persistence package touches JDBC. Business records go through the ingestion APIs.
 */
class IntegrationBoundaryTests {

    static final Path SOURCES = Path.of("src/main/java/com/example/bpp/integration");
    static final Set<String> OWN_TABLES = Set.of("load_batch", "stg_record", "feed_cursor");

    /**
     * Table names after SQL keywords, inside string literals and text blocks. {@code on conflict do
     * update set} names no table.
     */
    static final Pattern TABLE = Pattern.compile(
            "(?i)\\b(?:insert\\s+into|update|delete\\s+from|merge\\s+into|truncate(?:\\s+table)?|from|join)\\s+(?!set\\b)([a-z_][a-z0-9_]*)");
    static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"(.*?)\"\"\"", Pattern.DOTALL);
    static final Pattern STRING = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");

    @Test
    void namesOnlyItsOwnTablesInSql() throws IOException {
        Set<String> tables = new TreeSet<>();
        for (Path file : javaFiles()) {
            for (String literal : literals(Files.readString(file, StandardCharsets.UTF_8))) {
                Matcher matcher = TABLE.matcher(literal);
                while (matcher.find()) {
                    tables.add(matcher.group(1).toLowerCase());
                }
            }
        }

        assertThat(tables).as("tables named in SQL of the integration module").isEqualTo(OWN_TABLES);
    }

    @Test
    void onlyThePersistencePackageUsesJdbc() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            boolean persistence = file.toString().contains("/internal/persistence/");
            String source = Files.readString(file, StandardCharsets.UTF_8);
            if (!persistence && (source.contains("org.springframework.jdbc") || source.contains("javax.sql")
                    || source.contains("jakarta.persistence"))) {
                offenders.add(SOURCES.relativize(file).toString());
            }
        }

        assertThat(offenders).isEmpty();
    }

    @Test
    void theScanSeesSqlInTextBlocksAndStrings() {
        List<String> literals = literals("""
                jdbc.sql(\"""
                        update actual_line set value = 1
                        \""").update();
                jdbc.sql("delete from voyage where id = 1");
                // from comments: not SQL
                """);

        assertThat(literals).hasSize(2);
        Matcher matcher = TABLE.matcher(String.join(" ", literals));
        List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        assertThat(found).containsExactly("actual_line", "voyage");
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES)) {
            List<Path> java = files.filter(path -> path.toString().endsWith(".java")).sorted().toList();
            assertThat(java).as("integration sources under %s", SOURCES.toAbsolutePath()).isNotEmpty();
            return java;
        }
    }

    static List<String> literals(String source) {
        List<String> literals = new ArrayList<>();
        Matcher blocks = TEXT_BLOCK.matcher(source);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (blocks.find()) {
            literals.add(blocks.group(1));
            rest.append(source, last, blocks.start());
            last = blocks.end();
        }
        rest.append(source.substring(last));
        Matcher strings = STRING.matcher(rest);
        while (strings.find()) {
            literals.add(strings.group(1));
        }
        return literals;
    }
}
