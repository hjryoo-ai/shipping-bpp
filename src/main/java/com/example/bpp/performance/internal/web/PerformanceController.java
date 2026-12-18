package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.PerformanceReportService;
import com.example.bpp.shared.Period;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/performance")
class PerformanceController {

    private final PerformanceReportService reports;

    PerformanceController(PerformanceReportService reports) {
        this.reports = reports;
    }

    /** Ordered by month, trade code and account sort order; an unknown trade code gives an empty array. */
    @GetMapping("/variance")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<VarianceRowResponse> getVariance(
            @RequestParam(name = "planVersionId") long planVersionId,
            @RequestParam(name = "from") Period from,
            @RequestParam(name = "to") Period to,
            @RequestParam(name = "tradeCode", required = false) String tradeCode) {
        return reports.variance(planVersionId, from, to, tradeCode).stream().map(VarianceRowResponse::of).toList();
    }

    /** Without {@code tradeCode}, all trades combined (INV-K2). Ordered by month and KPI. */
    @GetMapping("/kpis")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<KpiRowResponse> getKpis(
            @RequestParam(name = "planVersionId") long planVersionId,
            @RequestParam(name = "from") Period from,
            @RequestParam(name = "to") Period to,
            @RequestParam(name = "tradeCode", required = false) String tradeCode) {
        return reports.kpis(planVersionId, from, to, tradeCode).stream().map(KpiRowResponse::of).toList();
    }
}
