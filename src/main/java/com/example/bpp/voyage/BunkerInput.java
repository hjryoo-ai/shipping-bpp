package com.example.bpp.voyage;

/**
 * How the bunker cost of a voyage estimate is given ({@code docs/02-domain-model.md} section 6): as an
 * amount, the {@code COST_BUNKER} line, or as a consumption that is priced with the fuel price of the
 * departure month (INV-V1).
 */
public sealed interface BunkerInput permits BunkerAmount, BunkerConsumption {}
