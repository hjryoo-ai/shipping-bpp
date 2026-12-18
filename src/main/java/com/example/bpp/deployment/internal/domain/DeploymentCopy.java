package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.internal.persistence.DeploymentAssignmentRepository;
import com.example.bpp.planning.PlanVersionCopyParticipant;
import java.time.Clock;
import org.springframework.stereotype.Component;

/** Copies the deployment plan when a plan version is copied (INV-P8), in the copy's transaction. */
@Component
class DeploymentCopy implements PlanVersionCopyParticipant {

    private final DeploymentAssignmentRepository assignments;
    private final Clock clock;

    DeploymentCopy(DeploymentAssignmentRepository assignments, Clock clock) {
        this.assignments = assignments;
        this.clock = clock;
    }

    @Override
    public void copyVersion(long fromVersionId, long toVersionId, String actor) {
        assignments.copy(fromVersionId, toVersionId, actor, clock.instant());
    }
}
