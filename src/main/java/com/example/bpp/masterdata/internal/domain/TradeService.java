package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.NewTrade;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.internal.persistence.TradeRepository;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.ValidationFailedException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class TradeService implements Trades {

    private static final Pattern CODE = Pattern.compile("^[A-Z0-9-]{2,20}$");

    private final TradeRepository repository;
    private final Clock clock;

    TradeService(TradeRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public List<TradeView> list() {
        return repository.findAllByOrderByCodeAsc().stream().map(Trade::toView).toList();
    }

    @Override
    public Optional<TradeView> findById(long id) {
        return repository.findById(id).map(Trade::toView);
    }

    @Override
    public Optional<TradeView> findByCode(String code) {
        return repository.findByCode(code).map(Trade::toView);
    }

    @Override
    @Transactional
    public TradeView create(NewTrade trade) {
        Checks checks = new Checks();
        checks.require(CODE.matcher(trade.code()).matches(), "code", "must match ^[A-Z0-9-]{2,20}$");
        checks.text(trade.name(), 100, "name");
        checks.text(trade.originRegion(), 40, "originRegion");
        checks.text(trade.destinationRegion(), 40, "destinationRegion");
        checks.require(trade.roundVoyageDays() == null || trade.roundVoyageDays() > 0,
                "roundVoyageDays", "must be greater than 0");
        checks.throwIfAny();
        if (repository.existsByCode(trade.code())) {
            throw duplicate(trade.code());
        }
        try {
            return repository.saveAndFlush(new Trade(trade.code(), trade.name(), trade.originRegion(),
                            trade.destinationRegion(), trade.roundVoyageDays(), clock.instant()))
                    .toView();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolations.violates(e, "uq_trade_code")) {
                throw duplicate(trade.code());
            }
            throw e;
        }
    }

    @Override
    @Transactional
    public void setActive(long id, boolean active) {
        Trade trade = repository.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Trade", id));
        if (trade.changeActive(active, clock.instant())) {
            repository.flush();
        }
    }

    private static ValidationFailedException duplicate(String code) {
        return ValidationFailedException.at("code", "A trade with code " + code + " already exists");
    }
}
