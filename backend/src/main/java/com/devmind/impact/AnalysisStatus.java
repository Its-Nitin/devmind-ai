package com.devmind.impact;

/** Lifecycle of an analysis. Matches the {@code analysis_run.status} CHECK constraint (DB-3). */
public enum AnalysisStatus {
    /** Waiting for its job to run. */
    QUEUED,
    /** Its job is computing the report. */
    RUNNING,
    /** The report is stored. Terminal. */
    SUCCEEDED,
    /** The analysis failed; submitting the same pair again starts a new one. Terminal. */
    FAILED
}
