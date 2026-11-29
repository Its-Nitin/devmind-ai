package com.devmind.indexing.internal.application;

import static com.devmind.support.GitFixture.tree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.shared.ConflictException;
import com.devmind.shared.NotFoundException;
import com.devmind.support.FakeEmbedding;
import com.devmind.support.GitFixture;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@link IndexingApi} for other modules (M3): which revision a read uses, search terms and path checks. */
@IntegrationTest
class IndexingServiceTest {

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final IndexingApi indexing;

    private GitFixture repo;
    private String commit;
    private long projectId;

    @Autowired
    IndexingServiceTest(ApplicationContext context, JdbcClient jdbc, IndexingApi indexing) {
        this.context = context;
        this.jdbc = jdbc;
        this.indexing = indexing;
    }

    @BeforeEach
    void indexACommit() {
        repo = GitFixture.init(temp.resolve("app"));
        commit = repo.commit("main", tree().file("README.md", "# App\n").file("docs/a.md", "a\n"))
                .name();
        projectId = new TestProjects(jdbc).insertProject().id();
        IndexFixtures.index(context, projectId, temp.resolve("app"), commit);
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    @Test
    void resolvesTheReadyRevisionOfTheActiveEmbeddingModel() {
        // When
        IndexedRevision revision = indexing.readyRevision(projectId, commit.substring(0, 7));

        // Then
        assertThat(revision.commitSha()).isEqualTo(commit);
        assertThat(revision.embeddingModel()).isEqualTo(FakeEmbedding.MODEL);
        assertThat(revision.revisionId()).isEqualTo(revisionIdWithHash(revision.indexConfigHash()));
        assertThat(revision.embeddingModelId())
                .isEqualTo(jdbc.sql("SELECT id FROM embedding_model WHERE model_digest = ?")
                        .param(FakeEmbedding.MODEL.digest())
                        .query(Long.class)
                        .single());
    }

    @Test
    void refusesACommitReadyOnlyUnderAnotherConfig() {
        // Given: a commit READY under some older index config only
        String older = "a".repeat(40);
        insertRevision(older, "b".repeat(64), "READY");

        // When / Then
        assertThatThrownBy(() -> indexing.readyRevision(projectId, older))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "revision-outdated");
    }

    @Test
    void refusesACommitThatIsNotReady() {
        // Given
        String indexing = "c".repeat(40);
        insertRevision(indexing, "d".repeat(64), "INDEXING");

        // When / Then
        assertThatThrownBy(() -> this.indexing.readyRevision(projectId, indexing))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-ready");
    }

    @Test
    void refusesAnAmbiguousPrefixAndAnUnknownCommit() {
        // Given
        insertRevision("e".repeat(39) + "1", "0".repeat(64), "READY");
        insertRevision("e".repeat(39) + "2", "0".repeat(64), "READY");

        // When / Then
        assertThatThrownBy(() -> indexing.readyRevision(projectId, "e".repeat(10)))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "revision-ambiguous");
        assertThatThrownBy(() -> indexing.readyRevision(projectId, "9".repeat(40)))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-found");
    }

    @Test
    void doesNotReadAnotherProjectsRevision() {
        // Given
        long other = new TestProjects(jdbc).insertProject().id();

        // When / Then
        assertThatThrownBy(() -> indexing.readyRevision(other, commit))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-found");
    }

    @Test
    void listsThePathsTheRevisionLacksInTheOrderGiven() {
        // Given
        IndexedRevision revision = indexing.readyRevision(projectId, commit);

        // When / Then
        assertThat(indexing.missingPaths(revision.revisionId(), List.of("nope.md", "README.md", "docs/a.md", "x")))
                .containsExactly("nope.md", "x");
        assertThat(indexing.missingPaths(revision.revisionId(), List.of())).isEmpty();
    }

    @Test
    void splitsIdentifiersAsIndexingDoes() {
        assertThat(indexing.searchTerms("ownerService.findById(id)")).isEqualTo("owner service find by id");
        assertThat(indexing.searchTerms("plain words")).isEmpty();
    }

    private long revisionIdWithHash(String hash) {
        return jdbc.sql("SELECT id FROM repository_revision WHERE project_id = ? AND commit_sha = ? "
                        + "AND index_config_hash = ?")
                .params(projectId, commit, hash)
                .query(Long.class)
                .single();
    }

    private void insertRevision(String sha, String hash, String status) {
        jdbc.sql("""
                        INSERT INTO repository_revision (project_id, commit_sha, index_config_hash, status, created_at,
                                                         ready_at)
                        VALUES (?, ?, ?, ?, now(), CASE WHEN ? = 'READY' THEN now() END)
                        """).params(projectId, sha, hash, status, status).update();
    }
}
