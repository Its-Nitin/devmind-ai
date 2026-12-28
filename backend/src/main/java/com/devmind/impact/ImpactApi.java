package com.devmind.impact;

/**
 * Change-impact analyses between two indexed revisions of a project (M5, architecture §9).
 *
 * <p>Doesn't check access: the caller has already authorized the project with {@code ProjectAccessPolicy} (SEC-1)
 * and passes the internal ID it got back.
 */
public interface ImpactApi {

    /**
     * Queues an analysis of {@code baseRef…headRef}, or returns the one already queued, running or done for the same
     * pair of revisions under the same analysis config. Both revisions must be READY; this never starts indexing.
     *
     * @param projectId internal project ID, as returned by {@code ProjectAccessPolicy.requireOwner}
     * @param baseRef a commit SHA, or a prefix of at least 7 characters
     * @param headRef the same, for the head revision
     * @throws com.devmind.shared.NotFoundException ({@code revision-not-found}) for a ref the project doesn't have
     * @throws com.devmind.shared.ConflictException ({@code revision-not-ready}, {@code revision-ambiguous}, {@code
     *     revision-outdated}) if a revision can't be analyzed as it is
     */
    AnalysisRef startAnalysis(long projectId, String baseRef, String headRef);

    /**
     * Returns the status of an analysis of the project.
     *
     * @throws com.devmind.shared.NotFoundException ({@code analysis-not-found}) if the project has no such analysis
     */
    AnalysisStatus status(long projectId, AnalysisId id);

    /**
     * Returns an analysis of the project with its report and findings; the lists are empty until it has SUCCEEDED.
     *
     * @throws com.devmind.shared.NotFoundException ({@code analysis-not-found}) if the project has no such analysis
     */
    AnalysisReportView report(long projectId, AnalysisId id);
}
