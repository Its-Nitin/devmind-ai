package com.devmind.impact;

import com.devmind.job.JobId;
import java.util.Objects;

/**
 * The result of starting an analysis: the analysis now responsible for the pair.
 *
 * @param id the new analysis, or the existing one whose job is still live or done for the same pair and config
 * @param jobId the job computing it; poll it for progress
 * @param status its status at submit time; anything but {@link AnalysisStatus#QUEUED} means an existing one
 */
public record AnalysisRef(AnalysisId id, JobId jobId, AnalysisStatus status) {

    /** @throws NullPointerException if any component is null */
    public AnalysisRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(status, "status");
    }
}
