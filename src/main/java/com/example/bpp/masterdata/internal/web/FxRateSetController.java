package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FxRateSets;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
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
@RequestMapping("/api/v1/fx-rate-sets")
class FxRateSetController {

    private final FxRateSets fxRateSets;

    FxRateSetController(FxRateSets fxRateSets) {
        this.fxRateSets = fxRateSets;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<FxRateSetResponse> listFxRateSets() {
        return fxRateSets.list().stream().map(FxRateSetResponse::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public FxRateSetResponse createFxRateSet(@Valid @RequestBody FxRateSetRequest request) {
        return FxRateSetResponse.of(fxRateSets.create(request.toNewFxRateSet()));
    }

    @GetMapping("/{fxRateSetId}/rates")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<FxRateResponse> listFxRates(@PathVariable long fxRateSetId) {
        return fxRateSets.listRates(fxRateSetId).stream().map(FxRateResponse::of).toList();
    }

    /** INV-M1: a locked set answers {@code 409 fx-rate-set-locked}. */
    @PutMapping("/{fxRateSetId}/rates")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public void putFxRates(
            @PathVariable long fxRateSetId, @RequestBody @NotEmpty List<@NotNull @Valid FxRateRequest> rates) {
        fxRateSets.putRates(fxRateSetId, rates.stream().map(FxRateRequest::toView).toList());
    }
}
