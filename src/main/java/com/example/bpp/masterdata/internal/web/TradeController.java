package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.Trades;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trades")
class TradeController {

    private final Trades trades;

    TradeController(Trades trades) {
        this.trades = trades;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<TradeResponse> listTrades() {
        return trades.list().stream().map(TradeResponse::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public TradeResponse createTrade(@Valid @RequestBody TradeRequest request) {
        return TradeResponse.of(trades.create(request.toNewTrade()));
    }

    @PutMapping("/{tradeId}/active")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public void setTradeActive(@PathVariable long tradeId, @Valid @RequestBody ActiveRequest request) {
        trades.setActive(tradeId, request.active());
    }
}
