package com.example.bpp.voyage;

import com.example.bpp.masterdata.NewTrade;
import com.example.bpp.masterdata.NewVessel;
import com.example.bpp.masterdata.Ownership;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test data for voyages. Vessels and trades go through the masterdata API; ports are inserted with SQL
 * to keep this class free of the {@code Ports} bean ({@code POST /ports} is covered by its own tests).
 */
public final class VoyageTestData {

    public static final String OPS = "OPS";
    public static final Instant T1 = Instant.parse("2027-01-05T03:00:00Z");
    public static final Instant T2 = Instant.parse("2027-01-06T03:00:00Z");
    public static final Instant T3 = Instant.parse("2027-01-07T03:00:00Z");

    private final Vessels vessels;
    private final Trades trades;
    private final JdbcClient jdbc;

    public VoyageTestData(Vessels vessels, Trades trades, JdbcClient jdbc) {
        this.vessels = vessels;
        this.trades = trades;
        this.jdbc = jdbc;
    }

    /** Vessels 9000001 and 9000002, trades KR-EU and KR-NA, ports KRPTK, DEBRV and USBAL. */
    public void masterData() {
        vessels.create(new NewVessel("9000001", "Example Ace", 6500, Ownership.OWNED));
        vessels.create(new NewVessel("9000002", "Example Beta", 5000, Ownership.CHARTERED));
        trades.create(new NewTrade("KR-EU", "Korea to Europe", "KOREA", "EUROPE", 60));
        trades.create(new NewTrade("KR-NA", "Korea to North America", "KOREA", "NORTH_AMERICA", 45));
        port("KRPTK", "Pyeongtaek");
        port("DEBRV", "Bremerhaven");
        port("USBAL", "Baltimore");
    }

    public void port(String unlocode, String name) {
        jdbc.sql("insert into port (unlocode, name) values (:unlocode, :name)")
                .param("unlocode", unlocode)
                .param("name", name)
                .update();
    }

    /** The record of {@code docs/05-integration-batch.md} section 2, with another key, number and time. */
    public static VoyageRecord record(String sourceKey, String voyageNo, Instant updatedAt) {
        return new VoyageRecord(sourceKey, updatedAt, false, voyageNo, "9000001", "KR-EU", "KRPTK", "DEBRV",
                LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "SAILING");
    }

    public static VoyageRecord record(String sourceKey, String voyageNo, String trade, String departure,
            String arrival) {
        return new VoyageRecord(sourceKey, T1, false, voyageNo, "9000002", trade, null, null,
                LocalDate.parse(departure), LocalDate.parse(arrival), "PLANNED");
    }

    public static VoyageRecord deletion(String sourceKey, Instant updatedAt) {
        return new VoyageRecord(sourceKey, updatedAt, true, null, null, null, null, null, null, null, null);
    }

    public long count() {
        return jdbc.sql("select count(*) from voyage").query(Long.class).single();
    }

    /** {@code voyage_no vessel trade load discharge departure arrival status updated_at} of one source key. */
    public String stored(String sourceKey) {
        return jdbc.sql("""
                        select v.voyage_no || ' ' || v.vessel_id || ' ' || v.trade_id || ' '
                               || coalesce(v.load_port_id::text, '-') || ' ' || coalesce(v.discharge_port_id::text, '-')
                               || ' ' || v.departure_date || ' ' || v.arrival_date || ' ' || v.status
                               || ' ' || to_char(v.source_updated_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
                        from voyage v
                        where v.source_system = 'OPS' and v.source_key = :sourceKey
                        """)
                .param("sourceKey", sourceKey)
                .query(String.class)
                .optional()
                .orElse(null);
    }
}
