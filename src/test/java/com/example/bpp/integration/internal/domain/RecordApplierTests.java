package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.bpp.performance.ActualRecord;
import com.example.bpp.platform.internal.config.BppJacksonModule;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code INVALID_PAYLOAD} detail of a record that does not convert is shown by
 * {@code GET /integration/loads/{id}}: field and expected form only, never the value received or Java
 * class names ({@code docs/05-integration-batch.md} section 4, "반영").
 */
class RecordApplierTests {

    static final JsonMapper JSON = JsonMapper.builder().addModule(new BppJacksonModule()).build();

    @Test
    void describesTheFieldAndTheExpectedFormWithoutTheValue() {
        assertThat(detail("{\"value\":\"s3cr3t-value\"}")).isEqualTo("value: must be a decimal number written as a JSON string");
        assertThat(detail("{\"period\":\"s3cr3t-month\"}")).isEqualTo("period: must be a month in the form yyyy-MM");
        assertThat(detail("{\"updatedAt\":\"s3cr3t-time\"}")).isEqualTo("updatedAt: must be an ISO-8601 instant");
        assertThat(detail("{\"deleted\":{\"s3cr3t\":1}}")).isEqualTo("deleted: must be true or false");
        assertThat(detail("{\"value\":\"1\"} s3cr3t")).isEqualTo("record: is not valid JSON");
    }

    private static String detail(String payload) {
        JacksonException e = catchThrowableOfType(JacksonException.class,
                () -> JSON.readerFor(ActualRecord.class)
                        .with(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(payload));
        String detail = RecordApplier.describe(e);
        assertThat(detail).doesNotContain("s3cr3t", "java.", "com.example");
        return detail;
    }
}
