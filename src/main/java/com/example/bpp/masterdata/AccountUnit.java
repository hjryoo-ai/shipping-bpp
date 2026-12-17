package com.example.bpp.masterdata;

/**
 * The unit of an account's values. A {@code MONEY} value has a currency; a {@code CEU} or {@code DAY}
 * value has none (INV-P4, INV-A4).
 */
public enum AccountUnit {
    CEU,
    DAY,
    MONEY
}
