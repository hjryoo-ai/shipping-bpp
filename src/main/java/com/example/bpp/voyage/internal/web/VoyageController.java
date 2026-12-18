package com.example.bpp.voyage.internal.web;

import com.example.bpp.shared.NotFoundException;
import com.example.bpp.voyage.VoyageEstimates;
import com.example.bpp.voyage.Voyages;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/voyages")
class VoyageController {

    private final Voyages voyages;
    private final VoyageEstimates estimates;

    VoyageController(Voyages voyages, VoyageEstimates estimates) {
        this.voyages = voyages;
        this.estimates = estimates;
    }

    /** Newest departure first; an unknown trade code gives an empty page. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public VoyagePageResponse listVoyages(
            @RequestParam(name = "tradeCode", required = false) String tradeCode,
            @RequestParam(name = "departureFrom", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate departureFrom,
            @RequestParam(name = "departureTo", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate departureTo,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        return VoyagePageResponse.of(voyages.list(tradeCode, departureFrom, departureTo, page, size));
    }

    @GetMapping("/{voyageId}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public VoyageResponse getVoyage(@PathVariable long voyageId) {
        return voyages.findById(voyageId)
                .map(VoyageResponse::of)
                .orElseThrow(() -> new NotFoundException("Voyage", voyageId));
    }

    /** Replaces the whole estimate (INV-V1, INV-V2). */
    @PutMapping("/{voyageId}/estimate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public void putVoyageEstimate(
            @PathVariable long voyageId, @Valid @RequestBody VoyageEstimateRequest request,
            Authentication authentication) {
        estimates.replace(voyageId, request.toLines(), request.toBunker(), authentication.getName());
    }
}
