package com.devmind.indexing;

import com.devmind.identity.UserId;
import com.devmind.job.JobRef;
import com.devmind.project.ProjectId;
import java.util.Collection;
import java.util.List;

/** What other modules may ask of the index: revisions to read, the search-text rules, and new index runs. */
public interface IndexingApi {

    /**
     * Returns the READY revision of a commit that was indexed under the current index config, i.e. with the active
     * embedding model. Doesn't check access: the caller has already authorized the project with {@code
     * ProjectAccessPolicy} (SEC-1) and passes the internal ID it got back.
     *
     * @param projectId internal project ID, as returned by {@code ProjectAccessPolicy.requireOwner}
     * @param commitSha a full commit SHA, or a prefix of at least 7 characters that's unambiguous in the project
     * @throws com.devmind.shared.NotFoundException ({@code revision-not-found}) if no revision matches
     * @throws com.devmind.shared.ConflictException ({@code revision-ambiguous}) if the prefix matches several commits,
     *     ({@code revision-not-ready}) if none of the commit's revisions is READY, or ({@code revision-outdated}) if
     *     the READY ones were indexed under another config, such as another embedding model
     * @throws com.devmind.ai.EmbeddingUnavailableException if the model server can't tell which model it serves
     */
    IndexedRevision readyRevision(long projectId, String commitSha);

    /**
     * Returns the split identifiers that indexing adds to a chunk's search text, for {@code text}: {@code
     * ownerService.findById(id)} gives {@code owner service find by id}. Queries apply the same splitting, so a query
     * and a chunk agree on the words (architecture §7.2).
     *
     * @return the words, space-separated; empty if no identifier in {@code text} splits into several
     */
    String searchTerms(String text);

    /**
     * Returns which of {@code paths} the revision has no file at, in the order given.
     *
     * @param revisionId internal revision ID, from {@link #readyRevision}
     */
    List<String> missingPaths(long revisionId, Collection<String> paths);

    /**
     * Queues indexing of {@code ref} for a project {@code user} owns, or returns the job already queued, running or
     * done for the same commit under the same index config.
     *
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if {@code user} doesn't own the project
     * @throws com.devmind.shared.UnprocessableException if the ref or source is rejected
     * @throws com.devmind.shared.UnavailableException if the source or the embedding model can't be reached now
     */
    JobRef submit(UserId user, ProjectId projectId, String ref);
}
