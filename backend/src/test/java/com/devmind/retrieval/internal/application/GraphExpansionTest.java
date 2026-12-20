package com.devmind.retrieval.internal.application;

import static com.devmind.retrieval.RetrieverName.SYMBOL;
import static com.devmind.support.GitFixture.tree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.internal.application.IndexFixtures;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalConfig.GraphExpansion;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.support.GitFixture;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * M5 step 4: graph expansion end to end on an indexed repository (Testcontainers): the direct callers and callees of a
 * seed method are packed right after it, labelled with how they relate, and nothing changes while expansion is off.
 */
@IntegrationTest
class GraphExpansionTest {

    private static final String QUESTION = "How does reassignVet work?";

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final RetrievalApi retrieval;

    private GitFixture repo;
    private long projectId;
    private String commit;

    @Autowired
    GraphExpansionTest(ApplicationContext context, JdbcClient jdbc, RetrievalApi retrieval) {
        this.context = context;
        this.jdbc = jdbc;
        this.retrieval = retrieval;
    }

    @BeforeEach
    void indexAChainOfCalls() {
        // VisitController#move -> VisitScheduler#reassignVet -> VetRoster#release
        Path work = temp.resolve("visits");
        repo = GitFixture.init(work);
        commit = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/VisitController.java", """
                                        package com.acme;

                                        class VisitController {

                                            private final VisitScheduler scheduler = new VisitScheduler();

                                            void move(int visit, int vet) {
                                                scheduler.reassignVet(visit, vet);
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/VisitScheduler.java", """
                                        package com.acme;

                                        class VisitScheduler {

                                            private final VetRoster roster = new VetRoster();

                                            void reassignVet(int visit, int vet) {
                                                roster.release(visit);
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/VetRoster.java", """
                                        package com.acme;

                                        class VetRoster {

                                            private int released;

                                            void release(int visit) {
                                                released = visit;
                                            }
                                        }
                                        """))
                .name();
        projectId = new TestProjects(jdbc).insertProject().id();
        IndexFixtures.index(context, projectId, work, commit);
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    @Test
    void packsTheCallersAndCalleesOfASeedMethodRightAfterIt() {
        // Given: only the symbol retriever, so the neighbors can't also come from the fused ranking
        RetrievalConfig expanded = retrieval
                .defaultConfig()
                .withRetrievers(Set.of(SYMBOL))
                .withGraphExpansion(new GraphExpansion(true, 5, 3));

        // When
        RetrievalResult result = retrieval.retrieve(projectId, commit, QUESTION, expanded);

        // Then: E1 is the seed, then its caller and its callee
        assertThat(result.evidence())
                .extracting(item -> Objects.requireNonNullElse(item.symbol(), ""), GraphExpansionTest::via)
                .startsWith(
                        tuple("com.acme.VisitScheduler#reassignVet(int,int)", ""),
                        tuple("com.acme.VisitController#move(int,int)", "CALLS E1"),
                        tuple("com.acme.VetRoster#release(int)", "CALLED_BY E1"));
    }

    @Test
    void addsNothingWhileExpansionIsOff() {
        RetrievalResult result = retrieval.retrieve(
                projectId,
                commit,
                QUESTION,
                retrieval.defaultConfig().withRetrievers(Set.of(SYMBOL)).withGraphExpansion(GraphExpansion.OFF));

        assertThat(result.evidence()).allSatisfy(item -> assertThat(item.via()).isNull());
    }

    private static String via(Evidence item) {
        return item.via() == null ? "" : item.via().label();
    }
}
