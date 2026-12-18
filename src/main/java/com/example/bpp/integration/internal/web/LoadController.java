package com.example.bpp.integration.internal.web;

import com.example.bpp.integration.internal.domain.LoadQueries;
import com.example.bpp.integration.internal.domain.LoadService;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceSystem;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/integration/loads")
class LoadController {

    private final LoadService loads;
    private final LoadQueries queries;

    LoadController(LoadService loads, LoadQueries queries) {
        this.loads = loads;
        this.queries = queries;
    }

    /** Newest first. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public LoadBatchPageResponse listLoads(
            @RequestParam(name = "source", required = false) SourceSystem source,
            @RequestParam(name = "status", required = false) LoadStatus status,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        return LoadBatchPageResponse.of(queries.list(source, status, page, size));
    }

    /** {@code 202} with the job; {@code 409 load-in-progress} while the same source and feed load (INV-L2). */
    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.integration')")
    public ResponseEntity<JobView> startLoad(@Valid @RequestBody StartLoadRequest request, Authentication authentication) {
        return JobService.accepted(loads.start(request.source(), request.feed(), authentication.getName()));
    }

    @GetMapping("/{loadBatchId}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public LoadBatchDetailResponse getLoad(@PathVariable long loadBatchId) {
        return queries.find(loadBatchId)
                .map(batch -> LoadBatchDetailResponse.of(batch, queries.rejected(loadBatchId)))
                .orElseThrow(() -> new NotFoundException("Load batch", loadBatchId));
    }
}
