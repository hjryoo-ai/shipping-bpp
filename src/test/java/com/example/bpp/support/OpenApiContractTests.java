package com.example.bpp.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The contract helper itself: it must catch what it is meant to catch. */
class OpenApiContractTests {

    private static final String JOB = """
            {"id":"5b0c1c1e-8a3e-4c57-9d53-2f1f7a6f0b11","type":"MONTH_END_CLOSE","status":"QUEUED",
             "createdAt":"2027-02-03T01:00:00Z","startedAt":null,"finishedAt":null,"errorMessage":null,"result":null}
            """;

    @Test
    void acceptsAValidInstance() {
        OpenApiContract.assertMatches(JOB, "Job");
        OpenApiContract.assertMatchesResponse(JOB, "getJob", 200);
    }

    @Test
    void reportsAMissingRequiredField() {
        String json = """
                {"id":"5b0c1c1e-8a3e-4c57-9d53-2f1f7a6f0b11","type":"LOAD","createdAt":"2027-02-03T01:00:00Z"}
                """;

        assertThat(OpenApiContract.violations(json, "Job")).containsExactly("$: missing required field 'status'");
        assertThatThrownBy(() -> OpenApiContract.assertMatches(json, "Job"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("missing required field 'status'");
    }

    @Test
    void reportsAFieldThatIsNotInTheContract() {
        String json = """
                {"id":"5b0c1c1e-8a3e-4c57-9d53-2f1f7a6f0b11","type":"LOAD","status":"QUEUED",
                 "createdAt":"2027-02-03T01:00:00Z","requestedBy":"alice"}
                """;

        assertThat(OpenApiContract.violations(json, "Job")).containsExactly("$.requestedBy: field is not in the contract");
    }

    @Test
    void reportsADecimalWrittenAsANumber() {
        String json = """
                {"period":"2027-01","currency":"EUR","rateToUsd":1.1}
                """;

        assertThat(OpenApiContract.violations(json, "FxRate"))
                .singleElement().asString().startsWith("$.rateToUsd: expected string but was number");
    }

    @Test
    void reportsADecimalThatBreaksThePattern() {
        String json = """
                {"period":"2027-01","currency":"EUR","rateToUsd":"1.1e0"}
                """;

        assertThat(OpenApiContract.violations(json, "FxRate")).singleElement().asString().contains("does not match");
    }

    @Test
    void followsOneOfWithNull() {
        String figures = """
                {"revenue":"3000000.00","voyageCost":"870000.00","vesselCost":"1200000.00","result":"930000.00",
                 "days":"30.00","resultPerDay":"31000.00","tcePerDay":"71000.00","utilization":null}
                """;
        String result = "{\"voyageId\":1,\"estimate\":" + figures + ",\"actual\":" + figures + "}";

        OpenApiContract.assertMatches(result, "VoyageResult");
        assertThat(OpenApiContract.violations(result.replace("\"utilization\":null", "\"utilization\":0.5"), "VoyageResult"))
                .hasSize(2)
                .allSatisfy(v -> assertThat(v).contains("utilization").contains("matches no alternative"));
    }

    @Test
    void mergesAllOfAndChecksArrayItems() {
        String detail = """
                {"id":3,"source":"CARGO","feed":"ACTUALS","status":"APPLIED","receivedCount":5,"appliedCount":4,
                 "skippedCount":0,"rejectedCount":1,"controlCount":5,"controlTotal":"16843800","stagedTotal":"16843800",
                 "startedAt":"2027-02-02T00:00:00Z","finishedAt":"2027-02-02T00:00:05Z",
                 "rejected":[{"sourceKey":"c-1","reason":"UNKNOWN_REFERENCE","detail":null}]}
                """;

        OpenApiContract.assertMatches(detail, "LoadBatchDetail");
        assertThat(OpenApiContract.violations(detail.replace("UNKNOWN_REFERENCE", "TYPO"), "LoadBatchDetail"))
                .singleElement().asString().startsWith("$.rejected[0].reason:");
        assertThat(OpenApiContract.violations(detail.replace("\"appliedCount\":4,", ""), "LoadBatchDetail"))
                .containsExactly("$: missing required field 'appliedCount'");
        assertThat(OpenApiContract.violations(detail.replace("\"stagedTotal\"", "\"stagedSum\""), "LoadBatchDetail"))
                .containsExactly("$.stagedSum: field is not in the contract");
    }

    @Test
    void checksArraysOfASchema() {
        String vessels = """
                [{"id":1,"imoNumber":"9000001","name":"Sample","capacityCeu":6000,"ownership":"OWNED","active":true},
                 {"id":2,"imoNumber":"900000","name":"Sample","capacityCeu":6000,"ownership":"OWNED","active":true}]
                """;

        assertThat(OpenApiContract.violationsOfArray(vessels, "Vessel"))
                .singleElement().asString().startsWith("$[1].imoNumber:");
    }

    @Test
    void checksFormatsAndEnums() {
        String json = """
                {"id":"not-a-uuid","type":"LOAD","status":"DONE","createdAt":"2027-02-03T10:00:00+09:00"}
                """;

        assertThat(OpenApiContract.violations(json, "Job")).containsExactlyInAnyOrder(
                "$.id: \"not-a-uuid\" is not a UUID",
                "$.status: \"DONE\" is not one of [QUEUED, RUNNING, SUCCEEDED, FAILED]",
                "$.createdAt: \"2027-02-03T10:00:00+09:00\" is not in UTC");
    }

    @Test
    void checksTheProblemSchemaForErrorResponses() {
        String problem = """
                {"type":"urn:bpp:problem:not-found","title":"Not found","status":404,"code":"not-found",
                 "errors":[{"pointer":"jobId"}]}
                """;

        assertThat(OpenApiContract.violations(problem, "Problem"))
                .containsExactly("$.errors[0]: missing required field 'message'");
        OpenApiContract.assertMatchesResponse(problem.replace("{\"pointer\":\"jobId\"}", "{\"message\":\"x\"}"), "getJob", 404);
    }

    @Test
    void allowsAnyMembersWhereTheContractSaysSo() {
        OpenApiContract.assertMatches(JOB.replace("\"result\":null", "\"result\":{\"loadBatchId\":3}"), "Job");
    }

    @Test
    void everyReferenceInTheContractResolves() {
        assertThat(OpenApiContract.unresolvableReferences()).isEmpty();
    }

    @Test
    void refusesUnknownSchemasAndOperations() {
        assertThatThrownBy(() -> OpenApiContract.assertMatches("{}", "Nope")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OpenApiContract.assertMatchesResponse("{}", "nope", 200))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
