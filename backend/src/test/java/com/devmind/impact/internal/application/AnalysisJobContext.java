package com.devmind.impact.internal.application;

import com.devmind.job.JobContext;
import com.devmind.job.JobId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A {@link JobContext} for running {@link AnalysisJobHandler} directly, as the worker would (tests don't poll). Records
 * progress, and can lose its lease at the {@code n}th heartbeat.
 */
final class AnalysisJobContext implements JobContext {

    private final JobId jobId;
    private final long internalJobId;
    private final long projectId;
    private final Map<String, Object> payload;
    private final int loseLeaseAtHeartbeat;
    private final List<String> phases = new ArrayList<>();
    private int heartbeats;

    AnalysisJobContext(
            JobId jobId, long internalJobId, long projectId, Map<String, Object> payload, int loseLeaseAtHeartbeat) {
        this.jobId = jobId;
        this.internalJobId = internalJobId;
        this.projectId = projectId;
        this.payload = Map.copyOf(payload);
        this.loseLeaseAtHeartbeat = loseLeaseAtHeartbeat;
    }

    /** The progress reports as {@code phase done/total}, in order. */
    List<String> progress() {
        return List.copyOf(phases);
    }

    @Override
    public JobId jobId() {
        return jobId;
    }

    @Override
    public long internalJobId() {
        return internalJobId;
    }

    @Override
    public long projectId() {
        return projectId;
    }

    @Override
    public int attempt() {
        return 1;
    }

    @Override
    public Map<String, Object> payload() {
        return payload;
    }

    @Override
    public void progress(String phase, long done, long total) {
        phases.add(phase + " " + done + "/" + total);
    }

    @Override
    public boolean heartbeat() {
        heartbeats++;
        return heartbeats != loseLeaseAtHeartbeat;
    }
}
