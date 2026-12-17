package com.example.bpp.platform.internal.config;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * The one place where JSON shapes of shared value types are defined (Jackson 3).
 *
 * <ul>
 *   <li>{@link BigDecimal} is written as a JSON string with {@link BigDecimal#toPlainString()}, never
 *       a number or exponent. The scale is whatever the response record holds. It is read only from a
 *       JSON string matching the contract's {@code Decimal} pattern.
 *   <li>{@link Period} is written and read as {@code yyyy-MM}.
 * </ul>
 */
public final class BppJacksonModule extends SimpleModule {

    /** The contract's {@code Decimal} pattern. */
    static final Pattern DECIMAL = Pattern.compile("^-?\\d+(\\.\\d+)?$");

    public BppJacksonModule() {
        super("bpp");
        addSerializer(BigDecimal.class, new PlainDecimalSerializer());
        addDeserializer(BigDecimal.class, new StrictDecimalDeserializer());
        addSerializer(Period.class, new PeriodSerializer());
        addDeserializer(Period.class, new PeriodDeserializer());
    }

    static final class PlainDecimalSerializer extends StdSerializer<BigDecimal> {

        PlainDecimalSerializer() {
            super(BigDecimal.class);
        }

        @Override
        public void serialize(BigDecimal value, JsonGenerator gen, SerializationContext ctxt) {
            gen.writeString(value.toPlainString());
        }
    }

    static final class StrictDecimalDeserializer extends StdDeserializer<BigDecimal> {

        StrictDecimalDeserializer() {
            super(BigDecimal.class);
        }

        @Override
        public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) {
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return (BigDecimal) ctxt.handleUnexpectedToken(ctxt.constructType(BigDecimal.class), p.currentToken(), p,
                        "Decimal values must be JSON strings, for example \"12.50\"");
            }
            String text = p.getString().trim();
            if (!DECIMAL.matcher(text).matches()) {
                return (BigDecimal) ctxt.handleWeirdStringValue(BigDecimal.class, text,
                        "must be a decimal number without exponent");
            }
            return new BigDecimal(text);
        }
    }

    static final class PeriodSerializer extends StdSerializer<Period> {

        PeriodSerializer() {
            super(Period.class);
        }

        @Override
        public void serialize(Period value, JsonGenerator gen, SerializationContext ctxt) {
            gen.writeString(value.toString());
        }
    }

    static final class PeriodDeserializer extends StdDeserializer<Period> {

        PeriodDeserializer() {
            super(Period.class);
        }

        @Override
        public Period deserialize(JsonParser p, DeserializationContext ctxt) {
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return (Period) ctxt.handleUnexpectedToken(ctxt.constructType(Period.class), p.currentToken(), p,
                        "A period must be a JSON string yyyy-MM");
            }
            String text = p.getString().trim();
            try {
                return Period.parse(text);
            } catch (IllegalArgumentException e) {
                return (Period) ctxt.handleWeirdStringValue(Period.class, text, "must be yyyy-MM");
            }
        }
    }
}
