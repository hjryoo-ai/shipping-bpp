package com.example.bpp.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.platform.internal.config.BppJacksonModule;
import com.example.bpp.shared.ClosePreconditionsFailedException;
import com.example.bpp.shared.DomainException;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.FxRateSetLockedException;
import com.example.bpp.shared.LoadInProgressException;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.PeriodClosedException;
import com.example.bpp.shared.PlanVersionNotConfirmableException;
import com.example.bpp.shared.PlanVersionNotDraftException;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import com.example.bpp.support.ProblemMatchers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.format.support.DefaultFormattingConversionService;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The advice on its own (standalone MockMvc, no application context): every error code of
 * {@code docs/01-architecture.md} section 8 and every request-format error.
 */
class ProblemDetailsAdviceTests {

    private static final List<Violation> ERRORS = List.of(
            Violation.at("lines[2027-01/KR-EU/COST_PORT]", "No FX rate for EUR in 2027-01"),
            Violation.of("At least one line is required"));

    private static final Map<String, DomainException> EXCEPTIONS = Map.of(
            "validation-failed", new ValidationFailedException(ERRORS),
            "not-found", new NotFoundException("Plan version", 7),
            "plan-version-not-draft", new PlanVersionNotDraftException(
                    "Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes."),
            "period-closed", new PeriodClosedException("Period 2027-01 is closed"),
            "fx-rate-set-locked", new FxRateSetLockedException("FX rate set FY2027-BUDGET is locked"),
            "load-in-progress", new LoadInProgressException("A CARGO ACTUALS load is already running"),
            "plan-version-not-confirmable", new PlanVersionNotConfirmableException(ERRORS),
            "fx-rate-missing", new FxRateMissingException(ERRORS),
            "close-preconditions-failed", new ClosePreconditionsFailedException(ERRORS));

