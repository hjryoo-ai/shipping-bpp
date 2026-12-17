package com.example.bpp.platform.internal.web;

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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.MethodParameter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * The one place that turns exceptions into RFC 9457 problem responses
 * ({@code application/problem+json}, {@code type = urn:bpp:problem:<code>}).
 *
 * <p>Request-format errors become {@code 400 validation-failed} with every violation in
 * {@code errors}. Method-security denials become {@code 403 forbidden} here, because they are thrown
 * inside the controller call and would otherwise fall through to {@code 500}.
 */
@RestControllerAdvice
class ProblemDetailsAdvice {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvice.class);

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemResponse> domain(DomainException e, HttpServletRequest request) {
        ProblemType type = switch (e) {
            case ValidationFailedException _ -> ProblemType.VALIDATION_FAILED;
            case NotFoundException _ -> ProblemType.NOT_FOUND;
            case PlanVersionNotDraftException _ -> ProblemType.PLAN_VERSION_NOT_DRAFT;
            case PeriodClosedException _ -> ProblemType.PERIOD_CLOSED;
            case FxRateSetLockedException _ -> ProblemType.FX_RATE_SET_LOCKED;
            case LoadInProgressException _ -> ProblemType.LOAD_IN_PROGRESS;
            case PlanVersionNotConfirmableException _ -> ProblemType.PLAN_VERSION_NOT_CONFIRMABLE;
            case FxRateMissingException _ -> ProblemType.FX_RATE_MISSING;
            case ClosePreconditionsFailedException _ -> ProblemType.CLOSE_PRECONDITIONS_FAILED;
        };
        log.debug("Domain rule violated: {} {}", e.code(), e.getMessage());
        return problem(type, e.detail(), request, e.errors());
    }

    /** Bean Validation of {@code @Valid} bodies and bound objects. */
    @ExceptionHandler(BindException.class)
    ResponseEntity<ProblemResponse> bind(BindException e, HttpServletRequest request) {
        List<Violation> errors = new ArrayList<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            errors.add(Violation.at(error.getField(), messageOf(error)));
        }
        for (ObjectError error : e.getBindingResult().getGlobalErrors()) {
            errors.add(Violation.of(messageOf(error)));
        }
        return validationFailed(errors, request);
    }

    /**
     * Constraints on controller method parameters, for example {@code @Min(1) @RequestParam int size},
     * or on the items of a JSON array body ({@code @RequestBody List<@Valid Item>}). Errors inside a
     * body are pointed at from the body root, like body read errors: {@code [2].rateToUsd}, {@code [2]},
     * or {@code $} for the whole body.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ProblemResponse> methodValidation(HandlerMethodValidationException e, HttpServletRequest request) {
        List<Violation> errors = new ArrayList<>();
        for (ParameterValidationResult result : e.getParameterValidationResults()) {
            if (result.getMethodParameter().hasParameterAnnotation(RequestBody.class)) {
                String item = containerPointer(result);
                if (result instanceof ParameterErrors parameterErrors) {
                    for (FieldError error : parameterErrors.getFieldErrors()) {
                        String field = error.getField();
                        errors.add(Violation.at(item.isEmpty() ? field : item + "." + field, messageOf(error)));
                    }
                    for (ObjectError error : parameterErrors.getGlobalErrors()) {
                        errors.add(Violation.at(item.isEmpty() ? "$" : item, messageOf(error)));
                    }
                } else {
                    for (var error : result.getResolvableErrors()) {
                        errors.add(Violation.at(item.isEmpty() ? "$" : item,
                                error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage()));
                    }
                }
            } else if (result instanceof ParameterErrors parameterErrors) {
                for (FieldError error : parameterErrors.getFieldErrors()) {
                    errors.add(Violation.at(error.getField(), messageOf(error)));
                }
                for (ObjectError error : parameterErrors.getGlobalErrors()) {
                    errors.add(Violation.at(parameterName(result.getMethodParameter()), messageOf(error)));
                }
            } else {
                String pointer = parameterName(result.getMethodParameter());
                if (result.getContainerIndex() != null) {
                    pointer = pointer + "[" + result.getContainerIndex() + "]";
                } else if (result.getContainerKey() != null) {
                    pointer = pointer + "[" + result.getContainerKey() + "]";
                }
                for (var error : result.getResolvableErrors()) {
                    errors.add(Violation.at(pointer, error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage()));
                }
            }
        }
        for (var error : e.getCrossParameterValidationResults()) {
            errors.add(Violation.of(error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage()));
        }
        return validationFailed(errors, request);
    }

    /** Method validation of {@code @Validated} beans outside the web layer. */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ProblemResponse> constraintViolation(ConstraintViolationException e, HttpServletRequest request) {
        List<Violation> errors = e.getConstraintViolations().stream()
                .map(v -> Violation.at(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        return validationFailed(errors, request);
    }

    /** Unreadable body: malformed JSON, wrong JSON type, bad decimal or period. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemResponse> notReadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        Violation violation = switch (e.getMostSpecificCause()) {
            case UnrecognizedPropertyException u -> Violation.at(pointerOf(u), "is not a known field");
            case MismatchedInputException m when !m.getPath().isEmpty() -> Violation.at(pointerOf(m), mismatchMessage(m));
            case StreamReadException _ -> Violation.of("Request body is not valid JSON");
            case JacksonException j when !j.getPath().isEmpty() -> Violation.at(pointerOf(j), "is invalid");
            default -> Violation.of("Request body is missing or not readable");
        };
        return validationFailed(List.of(violation), request);
    }

    /** A path variable or query parameter that cannot be converted, for example a bad UUID or month. */
    @ExceptionHandler(TypeMismatchException.class)
    ResponseEntity<ProblemResponse> typeMismatch(TypeMismatchException e, HttpServletRequest request) {
        String pointer = e instanceof MethodArgumentTypeMismatchException m ? m.getName() : e.getPropertyName();
        return validationFailed(List.of(Violation.at(pointer == null ? "?" : pointer, expectedFormat(e.getRequiredType()))), request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ProblemResponse> missingParameter(MissingServletRequestParameterException e, HttpServletRequest request) {
        return validationFailed(List.of(Violation.at(e.getParameterName(), "is required")), request);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ProblemResponse> missingHeader(MissingRequestHeaderException e, HttpServletRequest request) {
        return validationFailed(List.of(Violation.at(e.getHeaderName(), "header is required")), request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<ProblemResponse> optimisticLock(OptimisticLockingFailureException e, HttpServletRequest request) {
        log.info("Optimistic lock conflict: {}", e.getMessage());
        return problem(ProblemType.OPTIMISTIC_LOCK,
                "The resource was changed by someone else. Read it again and retry.", request, List.of());
    }

    @ExceptionHandler(jakarta.persistence.OptimisticLockException.class)
    ResponseEntity<ProblemResponse> jpaOptimisticLock(jakarta.persistence.OptimisticLockException e, HttpServletRequest request) {
        log.info("Optimistic lock conflict: {}", e.getMessage());
        return problem(ProblemType.OPTIMISTIC_LOCK,
                "The resource was changed by someone else. Read it again and retry.", request, List.of());
    }

    /** Thrown by {@code @PreAuthorize} inside the call; not seen by the security filter chain. */
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemResponse> accessDenied(AccessDeniedException e, HttpServletRequest request) {
        return problem(ProblemType.FORBIDDEN, null, request, List.of());
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ProblemResponse> unauthenticated(AuthenticationException e, HttpServletRequest request) {
        return problem(ProblemType.UNAUTHORIZED, null, request, List.of());
    }

    /**
     * Everything else. Spring MVC's own exceptions carry a status ({@link ErrorResponse}); unknown
     * exceptions are {@code 500 internal-error} without detail, logged with the stack trace.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemResponse> other(Exception e, HttpServletRequest request) {
        if (e instanceof ErrorResponse errorResponse) {
            ProblemType type = switch (errorResponse.getStatusCode().value()) {
                case 400 -> ProblemType.VALIDATION_FAILED;
                case 404 -> ProblemType.NOT_FOUND;
                case 405 -> ProblemType.METHOD_NOT_ALLOWED;
                case 406 -> ProblemType.NOT_ACCEPTABLE;
                case 415 -> ProblemType.UNSUPPORTED_MEDIA_TYPE;
                default -> ProblemType.INTERNAL_ERROR;
            };
            if (type == ProblemType.INTERNAL_ERROR) {
                log.error("Unmapped framework error {}", errorResponse.getStatusCode(), e);
                return problem(type, null, request, List.of());
            }
            if (type == ProblemType.VALIDATION_FAILED) {
                String detail = errorResponse.getBody().getDetail();
                return validationFailed(List.of(Violation.of(detail == null ? "Bad request" : detail)), request);
            }
            // Keep headers such as Allow (405) that Spring MVC puts on its own error responses.
            return ResponseEntity.status(type.status())
                    .headers(errorResponse.getHeaders())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(ProblemResponse.of(type, null, request.getRequestURI(), List.of()));
        }
        log.error("Unexpected error on {} {}", request.getMethod(), request.getRequestURI(), e);
        return problem(ProblemType.INTERNAL_ERROR, null, request, List.of());
    }

    private static ResponseEntity<ProblemResponse> validationFailed(List<Violation> errors, HttpServletRequest request) {
        return problem(ProblemType.VALIDATION_FAILED, null, request, errors);
    }

    private static ResponseEntity<ProblemResponse> problem(
            ProblemType type, String detail, HttpServletRequest request, List<Violation> errors) {
        return ResponseEntity.status(type.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponse.of(type, detail, request.getRequestURI(), errors));
    }

    private static String messageOf(ObjectError error) {
        return error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage();
    }

    /** {@code [2]} or {@code [key]} for an item of a container body; empty for the body itself. */
    private static String containerPointer(ParameterValidationResult result) {
        if (result.getContainerIndex() != null) {
            return "[" + result.getContainerIndex() + "]";
        }
        if (result.getContainerKey() != null) {
            return "[" + result.getContainerKey() + "]";
        }
        return "";
    }

    private static String parameterName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null && !requestParam.name().isEmpty()) {
            return requestParam.name();
        }
        String name = parameter.getParameterName();
        return name == null ? "arg" + parameter.getParameterIndex() : name;
    }

    /** {@code lines[2].value} from the Jackson path. */
    private static String pointerOf(JacksonException e) {
        StringBuilder pointer = new StringBuilder();
        for (JacksonException.Reference reference : e.getPath()) {
            if (reference.getPropertyName() != null) {
                if (!pointer.isEmpty()) {
                    pointer.append('.');
                }
                pointer.append(reference.getPropertyName());
            } else if (reference.getIndex() >= 0) {
                pointer.append('[').append(reference.getIndex()).append(']');
            }
        }
        return pointer.isEmpty() ? "$" : pointer.toString();
    }

    private static String mismatchMessage(MismatchedInputException e) {
        // A record component marked @JsonProperty(required = true) that is absent from the JSON, for
        // example LineInput.value, where an explicit null has a meaning of its own.
        String original = e.getOriginalMessage();
        if (original != null && original.startsWith("Missing required creator property")) {
            return "is required";
        }
        Class<?> target = e.getTargetType();
        if (target == null) {
            return "has the wrong type";
        }
        return expectedFormat(target);
    }

    private static String expectedFormat(Class<?> type) {
        if (type == null) {
            return "has the wrong type";
        }
        if (type == Period.class) {
            return "must be a month in the form yyyy-MM";
        }
        if (type == java.math.BigDecimal.class) {
            return "must be a decimal number written as a JSON string";
        }
        if (type == UUID.class) {
            return "must be a UUID";
        }
        if (type == LocalDate.class) {
            return "must be a date in the form yyyy-MM-dd";
        }
        if (type == Integer.class || type == int.class || type == Long.class || type == long.class) {
            return "must be an integer";
        }
        if (type == Boolean.class || type == boolean.class) {
            return "must be true or false";
        }
        if (type.isEnum()) {
            return "must be one of " + java.util.Arrays.toString(type.getEnumConstants());
        }
        return "has the wrong type";
    }
}
