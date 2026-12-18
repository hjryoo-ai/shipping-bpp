package com.example.bpp.masterdata.internal.web;

import jakarta.validation.constraints.NotNull;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Contract schema {@code ActiveInput}. */
record ActiveRequest(@NotNull @JsonDeserialize(using = StrictBoolean.class) Boolean active) {

    /**
     * Accepts only JSON {@code true} and {@code false}. Jackson's default scalar coercion would read
     * {@code 0}, {@code 1} and {@code "false"} as booleans; for a flag that takes a vessel or trade out of
     * deployment, anything but a JSON boolean is a {@code 400} at {@code active}.
     */
    static final class StrictBoolean extends ValueDeserializer<Boolean> {

        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            JsonToken token = parser.currentToken();
            if (token == JsonToken.VALUE_TRUE) {
                return Boolean.TRUE;
            }
            if (token == JsonToken.VALUE_FALSE) {
                return Boolean.FALSE;
            }
            return (Boolean) context.handleUnexpectedToken(Boolean.class, parser);
        }
    }
}
