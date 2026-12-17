package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code fuel_price} table. Joins the caller's transaction. */
@Repository
public class FuelPriceRepository {

    private final JdbcClient jdbc;

    FuelPriceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<FuelPriceView> findAll() {
        return jdbc.sql("""
                        select period, fuel_grade, price_usd_per_ton from fuel_price
                        order by period, fuel_grade
                        """)
                .query(FuelPriceRepository::toView)
                .list();
    }

    public List<FuelPriceView> findByPeriod(Period period) {
        return jdbc.sql("""
                        select period, fuel_grade, price_usd_per_ton from fuel_price
                        where period = :period
                        order by fuel_grade
                        """)
                .param("period", period.firstDay())
                .query(FuelPriceRepository::toView)
                .list();
    }

    public Optional<FuelPriceView> find(Period period, FuelGrade grade) {
        return jdbc.sql("""
                        select period, fuel_grade, price_usd_per_ton from fuel_price
                        where period = :period and fuel_grade = :grade
                        """)
                .param("period", period.firstDay())
                .param("grade", grade.name())
                .query(FuelPriceRepository::toView)
                .optional();
    }

    /** Inserts or overwrites every price in one JDBC batch. Keys must be distinct. */
    public void upsert(List<FuelPriceView> prices) {
        if (prices.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        insert into fuel_price (period, fuel_grade, price_usd_per_ton)
                        values (:period, :grade, :price)
                        on conflict (period, fuel_grade) do update set price_usd_per_ton = excluded.price_usd_per_ton
                        """)
                .batch();
        for (FuelPriceView price : prices) {
            batch = batch.entry(entry -> entry
                    .param("period", price.period().firstDay())
                    .param("grade", price.fuelGrade().name())
                    .param("price", price.priceUsdPerTon().amount()));
        }
        batch.update();
    }

    private static FuelPriceView toView(ResultSet rs, int rowNum) throws SQLException {
        return new FuelPriceView(
                Period.ofFirstDay(rs.getObject("period", LocalDate.class)),
                FuelGrade.valueOf(rs.getString("fuel_grade")),
                Money.usd(rs.getBigDecimal("price_usd_per_ton")));
    }
}
