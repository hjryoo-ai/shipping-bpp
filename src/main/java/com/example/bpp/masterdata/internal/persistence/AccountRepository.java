package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Account;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

    List<Account> findAllByOrderBySortOrderAsc();

    Optional<Account> findByCode(String code);
}
