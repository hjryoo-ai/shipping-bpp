package com.example.bpp.platform.internal.web;

import com.example.bpp.shared.Violation;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** The contract schema {@code Problem}. Absent optional members are left out, never {@code null}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProblemResponse(
        String type, String title, int status, String detail, String instance, String code, List<Error> errors) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Error(String pointer, String message) {

        static Error of(Violation violation) {
            return new Error(violation.pointer(), violation.message());
        }
    }

    /** @param errors empty means the member is left out */
    public static ProblemResponse of(ProblemType type, String detail, String instance, List<Violation> errors) {
        return new ProblemResponse(
                type.type(),
                type.title(),
                type.status().value(),
                detail,
                instance,
                type.code(),
                errors.isEmpty() ? null : errors.stream().map(Error::of).toList());
    }
}
