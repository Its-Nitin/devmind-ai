package com.devmind.retrieval.internal.application;

import com.devmind.identity.UserId;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** The debug read behind {@code POST /api/projects/{projectId}/retrieve} (M3 step 4): ownership first (SEC-1). */
@Service
public class RetrievalDebugService {

    private final ProjectAccessPolicy accessPolicy;
    private final RetrievalApi retrieval;

    RetrievalDebugService(ProjectAccessPolicy accessPolicy, RetrievalApi retrieval) {
        this.accessPolicy = accessPolicy;
        this.retrieval = retrieval;
    }

    /**
     * Retrieves evidence for {@code question} in a revision of a project {@code user} owns.
     *
     * @param retrievers the retrievers to run; null for the configured ones
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if {@code user} doesn't own the
     *     project; checked before anything else (API-8)
     * @see RetrievalApi#retrieve for the revision and model failures
     */
    public RetrievalResult retrieve(
            UserId user, ProjectId project, String revision, String question, @Nullable Set<RetrieverName> retrievers) {
        long projectId = accessPolicy.requireOwner(user, project);
        RetrievalConfig config = retrieval.defaultConfig();
        return retrieval.retrieve(
                projectId, revision, question, retrievers == null ? config : config.withRetrievers(retrievers));
    }
}
