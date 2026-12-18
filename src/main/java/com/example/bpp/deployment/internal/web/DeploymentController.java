package com.example.bpp.deployment.internal.web;

import com.example.bpp.deployment.internal.domain.DeploymentService;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.Period;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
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
@RequestMapping("/api/v1/plan-versions/{planVersionId}/deployment")
class DeploymentController {

    private final DeploymentService deployment;

    DeploymentController(DeploymentService deployment) {
        this.deployment = deployment;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<DeploymentAssignmentResponse> getDeployment(@PathVariable long planVersionId,
            @RequestParam(name = "period", required = false) Period period) {
        return deployment.list(planVersionId, period).stream().map(DeploymentAssignmentResponse::of).toList();
    }

    /** Replaces the listed months and rewrites their CAP_CEU (INV-D3); INV-D1, INV-D2. */
    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public void putDeployment(@PathVariable long planVersionId, @Valid @RequestBody PutDeploymentRequest request,
            Authentication authentication) {
        deployment.replace(planVersionId,
                request.assignments().stream().map(DeploymentAssignmentRequest::toInput).toList(),
                authentication.getName());
    }

    /** {@code 202} with the {@code OPTIMIZE_DEPLOYMENT} job. */
    @PostMapping("/optimize")
    @PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")
    public ResponseEntity<JobView> optimizeDeployment(@PathVariable long planVersionId,
            @Valid @RequestBody OptimizeDeploymentRequest request, Authentication authentication) {
        return JobService.accepted(
                deployment.startOptimization(planVersionId, request.periods(), authentication.getName()));
    }
}
