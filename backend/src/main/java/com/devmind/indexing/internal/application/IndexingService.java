package com.devmind.indexing.internal.application;

import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.internal.domain.IdentifierSplitter;
import com.devmind.indexing.internal.domain.RevisionReadException.RevisionAmbiguous;
import com.devmind.indexing.internal.domain.RevisionReadException.RevisionNotFound;
import com.devmind.indexing.internal.domain.RevisionReadException.RevisionNotReady;
import com.devmind.indexing.internal.domain.RevisionReadException.RevisionOutdated;
import com.devmind.indexing.internal.persistence.IndexingRows.RevisionStatus;
import com.devmind.indexing.internal.persistence.RevisionQueries;
import com.devmind.indexing.internal.persistence.RevisionReadRows.RevisionRow;
import com.devmind.job.JobRef;
import com.devmind.project.ProjectId;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * {@link IndexingApi} for other modules (M3). No transactions here: resolving the active embedding model may call the
 * model server (SPRING-2), and each query below is a single statement.
 */
@Service
class IndexingService implements IndexingApi {

    private final RevisionQueries queries;
    private final IndexToolchain toolchain;
    private final IndexJobService jobs;

    IndexingService(RevisionQueries queries, IndexToolchain toolchain, IndexJobService jobs) {
        this.queries = queries;
        this.toolchain = toolchain;
        this.jobs = jobs;
    }

    @Override
    public IndexedRevision readyRevision(long projectId, String commitSha) {
        ActiveEmbeddingModel.Model model = toolchain.embedding().model();
        String configHash = toolchain.configHash(model);
        List<RevisionRow> matches = queries.matchRevisions(projectId, commitSha);
        if (matches.isEmpty()) {
            throw new RevisionNotFound();
        }
        if (matches.stream().map(RevisionRow::commitSha).distinct().count() > 1) {
            throw new RevisionAmbiguous();
        }
        List<RevisionRow> ready = matches.stream()
                .filter(revision -> revision.status() == RevisionStatus.READY)
                .toList();
        if (ready.isEmpty()) {
            throw new RevisionNotReady();
        }
        RevisionRow current = ready.stream()
                .filter(revision -> revision.indexConfigHash().equals(configHash))
                .findFirst()
                .orElseThrow(RevisionOutdated::new);
        return new IndexedRevision(current.id(), current.commitSha(), configHash, model.id(), model.ref());
    }

    @Override
    public String searchTerms(String text) {
        return IdentifierSplitter.terms(text);
    }

    @Override
    public List<String> missingPaths(long revisionId, Collection<String> paths) {
        Set<String> existing = queries.existingPaths(revisionId, paths);
        return paths.stream().filter(path -> !existing.contains(path)).toList();
    }

    @Override
    public JobRef submit(UserId user, ProjectId projectId, String ref) {
        return jobs.submit(user, projectId, ref);
    }
}
