package com.example.bpp.planning.internal.domain;

import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Period;
import java.util.Objects;

/** A checked change to one plan line, keyed by (month, trade, account) within one version. */
public sealed interface LineChange {

    Period period();

    long tradeId();

    long accountId();

    /** Insert the line or overwrite its value. */
    record Put(Period period, long tradeId, long accountId, LineValue value) implements LineChange {

        public Put {
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(value, "value");
        }
    }

    /** Delete the line if it exists. */
    record Remove(Period period, long tradeId, long accountId) implements LineChange {

        public Remove {
            Objects.requireNonNull(period, "period");
        }
    }
}
