package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/** HTTP 404. The addressed resource does not exist. */
public final class NotFoundException extends DomainException {

    public static final String CODE = "not-found";

    /** Detail {@code "<resource> <id> not found"}, for example {@code "Plan version 7 not found"}. */
    public NotFoundException(String resource, Object id) {
        super(CODE, Objects.requireNonNull(resource, "resource") + " " + id + " not found", List.of());
    }
}
