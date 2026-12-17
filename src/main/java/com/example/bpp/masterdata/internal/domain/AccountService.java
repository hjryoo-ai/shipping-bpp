package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.internal.persistence.AccountRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class AccountService implements Accounts {

    private final AccountRepository repository;

    AccountService(AccountRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<AccountView> list() {
        return repository.findAllByOrderBySortOrderAsc().stream().map(Account::toView).toList();
    }

    @Override
    public Optional<AccountView> findById(long id) {
        return repository.findById(id).map(Account::toView);
    }

    @Override
    public Optional<AccountView> findByCode(String code) {
        return repository.findByCode(code).map(Account::toView);
    }
}
