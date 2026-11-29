package com.devmind.evaluation.internal.application;

import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.job.JobApi;
import com.devmind.job.JobRef;
import com.devmind.job.JobStatus;
import com.devmind.job.JobView;
import com.devmind.project.ProjectId;
import com.devmind.shared.ConflictException;
import com.devmind.shared.NotFoundException;
import java.io.Serial;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Makes sure a commit is indexed under the current config before a run asks at it (M3 step 5): if it isn't, submits an
 * index job as the run's user and waits for it, within a timeout (ERR-6). Indexing reuses every stored blob, chunk
 * and vector, so this only costs what's missing.
 */
@Profile("eval")
@Component
class RevisionPreparation {

    /** Revision failures that a new index run fixes. Ambiguity isn't one: datasets name full SHAs. */
    private static final Set<String> INDEXABLE =
            Set.of("revision-not-found", "revision-not-ready", "revision-outdated");

    private static final Logger log = LoggerFactory.getLogger(RevisionPreparation.class);

    private final IndexingApi indexing;
    private final JobApi jobs;

    RevisionPreparation(IndexingApi indexing, JobApi jobs) {
        this.indexing = indexing;
        this.jobs = jobs;
    }

    /** Why a revision couldn't be prepared. */
    static final class RevisionUnavailableException extends IllegalStateException {

        @Serial
        private static final long serialVersionUID = 1L;

        RevisionUnavailableException(String message) {
            super(message);
        }
    }

    /**
     * Returns the commit's READY revision under the current config, indexing it first if needed.
     *
     * @param projectInternalId the project, already authorized for {@code user}
     * @throws RevisionUnavailableException if the index job fails or doesn't finish within {@code timeout}
     */
    IndexedRevision ready(
            UserId user,
            ProjectId project,
            long projectInternalId,
            String commitSha,
            Duration timeout,
            Duration pollInterval) {
        try {
            return indexing.readyRevision(projectInternalId, commitSha);
        } catch (NotFoundException | ConflictException ex) {
            if (!INDEXABLE.contains(ex.code())) {
                throw ex;
            }
            log.info("Commit {} isn't indexed under the current config ({}); indexing it", commitSha, ex.code());
        }
        JobRef job = indexing.submit(user, project, commitSha);
        awaitSuccess(user, job, timeout, pollInterval);
        return indexing.readyRevision(projectInternalId, commitSha);
    }

    private void awaitSuccess(UserId user, JobRef job, Duration timeout, Duration pollInterval) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            JobView view = jobs.get(user, job.id());
            if (view.status() == JobStatus.SUCCEEDED) {
                return;
            }
            if (view.status() == JobStatus.FAILED || view.status() == JobStatus.CANCELLED) {
                throw new RevisionUnavailableException(
                        "Index job " + job.id().value() + " ended " + view.status() + " (" + view.errorCode() + ")");
            }
            if (System.nanoTime() >= deadline) {
                throw new RevisionUnavailableException(
                        "Index job " + job.id().value() + " didn't finish within " + timeout);
            }
            try {
                Thread.sleep(pollInterval);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new RevisionUnavailableException(
                        "Interrupted while waiting for index job " + job.id().value());
            }
        }
    }
}
