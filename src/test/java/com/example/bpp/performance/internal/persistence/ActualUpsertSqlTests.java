package com.example.bpp.performance.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActualUpsertSqlTests {

    @Test
    @DisplayName("INV-A1 실적 upsert는 docs/sql/actual-upsert.sql과 같은 문장이다")
    void theStatementIsTheReferenceSql() throws IOException {
        String reference;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("contract/sql/actual-upsert.sql")) {
            assertThat(in).as("contract/sql/actual-upsert.sql on the test classpath").isNotNull();
            reference = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(normalize(ActualLineRepository.UPSERT)).isEqualTo(normalize(reference));
    }

    /** Without comment lines; runs of whitespace as one space. */
    private static String normalize(String sql) {
        return sql.lines()
                .filter(line -> !line.strip().startsWith("--"))
                .collect(Collectors.joining(" "))
                .replaceAll("\\s+", " ")
                .strip();
    }
}
