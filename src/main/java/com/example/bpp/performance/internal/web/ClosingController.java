package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.MonthEndCloseService;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.Period;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/closings")
class ClosingController {

    private final MonthEndCloseService closings;

    ClosingController(MonthEndCloseService closings) {
        this.closings = closings;
    }

    /** {@code OPEN} for a month that was never closed. */
    @GetMapping("/{period}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public ClosingResponse getClosing(@PathVariable(name = "period") Period period) {
        return ClosingResponse.of(closings.find(period));
    }

    /** {@code 202} with the {@code MONTH_END_CLOSE} job; {@code 409} (INV-C1), {@code 422} (INV-C2 to INV-C5). */
    @PostMapping("/{period}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.close')")
    public ResponseEntity<JobView> closePeriod(@PathVariable(name = "period") Period period,
            @Valid @RequestBody ClosePeriodRequest request, Authentication authentication) {
        return JobService.accepted(closings.start(period, request.planVersionId(), authentication.getName()));
    }
}
