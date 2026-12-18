package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Trade;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TradeRepository extends JpaRepository<Trade, Long> {

    List<Trade> findAllByOrderByCodeAsc();

    Optional<Trade> findByCode(String code);

    boolean existsByCode(String code);

    /** {@code select ... for update}: serializes changes of one trade. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trade t where t.id = :id")
    Optional<Trade> findByIdForUpdate(@Param("id") long id);
}
