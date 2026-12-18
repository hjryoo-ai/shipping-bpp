package com.example.bpp.voyage;

import com.example.bpp.shared.Money;
import java.util.Objects;

/** The bunker cost given as an amount: the {@code COST_BUNKER} line of an estimate, stored as given. */
public record BunkerAmount(Money amount) implements BunkerInput {

    public BunkerAmount {
        Objects.requireNonNull(amount, "amount");
    }
}