    private final JsonMapper json = JsonMapper.builder().addModule(new BppJacksonModule()).build();

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SampleController())
            .setControllerAdvice(new ProblemDetailsAdvice())
            .setMessageConverters(new JacksonJsonHttpMessageConverter(json))
            .setConversionService(conversionService())
            .build();

    static Stream<Arguments> domainErrors() {
        return Stream.of(
                Arguments.of("validation-failed", 400, "Validation failed", true),
                Arguments.of("not-found", 404, "Not found", false),
                Arguments.of("plan-version-not-draft", 409, "Plan version is not a draft", false),
                Arguments.of("period-closed", 409, "Period is closed", false),
                Arguments.of("fx-rate-set-locked", 409, "FX rate set is locked", false),
                Arguments.of("load-in-progress", 409, "Load already in progress", false),
                Arguments.of("plan-version-not-confirmable", 422, "Plan version cannot be confirmed", true),
                Arguments.of("fx-rate-missing", 422, "FX rate missing", true),
                Arguments.of("close-preconditions-failed", 422, "Close preconditions not met", true));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("domainErrors")
    void mapsEachDomainExceptionToItsProblem(String code, int status, String title, boolean hasErrors) throws Exception {
        var result = mvc.perform(get("/test/domain/{code}", code))
                .andExpect(ProblemMatchers.problem(status, code))
                .andExpect(jsonPath("$.title").value(title))
                .andExpect(jsonPath("$.instance").value("/test/domain/" + code))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        if (hasErrors) {
            assertThat(json.readTree(body).get("errors")).hasSize(2);
            assertThat(body).contains("\"pointer\":\"lines[2027-01/KR-EU/COST_PORT]\"")
                    .contains("\"message\":\"No FX rate for EUR in 2027-01\"");
            // An error without a pointer leaves the member out instead of writing null.
            assertThat(json.readTree(body).get("errors").get(1).has("pointer")).isFalse();
        } else {
            assertThat(json.readTree(body).has("errors")).isFalse();
        }
    }

    @Test
    void writesTheDetailOfTheException() throws Exception {
        mvc.perform(get("/test/domain/plan-version-not-draft"))
                .andExpect(jsonPath("$.detail").value(
                        "Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes."));
    }

    @Test
    void everyProblemTypeHasTheUrnOfItsCode() {
        for (ProblemType type : ProblemType.values()) {
            assertThat(type.type()).isEqualTo("urn:bpp:problem:" + type.code());
        }
        EXCEPTIONS.forEach((code, exception) -> assertThat(exception.code()).isEqualTo(code));
    }

    @Test
    void reportsEveryBeanValidationErrorAtOnce() throws Exception {
        String body = """
                {"name":"","period":"2027-01","lines":[{"value":"1"},{"value":"-1"}]}
                """;

        var result = mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn();

        assertThat(pointers(result.getResponse().getContentAsString()))
                .containsExactlyInAnyOrder("name", "lines[1].value");
    }

    @Test
    void pointsAtTheItemsOfAJsonArrayBody() throws Exception {
        var result = mvc.perform(post("/test/array").contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"value\":\"1\"},{\"value\":\"-1\"},null]"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn();

        assertThat(pointers(result.getResponse().getContentAsString())).containsExactlyInAnyOrder("[1].value", "[2]");
    }

    @Test
    void pointsAtTheRootOfAnEmptyJsonArrayBody() throws Exception {
        var result = mvc.perform(post("/test/array").contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn();

        assertThat(pointers(result.getResponse().getContentAsString())).containsExactly("$");
    }

    @Test
    void reportsAMissingRequiredMember() throws Exception {
        var result = mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"lines\":[]}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn();

        assertThat(pointers(result.getResponse().getContentAsString())).containsExactlyInAnyOrder("period", "lines");
    }

    @Test
    void reportsADecimalSentAsANumberWithItsPath() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"period\":\"2027-01\",\"lines\":[{\"value\":\"1\"},{\"value\":2.5}]}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines[1].value"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a decimal number written as a JSON string"));
    }

    @Test
    void reportsABadPeriodInTheBody() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"period\":\"2027-13\",\"lines\":[{\"value\":\"1\"}]}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("period"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a month in the form yyyy-MM"));
    }

    @Test
    void reportsMalformedJson() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON).content("{\"name\":"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].message").exists());
    }

    @Test
    void reportsAMissingBody() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].message").value("Request body is missing or not readable"));
    }

    @Test
    void reportsAQueryParameterOfTheWrongType() throws Exception {
        mvc.perform(get("/test/query").param("from", "2027-1").param("size", "5"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("from"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a month in the form yyyy-MM"));
    }

    @Test
    void reportsAMissingQueryParameter() throws Exception {
        mvc.perform(get("/test/query").param("size", "5"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("from"))
                .andExpect(jsonPath("$.errors[0].message").value("is required"));
    }

    @Test
    void reportsAConstraintOnAQueryParameter() throws Exception {
        mvc.perform(get("/test/query").param("from", "2027-01").param("size", "0"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("size"));
    }

    @Test
    void reportsAMalformedPathVariable() throws Exception {
        mvc.perform(get("/test/uuid/{id}", "not-a-uuid"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("id"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a UUID"));
    }

    @Test
    void convertsAValidPeriodParameter() throws Exception {
        mvc.perform(get("/test/query").param("from", "2027-01").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2027-01"))
                .andExpect(jsonPath("$.amount").value("12000.00"));
    }

    @Test
    void mapsAnOptimisticLockConflict() throws Exception {
        mvc.perform(get("/test/optimistic")).andExpect(ProblemMatchers.problem(409, "optimistic-lock"));
    }

    @Test
    void mapsAMethodSecurityDenialToForbiddenNotServerError() throws Exception {
        mvc.perform(get("/test/denied")).andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void hidesTheDetailOfUnexpectedErrors() throws Exception {
        var result = mvc.perform(get("/test/boom"))
                .andExpect(ProblemMatchers.problem(500, "internal-error"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("secret internals");
    }

    @Test
    void mapsAnUnsupportedMediaType() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(ProblemMatchers.problem(415, "unsupported-media-type"));
    }

    @Test
    void mapsAnUnsupportedMethodAndKeepsTheAllowHeader() throws Exception {
        mvc.perform(delete("/test/body"))
                .andExpect(ProblemMatchers.problem(405, "method-not-allowed"))
                .andExpect(header().string("Allow", "POST"));
    }

    private List<String> pointers(String body) {
        return json.readTree(body).get("errors").valueStream()
                .map(error -> error.get("pointer").stringValue())
                .toList();
    }

    private static DefaultFormattingConversionService conversionService() {
        DefaultFormattingConversionService conversionService = new DefaultFormattingConversionService();
        conversionService.addConverter(String.class, Period.class, Period::parse);
        return conversionService;
    }

    record SampleLine(@NotNull @PositiveOrZero BigDecimal value) {}

    record SampleRequest(@NotBlank String name, @NotNull Period period, @NotEmpty List<@Valid SampleLine> lines) {}

    record SampleResponse(Period from, BigDecimal amount) {}

    @RestController
    static class SampleController {

        @GetMapping("/test/domain/{code}")
        void domain(@PathVariable String code) {
            throw EXCEPTIONS.get(code);
        }

        @PostMapping("/test/body")
        void body(@Valid @RequestBody SampleRequest request) {}

        @PostMapping("/test/array")
        void array(@RequestBody @NotEmpty List<@NotNull @Valid SampleLine> lines) {}

        @GetMapping("/test/query")
        SampleResponse query(@RequestParam Period from, @RequestParam @Min(1) int size) {
            return new SampleResponse(from, new BigDecimal("12000.00"));
        }

        @GetMapping("/test/uuid/{id}")
        void uuid(@PathVariable UUID id) {}

        @GetMapping("/test/optimistic")
        void optimistic() {
            throw new ObjectOptimisticLockingFailureException("PlanVersion", 1L);
        }

        @GetMapping("/test/denied")
        void denied() {
            throw new AuthorizationDeniedException("Access Denied");
        }

        @GetMapping("/test/boom")
        void boom() {
            throw new IllegalStateException("secret internals");
        }
    }
}
