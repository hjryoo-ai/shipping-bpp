package com.example.bpp.voyage.internal.persistence;

import com.example.bpp.voyage.VoyageStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL for the {@code voyage} table. Joins the caller's transaction. Everything is plain JDBC, so a write
 * inside a savepoint leaves no JPA state behind when the savepoint is rolled back.
 */
@Repository
public class VoyageRepository {

    private static final String COLUMNS = """
            id, voyage_no, vessel_id, trade_id, load_port_id, discharge_port_id, departure_date, arrival_date, status
            """;

    private final JdbcClient jdbc;

    VoyageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<VoyageRow> findById(long id) {
        return jdbc.sql("select " + COLUMNS + " from voyage where id = :id")
                .param("id", id)
                .query(VoyageRepository::toRow)
                .optional();
    }

    /** The voyage with a row lock until the transaction ends, so its status and estimate change one writer at a time. */
    public Optional<VoyageRow> findByIdForUpdate(long id) {
        return jdbc.sql("select " + COLUMNS + " from voyage where id = :id for update")
                .param("id", id)
                .query(VoyageRepository::toRow)
                .optional();
    }

    public Optional<VoyageRow> findByVoyageNo(String voyageNo) {
        return jdbc.sql("select " + COLUMNS + " from voyage where voyage_no = :voyageNo")
                .param("voyageNo", voyageNo)
                .query(VoyageRepository::toRow)
                .optional();
    }

    /**
     * One page ordered by departure date descending, then id descending.
     *
     * @param tradeId {@code null} for every trade
     */
    public List<VoyageRow> findPage(Long tradeId, LocalDate departureFrom, LocalDate departureTo, int size, long offset) {
        Filter filter = Filter.of(tradeId, departureFrom, departureTo);
        var statement = jdbc.sql("select " + COLUMNS + " from voyage" + filter.where()
                        + " order by departure_date desc, id desc limit :limit offset :offset")
                .param("limit", size)
                .param("offset", offset);
        return filter.bind(statement).query(VoyageRepository::toRow).list();
    }

    public long count(Long tradeId, LocalDate departureFrom, LocalDate departureTo) {
        Filter filter = Filter.of(tradeId, departureFrom, departureTo);
        return filter.bind(jdbc.sql("select count(*) from voyage" + filter.where())).query(Long.class).single();
    }

    /** The stored voyage of a source key with a row lock until the transaction ends. */
    public Optional<StoredSource> findBySourceForUpdate(String sourceSystem, String sourceKey) {
        return jdbc.sql("""
                        select id, source_updated_at from voyage
                        where source_system = :sourceSystem and source_key = :sourceKey
                        for update
                        """)
                .param("sourceSystem", sourceSystem)
                .param("sourceKey", sourceKey)
                .query((rs, rowNum) -> new StoredSource(rs.getLong("id"), instant(rs, "source_updated_at")))
                .optional();
    }

    /** {@code source_system/source_key} of another voyage that uses {@code voyageNo}. */
    public Optional<String> findOtherOwnerOfVoyageNo(String voyageNo, String sourceSystem, String sourceKey) {
        return jdbc.sql("""
                        select source_system || '/' || source_key from voyage
                        where voyage_no = :voyageNo
                          and not (source_system = :sourceSystem and source_key = :sourceKey)
                        """)
                .param("voyageNo", voyageNo)
                .param("sourceSystem", sourceSystem)
                .param("sourceKey", sourceKey)
                .query(String.class)
                .optional();
    }

