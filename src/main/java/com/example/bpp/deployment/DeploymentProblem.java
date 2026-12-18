package com.example.bpp.deployment;

import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * The input of a {@link DeploymentOptimizer} ({@code docs/02-domain-model.md} section 7). Built by the
 * deployment module from the plan version and masterdata.
 *
 * @param periods the months to plan, ascending, each once
 * @param vessels the active vessels, by IMO number
 * @param trades the active trades that have a round-voyage duration, by code
 * @param demand per (month, trade) with a {@code VOL_CEU} plan line, by month and trade code
 */
public record DeploymentProblem(
        List<PeriodDays> periods, List<Vessel> vessels, List<Trade> trades, List<Demand> demand) {

    public DeploymentProblem {
        periods = List.copyOf(periods);
        vessels = List.copyOf(vessels);
        trades = List.copyOf(trades);
        demand = List.copyOf(demand);
    }

    /** A month and its number of days, the time each vessel has in it (INV-D1). */
    public record PeriodDays(Period period, int days) {

        public PeriodDays {
            Objects.requireNonNull(period, "period");
        }

        public static PeriodDays of(Period period) {
            return new PeriodDays(period, period.lengthOfMonth());
        }
    }

    /** @param capacityCeu positive */
    public record Vessel(String imoNumber, int capacityCeu) {

        public Vessel {
            Objects.requireNonNull(imoNumber, "imoNumber");
        }
    }

    /** @param roundVoyageDays days of one round voyage, positive */
    public record Trade(String code, int roundVoyageDays) {

        public Trade {
            Objects.requireNonNull(code, "code");
        }
    }

    /**
     * @param volumeCeu the {@code VOL_CEU} plan value, zero or more
     * @param marginPerCeu USD, 2 decimals: {@code (REV_FREIGHT − VOYAGE costs) ÷ VOL_CEU}, zero when the
     *     volume is zero; may be negative
     */
    public record Demand(Period period, String tradeCode, BigDecimal volumeCeu, Money marginPerCeu) {

        public Demand {
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(tradeCode, "tradeCode");
            Objects.requireNonNull(volumeCeu, "volumeCeu");
            Objects.requireNonNull(marginPerCeu, "marginPerCeu");
            if (!marginPerCeu.isUsd()) {
                throw new IllegalArgumentException("marginPerCeu must be in USD: " + marginPerCeu);
            }
        }
    }
}
