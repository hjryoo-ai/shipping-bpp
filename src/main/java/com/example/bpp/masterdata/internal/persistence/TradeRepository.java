package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Trade;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradeRepository extends JpaRepository<Trade, Long> {

    List<Trade> findAllByOrderByCodeAsc();

    Optional<Trade> findByCode(String code);

    boolean existsByCode(String code);
}
