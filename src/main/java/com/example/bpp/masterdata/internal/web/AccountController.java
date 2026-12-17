package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.Accounts;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController {

    private final Accounts accounts;

    AccountController(Accounts accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<AccountResponse> listAccounts() {
        return accounts.list().stream().map(AccountResponse::of).toList();
    }
}
