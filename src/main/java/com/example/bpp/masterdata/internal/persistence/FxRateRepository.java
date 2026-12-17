package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code fx_rate} table. Joins the caller's transaction. */
@Repository
public class FxRateRepository {

    private final JdbcClient jdbc;

    FxRateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<FxRateView> findBySet(long fxRateSetId) {
        return jdbc.sql("""
                        select period, currency, rate_to_usd from fx_rate
                        where fx_rate_set_id = :setId
                        order by period, currency
                        """)
                .param("setId", fxRateSetId)
                .query(FxRateRepository::toView)
                .list();
    }

    public Optional<BigDecimal> findRate(long fxRateSetId, Period period, String currency) {
        return jdbc.sql("""
                        select rate_to_usd from fx_rate
                        where fx_rate_set_id = :setId and period = :period and currency = :currency
                        """)
                .param("setId", fxRateSetId)
                .param("period", period.firstDay())
                .param("currency", currency)
                .query(BigDecimal.class)
                .optional();
    }

    /** The id and lock flag of a set, holding a share lock on its row until the transaction ends. */
    public Optional<SetState> findSetByCodeForShare(String code) {
        return jdbc.sql("select id, locked from fx_rate_set where code = :code for share")
                .param("code", code)
                .query((rs, rowNum) -> new SetState(rs.getLong("id"), rs.getBoolean("locked")))
                .optional();
    }

    /** Inserts one rate or overwrites it; true when it was inserted. */
    public boolean upsertOne(long fxRateSetId, FxRateView rate) {
        return jdbc.sql("""
                        insert into fx_rate (fx_rate_set_id, period, currency, rate_to_usd)
                        values (:setId, :period, :currency, :rate)
                        on conflict (fx_rate_set_id, period, currency) do update set rate_to_usd = excluded.rate_to_usd
                        returning (xmax = 0) as inserted
                        """)
                .param("setId", fxRateSetId)
                .param("period", rate.period().firstDay())
                .param("currency", rate.currency())
                .param("rate", rate.rateToUsd())
                .query(Boolean.class)
                .single();
    }

    /** Inserts or overwrites every rate in one JDBC batch. Keys must be distinct. */
    public void upsert(long fxRateSetId, List<FxRateView> rates) {
        if (rates.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        insert into fx_rate (fx_rate_set_id, period, currency, rate_to_usd)
                        values (:setId, :period, :currency, :rate)
                        on conflict (fx_rate_set_id, period, currency) do update set rate_to_usd = excluded.rate_to_usd
                        """)
                .batch();
        for (FxRateView rate : rates) {
            batch = batch.entry(entry -> entry
                    .param("setId", fxRateSetId)
                    .param("period", rate.period().firstDay())
                    .param("currency", rate.currency())
                    .param("rate", rate.rateToUsd()));
        }
        batch.update();
    }

    /** An FX rate set as seen by ingestion. */
    public record SetState(long id, boolean locked) {}

    private static FxRateView toView(ResultSet rs, int rowNum) throws SQLException {
        return new FxRateView(
                Period.ofFirstDay(rs.getObject("period", LocalDate.class)),
                rs.getString("currency"),
                rs.getBigDecimal("rate_to_usd"));
    }
}
