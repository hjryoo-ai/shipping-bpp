package com.example.bpp.platform;

import java.util.Map;

/**
 * The work of a job. Runs on its own virtual thread, outside the submitter's transaction, after the
 * job row is committed. Open your own transactions inside.
 *
 * <p>Return the job result (stored in {@code job.result} and shown as {@code Job.result}); return an
 * empty map for no result. Throwing any exception ends the job {@code FAILED} with the exception
 * message as {@code errorMessage}.
 */
@FunctionalInterface
public interface JobBody {

    Map<String, ?> run(JobContext context) throws Exception;
}
