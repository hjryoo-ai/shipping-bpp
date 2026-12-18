package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.FeedCursorRepository;
import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository;
import com.example.bpp.platform.AuditLog;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.UserVisibleMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends a load batch after its Spring Batch job: the final status, the cursor of an applied batch
 * (INV-L6) and the audit entry, in one transaction.
 */
@Component
class LoadBatchCompletion {

    static final String AUDIT_ACTION = "LOAD_BATCH_FINISHED";
    static final String AUDIT_ENTITY = "load_batch";

    private final LoadBatchRepository batches;
    private final StagedRecordRepository staged;
    private final FeedCursorRepository cursors;
    private final AuditLog auditLog;
    private final Clock clock;

    LoadBatchCompletion(LoadBatchRepository batches, StagedRecordRepository staged, FeedCursorRepository cursors,
            AuditLog auditLog, Clock clock) {
        this.batches = batches;
        this.staged = staged;
        this.cursors = cursors;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    /**
     * @param execution the finished job, or {@code null} when it could not be started
     * @param failure why the job could not be started, or {@code null}
     */
    @Transactional
    BatchResult complete(JobContext job, BatchRun run, JobExecution execution, Throwable failure) {
        long id = run.loadBatchId();
        LoadBatchView batch = batches.find(id).orElseThrow(() -> new IllegalStateException("Load batch " + id + " is gone"));
        if (batch.status().isFinished()) {
            return new BatchResult(batch, batch.status() == LoadStatus.APPLIED ? null : "already " + batch.status());
        }

        LoadStatus status;
        String reason;
        StepExecution reconcile = step(execution, LoadJobFactory.RECONCILE_STEP);
        if (reconcile != null && LoadJobFactory.RECON_FAILED.equals(reconcile.getExitStatus().getExitCode())) {
            status = LoadStatus.RECON_FAILED;
            reason = reconcile.getExitStatus().getExitDescription();
        } else if (batch.status() == LoadStatus.STAGED && execution != null
                && execution.getStatus() == BatchStatus.COMPLETED) {
            int remaining = staged.countReceived(id);
            status = remaining == 0 ? LoadStatus.APPLIED : LoadStatus.FAILED;
            reason = remaining == 0 ? null : remaining + " record(s) could not be applied";
        } else {
            status = LoadStatus.FAILED;
            reason = failureMessage(execution, failure);
        }

        Instant now = clock.instant();
        batches.finish(id, status, now);
        if (status == LoadStatus.APPLIED && run.page().nextCursor() != null) {
            cursors.save(run.source(), run.feed(), run.page().nextCursor(), now);
        }
        LoadBatchView finished = batches.find(id).orElseThrow();
        auditLog.record(job.requestedBy(), AUDIT_ACTION, AUDIT_ENTITY, String.valueOf(id), auditDetail(finished));
        return new BatchResult(finished, reason);
    }

    private static Map<String, Object> auditDetail(LoadBatchView batch) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("source", batch.source().name());
        detail.put("feed", batch.feed().name());
        detail.put("status", batch.status().name());
        detail.put("jobId", batch.jobId() == null ? null : batch.jobId().toString());
        detail.put("receivedCount", batch.receivedCount());
        detail.put("appliedCount", batch.appliedCount());
        detail.put("skippedCount", batch.skippedCount());
        detail.put("rejectedCount", batch.rejectedCount());
        return detail;
    }

    private static StepExecution step(JobExecution execution, String name) {
        if (execution == null) {
            return null;
        }
        return execution.getStepExecutions().stream()
                .filter(step -> name.equals(step.getStepName()))
                .findFirst()
                .orElse(null);
    }

    private static String failureMessage(JobExecution execution, Throwable failure) {
        Throwable cause = failure;
        if (cause == null && execution != null && !execution.getAllFailureExceptions().isEmpty()) {
            cause = execution.getAllFailureExceptions().getFirst();
        }
        if (cause == null) {
            return execution == null ? "the job did not run" : "the job ended " + execution.getStatus();
        }
        // The reason ends up in the job's errorMessage. The cause itself is logged with its stack trace by
        // Spring Batch (a failed step) or by LoadRunner (a job that could not start).
        return UserVisibleMessage.describe(cause);
    }
}
