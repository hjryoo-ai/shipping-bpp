package com.example.bpp.masterdata;

import java.util.List;
import java.util.Optional;

/**
 * The ten fixed accounts. Read only: accounts are not changed through the application. Every method
 * joins the caller's transaction when there is one.
 */
public interface Accounts {

    /** All ten accounts ordered by sort order. */
    List<AccountView> list();

    Optional<AccountView> findById(long id);

    Optional<AccountView> findByCode(String code);
}
