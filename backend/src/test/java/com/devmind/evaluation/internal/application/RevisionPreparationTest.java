package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.ai.EmbeddingModelRef;
import com.devmind.evaluation.internal.application.RevisionPreparation.RevisionUnavailableException;
import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.job.JobApi;
import com.devmind.job.JobId;
import com.devmind.job.JobProgress;
import com.devmind.job.JobRef;
import com.devmind.job.JobStatus;
import com.devmind.job.JobType;
import com.devmind.job.JobView;
import com.devmind.project.ProjectId;
import com.devmind.shared.ConflictException;
import com.devmind.shared.NotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Indexing a commit a run needs, with fake indexing and job APIs (no worker, no database). */
class RevisionPreparationTest {

    private static final String SHA = "5180cc9bd0163393c4e628bedc1bc4c27cfaab1b";
    private static final UserId USER = new UserId(UUID.randomUUID());
    private static final ProjectId PROJECT = new ProjectId(UUID.randomUUID());
    private static final IndexedRevision READY =
            new IndexedRevision(7, SHA, "a".repeat(64), 3, new EmbeddingModelRef("fake", "m", 1024, "d"));
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration POLL = Duration.ofMillis(1);

    @Test
    void usesAnIndexedRevisionWithoutSubmittingAnything() {
        // Given
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(READY);

        // When
        IndexedRevision revision =
                new RevisionPreparation(indexing, new FakeJobs()).ready(USER, PROJECT, 1, SHA, TIMEOUT, POLL);

        // Then
        assertThat(revision).isEqualTo(READY);
        assertThat(indexing.submitted).isZero();
    }

    @Test
    void indexesAnOutdatedRevisionAndWaitsForTheJob() {
        // Given
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(new ConflictException("revision-outdated", "old"));
        indexing.answers.add(READY);
        FakeJobs jobs = new FakeJobs(JobStatus.QUEUED, JobStatus.RUNNING, JobStatus.SUCCEEDED);

        // When
        IndexedRevision revision = new RevisionPreparation(indexing, jobs).ready(USER, PROJECT, 1, SHA, TIMEOUT, POLL);

        // Then
        assertThat(revision).isEqualTo(READY);
        assertThat(indexing.submitted).isEqualTo(1);
        assertThat(jobs.polls).isEqualTo(3);
    }

    @Test
    void indexesACommitThatWasNeverIndexed() {
        // Given
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(new NotFoundException("revision-not-found", "none"));
        indexing.answers.add(READY);

        // When
        IndexedRevision revision = new RevisionPreparation(indexing, new FakeJobs(JobStatus.SUCCEEDED))
                .ready(USER, PROJECT, 1, SHA, TIMEOUT, POLL);

        // Then
        assertThat(revision).isEqualTo(READY);
    }

    @Test
    void failsWhenTheIndexJobFails() {
        // Given
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(new ConflictException("revision-not-ready", "indexing"));

        // When / Then
        assertThatThrownBy(() -> new RevisionPreparation(indexing, new FakeJobs(JobStatus.RUNNING, JobStatus.FAILED))
                        .ready(USER, PROJECT, 1, SHA, TIMEOUT, POLL))
                .isInstanceOf(RevisionUnavailableException.class)
                .hasMessageContaining("FAILED");
    }

    @Test
    void stopsWaitingAtTheTimeout() {
        // Given: a job that never finishes
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(new NotFoundException("revision-not-found", "none"));
        FakeJobs jobs = new FakeJobs();

        // When / Then
        assertThatThrownBy(() -> new RevisionPreparation(indexing, jobs)
                        .ready(USER, PROJECT, 1, SHA, Duration.ofMillis(50), POLL))
                .isInstanceOf(RevisionUnavailableException.class)
                .hasMessageContaining("didn't finish");
    }

    @Test
    void doesNotIndexForAnAmbiguousPrefix() {
        // Given
        FakeIndexing indexing = new FakeIndexing();
        indexing.answers.add(new ConflictException("revision-ambiguous", "two"));

        // When / Then
        assertThatThrownBy(() -> new RevisionPreparation(indexing, new FakeJobs())
                        .ready(USER, PROJECT, 1, "5180cc9", TIMEOUT, POLL))
                .isInstanceOf(ConflictException.class);
        assertThat(indexing.submitted).isZero();
    }

    /** Answers {@code readyRevision} from a queue: a revision, or an exception to throw. */
    private static final class FakeIndexing implements IndexingApi {

        final Deque<Object> answers = new ArrayDeque<>();
        int submitted;

        @Override
        public IndexedRevision readyRevision(long projectId, String commitSha) {
            Object answer = answers.remove();
            if (answer instanceof RuntimeException ex) {
                throw ex;
            }
            return (IndexedRevision) answer;
        }

        @Override
        public String searchTerms(String text) {
            return "";
        }

        @Override
        public List<String> missingPaths(long revisionId, Collection<String> paths) {
            return List.of();
        }

        @Override
        public JobRef submit(UserId user, ProjectId projectId, String ref) {
            submitted++;
            return new JobRef(new JobId(UUID.randomUUID()), JobStatus.QUEUED, 1L);
        }
    }

    /** Reports the given statuses in turn, then the last one forever; RUNNING forever without any. */
    private static final class FakeJobs implements JobApi {

        private final Deque<JobStatus> statuses;
        int polls;

        FakeJobs(JobStatus... statuses) {
            this.statuses = new ArrayDeque<>(List.of(statuses));
        }

        @Override
        public JobRef submit(long projectId, JobType type, String idempotencyKey, Map<String, Object> payload) {
            throw new AssertionError("not used");
        }

        @Override
        public JobView get(UserId user, JobId id) {
            polls++;
            JobStatus status =
                    statuses.size() > 1 ? statuses.remove() : statuses.isEmpty() ? JobStatus.RUNNING : statuses.peek();
            return new JobView(id, JobType.INDEX, status, JobProgress.NONE, 1, null, Instant.EPOCH, Instant.EPOCH);
        }
    }
}
