package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.VoyageResultService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /voyages/{voyageId}/result} belongs to the performance module ({@code docs/04-api.md} section 3). */
@RestController
@RequestMapping("/api/v1/voyages")
class VoyageResultController {

    private final VoyageResultService results;

    VoyageResultController(VoyageResultService results) {
        this.results = results;
    }

    @GetMapping("/{voyageId}/result")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public VoyageResultResponse getVoyageResult(
            @PathVariable long voyageId, @RequestParam(name = "planVersionId") long planVersionId) {
        return VoyageResultResponse.of(results.result(voyageId, planVersionId));
    }
}
