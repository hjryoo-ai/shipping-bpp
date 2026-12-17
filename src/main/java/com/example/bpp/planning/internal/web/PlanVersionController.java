package com.example.bpp.planning.internal.web;

import com.example.bpp.planning.PlanVersionStatus;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/plan-versions")
class PlanVersionController {

    private final PlanVersions planVersions;

    PlanVersionController(PlanVersions planVersions) {
        this.planVersions = planVersions;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<PlanVersionResponse> listPlanVersions(
            @RequestParam(name = "fiscalYear", required = false) Integer fiscalYear,
            @RequestParam(name = "status", required = false) PlanVersionStatus status) {
        return planVersions.list(fiscalYear, status).stream().map(PlanVersionResponse::of).toList();
    }

    /** With {@code baseVersionId}, a copy of that version (INV-P8). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public PlanVersionResponse createPlanVersion(
            @Valid @RequestBody PlanVersionRequest request, Authentication authentication) {
        return PlanVersionResponse.of(planVersions.create(request.toNewPlanVersion(), authentication.getName()));
    }

    @GetMapping("/{planVersionId}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public PlanVersionResponse getPlanVersion(@PathVariable long planVersionId) {
        return planVersions.findById(planVersionId)
                .map(PlanVersionResponse::of)
                .orElseThrow(() -> new NotFoundException("Plan version", planVersionId));
    }

    /** INV-P1: a confirmed version answers {@code 409 plan-version-not-draft}. */
    @DeleteMapping("/{planVersionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public void deletePlanVersion(@PathVariable long planVersionId, Authentication authentication) {
        planVersions.delete(planVersionId, authentication.getName());
    }

    @GetMapping("/{planVersionId}/lines")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<LineResponse> listPlanLines(
            @PathVariable long planVersionId,
            @RequestParam(name = "period", required = false) Period period,
            @RequestParam(name = "tradeCode", required = false) String tradeCode) {
        return planVersions.listLines(planVersionId, period, tradeCode).stream().map(LineResponse::of).toList();
    }

    /** All or nothing (INV-P2 to INV-P5); a confirmed version answers {@code 409} (INV-P1). */
    @PutMapping("/{planVersionId}/lines")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public void putPlanLines(
            @PathVariable long planVersionId, @Valid @RequestBody PlanLinesRequest request,
            Authentication authentication) {
        planVersions.putLines(planVersionId, request.lines().stream().map(LineRequest::toInput).toList(),
                authentication.getName());
    }

    /** INV-P6 and INV-P7. */
    @PostMapping("/{planVersionId}/confirm")
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.confirm')")
    public PlanVersionResponse confirmPlanVersion(@PathVariable long planVersionId, Authentication authentication) {
        return PlanVersionResponse.of(planVersions.confirm(planVersionId, authentication.getName()));
    }
}
