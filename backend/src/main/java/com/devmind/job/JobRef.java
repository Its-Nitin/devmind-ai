package com.devmind.job;

import java.util.Objects;

/**
 * The result of a submit: the job now responsible for the work.
 *
 * @param id the new job, or the existing live job with the same idempotency key
 * @param status its status at submit time; anything but {@link JobStatus#QUEUED} means an existing job was returned
 * @param internalId the internal {@code job.id}, for server-side references only, such as a foreign key from another
 *     module's table (owner decision 2026-12-22); never sent to clients (API-5)
 */
public record JobRef(JobId id, JobStatus status, long internalId) {

    /** @throws NullPointerException if any component is null */
    public JobRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
    }
}
