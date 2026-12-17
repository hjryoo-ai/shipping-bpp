package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.masterdata.FuelPrices;
import com.example.bpp.shared.Period;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/fuel-prices")
class FuelPriceController {

    private final FuelPrices fuelPrices;

    FuelPriceController(FuelPrices fuelPrices) {
        this.fuelPrices = fuelPrices;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<FuelPriceResponse> listFuelPrices(@RequestParam(required = false) Period period) {
        List<FuelPriceView> prices = period == null ? fuelPrices.list() : fuelPrices.list(period);
        return prices.stream().map(FuelPriceResponse::of).toList();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public void putFuelPrices(@RequestBody @NotEmpty List<@NotNull @Valid FuelPriceRequest> prices) {
        fuelPrices.put(prices.stream().map(FuelPriceRequest::toView).toList());
    }
}