    /**
     * Inserts the voyage or overwrites the one of the same source key when the stored
     * {@code source_updated_at} is older, as {@code docs/sql/actual-upsert.sql} does for actual lines.
     *
     * @return {@code true} inserted, {@code false} overwritten, empty when the stored voyage is as new or newer
     */
    public Optional<Boolean> upsert(VoyageWrite voyage, Instant now) {
        return jdbc.sql("""
                        insert into voyage (voyage_no, vessel_id, trade_id, load_port_id, discharge_port_id,
                                            departure_date, arrival_date, status,
                                            source_system, source_key, source_updated_at, created_at, updated_at)
                        values (:voyageNo, :vesselId, :tradeId, :loadPortId, :dischargePortId,
                                :departureDate, :arrivalDate, :status,
                                :sourceSystem, :sourceKey, :sourceUpdatedAt, :now, :now)
                        on conflict (source_system, source_key) do update
                            set voyage_no         = excluded.voyage_no,
                                vessel_id         = excluded.vessel_id,
                                trade_id          = excluded.trade_id,
                                load_port_id      = excluded.load_port_id,
                                discharge_port_id = excluded.discharge_port_id,
                                departure_date    = excluded.departure_date,
                                arrival_date      = excluded.arrival_date,
                                status            = excluded.status,
                                source_updated_at = excluded.source_updated_at,
                                updated_at        = excluded.updated_at
                            where voyage.source_updated_at < excluded.source_updated_at
                        returning (xmax = 0) as inserted
                        """)
                .param("voyageNo", voyage.voyageNo())
                .param("vesselId", voyage.vesselId())
                .param("tradeId", voyage.tradeId())
                .param("loadPortId", voyage.loadPortId(), Types.BIGINT)
                .param("dischargePortId", voyage.dischargePortId(), Types.BIGINT)
                .param("departureDate", voyage.departureDate())
                .param("arrivalDate", voyage.arrivalDate())
                .param("status", voyage.status().name())
                .param("sourceSystem", voyage.sourceSystem())
                .param("sourceKey", voyage.sourceKey())
                .param("sourceUpdatedAt", utc(voyage.sourceUpdatedAt()))
                .param("now", utc(now))
                .query(Boolean.class)
                .optional();
    }

    /** Deletes the voyage; its estimate lines go with it ({@code on delete cascade}). */
    public void delete(long id) {
        jdbc.sql("delete from voyage where id = :id").param("id", id).update();
    }

    /** The values of one voyage to write. */
    public record VoyageWrite(
            String voyageNo,
            long vesselId,
            long tradeId,
            Long loadPortId,
            Long dischargePortId,
            LocalDate departureDate,
            LocalDate arrivalDate,
            VoyageStatus status,
            String sourceSystem,
            String sourceKey,
            Instant sourceUpdatedAt) {}

    /** A stored voyage as its source identity sees it. */
    public record StoredSource(long id, Instant sourceUpdatedAt) {}

    /** A {@code voyage} row with the identifiers of what it refers to. */
    public record VoyageRow(
            long id,
            String voyageNo,
            long vesselId,
            long tradeId,
            Long loadPortId,
            Long dischargePortId,
            LocalDate departureDate,
            LocalDate arrivalDate,
            VoyageStatus status) {}

    /** The optional filters of the list. Only fixed SQL fragments are concatenated; values are parameters. */
    private record Filter(Long tradeId, LocalDate departureFrom, LocalDate departureTo) {

        static Filter of(Long tradeId, LocalDate departureFrom, LocalDate departureTo) {
            return new Filter(tradeId, departureFrom, departureTo);
        }

        String where() {
            List<String> conditions = new ArrayList<>();
            if (tradeId != null) {
                conditions.add("trade_id = :tradeId");
            }
            if (departureFrom != null) {
                conditions.add("departure_date >= :departureFrom");
            }
            if (departureTo != null) {
                conditions.add("departure_date <= :departureTo");
            }
            return conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions);
        }

        JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement) {
            if (tradeId != null) {
                statement = statement.param("tradeId", tradeId);
            }
            if (departureFrom != null) {
                statement = statement.param("departureFrom", departureFrom);
            }
            if (departureTo != null) {
                statement = statement.param("departureTo", departureTo);
            }
            return statement;
        }
    }

    private static VoyageRow toRow(ResultSet rs, int rowNum) throws SQLException {
        return new VoyageRow(
                rs.getLong("id"),
                rs.getString("voyage_no"),
                rs.getLong("vessel_id"),
                rs.getLong("trade_id"),
                rs.getObject("load_port_id", Long.class),
                rs.getObject("discharge_port_id", Long.class),
                rs.getObject("departure_date", LocalDate.class),
                rs.getObject("arrival_date", LocalDate.class),
                VoyageStatus.valueOf(rs.getString("status")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
