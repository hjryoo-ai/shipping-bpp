package com.example.bpp.platform.internal.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

class BppJacksonModuleTests {

    private final JsonMapper json = JsonMapper.builder().addModule(new BppJacksonModule()).build();

    record Sample(BigDecimal value, Period period) {}

    @Test
    void writesDecimalsAsPlainStringsKeepingTheirScale() {
        assertThat(json.writeValueAsString(new BigDecimal("1E+3"))).isEqualTo("\"1000\"");
        assertThat(json.writeValueAsString(new BigDecimal("12000.00"))).isEqualTo("\"12000.00\"");
        assertThat(json.writeValueAsString(new BigDecimal("0.00000001"))).isEqualTo("\"0.00000001\"");
        assertThat(json.writeValueAsString(new BigDecimal("-2.63"))).isEqualTo("\"-2.63\"");
    }

    @Test
    void writesAndReadsPeriodsAsYearMonth() {
        String written = json.writeValueAsString(new Sample(new BigDecimal("0.7920"), Period.of(2027, 1)));

        assertThat(written).contains("\"period\":\"2027-01\"").contains("\"value\":\"0.7920\"");
        assertThat(json.readValue(written, Sample.class)).isEqualTo(new Sample(new BigDecimal("0.7920"), Period.of(2027, 1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "12000.00", "0.0007"})
    void readsDecimalsFromContractStrings(String text) {
        Sample sample = json.readValue("{\"value\":\"" + text + "\"}", Sample.class);

        assertThat(sample.value().toPlainString()).isEqualTo(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"value\":12.5}", "{\"value\":12}", "{\"value\":\"1e5\"}", "{\"value\":\"abc\"}",
            "{\"value\":\"12.\"}", "{\"period\":\"2027-1\"}", "{\"period\":202701}"})
    void rejectsValuesOutsideTheContract(String body) {
        assertThatThrownBy(() -> json.readValue(body, Sample.class)).isInstanceOf(MismatchedInputException.class);
    }
}
