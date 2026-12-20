package com.devmind.indexing.internal.application;

import static com.devmind.support.GitFixture.tree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.RevisionSnapshotApi.RevisionFile;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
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

/** M5 step 5: whole-revision reads for impact analysis, on an indexed repository (Testcontainers, DB-6, DB-7). */
@IntegrationTest
class RevisionSnapshotTest {

    private static final String COPY = """
            package com.acme;

            class Copy {
            }
            """;

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final IndexingApi indexing;
    private final RevisionSnapshotApi snapshots;

    private GitFixture repo;
    private long revisionId;

    @Autowired
    RevisionSnapshotTest(
            ApplicationContext context, JdbcClient jdbc, IndexingApi indexing, RevisionSnapshotApi snapshots) {
        this.context = context;
        this.jdbc = jdbc;
        this.indexing = indexing;
        this.snapshots = snapshots;
    }

    @BeforeEach
    void indexARepository() {
        Path work = temp.resolve("snapshot");
        repo = GitFixture.init(work);
        String commit = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/Vet.java", """
                                        package com.acme;

                                        import java.util.List;

                                        public class Vet {

                                            @Deprecated
                                            public List<String> names() {
                                                return List.of(missing());
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/a/Copy.java", COPY)
                                .file("src/main/java/com/acme/b/Copy.java", COPY)
                                .file(".env", "MODE=demo\n"))
                .name();
        long projectId = new TestProjects(jdbc).insertProject().id();
        IndexFixtures.index(context, projectId, work, commit);
        revisionId = indexing.readyRevision(projectId, commit).revisionId();
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    @Test
    void listsFilesByPathWithTheirBlobs() {
        // When
        List<RevisionFile> files = snapshots.files(revisionId);

        // Then: identical files share a blob; the excluded file isn't listed
        assertThat(files)
                .extracting(RevisionFile::path)
                .containsExactly(
                        "src/main/java/com/acme/Vet.java",
                        "src/main/java/com/acme/a/Copy.java",
                        "src/main/java/com/acme/b/Copy.java");
        assertThat(files.get(1).blobId()).isEqualTo(files.get(2).blobId());
        assertThat(snapshots.content(revisionId, "src/main/java/com/acme/a/Copy.java"))
                .contains(COPY);
        assertThat(snapshots.content(revisionId, "missing.java")).isEmpty();
    }

    @Test
    void listsEachSymbolOnceAtTheFirstPathOfItsBlob() {
        // When
        List<RevisionSymbol> symbols = snapshots.symbols(revisionId);

        // Then
        assertThat(symbols)
                .extracting(RevisionSymbol::path, RevisionSymbol::symbolKey, RevisionSymbol::kind)
                .containsExactly(
                        tuple("src/main/java/com/acme/Vet.java", "com.acme.Vet", SymbolKind.CLASS),
                        tuple("src/main/java/com/acme/Vet.java", "com.acme.Vet#names()", SymbolKind.METHOD),
                        tuple("src/main/java/com/acme/a/Copy.java", "com.acme.Copy", SymbolKind.CLASS));
        RevisionSymbol names = symbols.get(1);
        assertThat(names.parentId()).isEqualTo(symbols.getFirst().id());
        assertThat(symbols.getFirst().parentId()).isNull();
        assertThat(names.modifiers()).containsExactly("public");
        assertThat(names.annotations()).containsExactly("@Deprecated");
        assertThat(names.test()).isFalse();
        assertThat(names.startLine()).isEqualTo(7);
    }

    @Test
    void listsEdgesWithoutATargetAndTheExclusions() {
        // When / Then: a library call (told apart by its receiver, as its argument doesn't resolve) and a missing one
        assertThat(snapshots.unresolvedEdges(revisionId))
                .filteredOn(edge -> edge.relation() == EdgeRelation.CALLS)
                .extracting(RevisionSnapshotApi.UnresolvedEdge::targetRef)
                .containsExactly("List.of/1", "missing/0");
        assertThat(snapshots.exclusions(revisionId)).containsEntry("secretFile", 1);
        assertThat(snapshots.exclusions(-1)).isEmpty();
    }
}
