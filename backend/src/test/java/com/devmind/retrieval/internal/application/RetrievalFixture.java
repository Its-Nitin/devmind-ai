package com.devmind.retrieval.internal.application;

import static com.devmind.support.GitFixture.tree;

import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.internal.application.IndexFixtures;
import com.devmind.project.ProjectId;
import com.devmind.support.GitFixture;
import com.devmind.support.TestProjects;
import java.nio.file.Path;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A small repository indexed at two commits, for retrieval tests. Commit {@code before} has owners and visits; commit
 * {@code after} adds billing, so anything about invoices exists only in {@code after} (revision isolation, DB-7).
 */
public final class RetrievalFixture implements AutoCloseable {

    static final String OWNER_SERVICE = """
            package com.acme;

            public class OwnerService {

                private final OwnerRepository repository;

                public OwnerService(OwnerRepository repository) {
                    this.repository = repository;
                }

                public Owner findOwnerById(int id) {
                    return repository.load(id);
                }

                public void deleteOwner(int ownerId) {
                    repository.remove(ownerId);
                }
            }
            """;

    static final String OWNER = """
            package com.acme;

            public class Owner {

                private final String lastName;

                public Owner(String lastName) {
                    this.lastName = lastName;
                }

                public String getLastName() {
                    return lastName;
                }
            }
            """;

    static final String OWNERS_SERVICES = """
            package com.acme;

            class OwnersServices {

                int countOwners() {
                    return 0;
                }
            }
            """;

    static final String VISIT_VALIDATOR = """
            package com.acme;

            import java.time.LocalDate;

            class VisitValidator {

                boolean isValid(LocalDate visitDate, LocalDate today) {
                    // a visit can't be booked in the past
                    return !visitDate.isBefore(today);
                }
            }
            """;

    static final String BILLING_SERVICE = """
            package com.acme;

            class BillingService {

                long computeInvoiceTotal(long amount, long tax) {
                    return amount + tax;
                }
            }
            """;

    static final String README = "# Pet clinic\n\nOwners have pets. Visits are validated before they are saved.\n";

    private final GitFixture repo;
    private final TestProjects.OwnedProject project;
    private final long projectId;
    private final String before;
    private final String after;

    private RetrievalFixture(GitFixture repo, TestProjects.OwnedProject project, String before, String after) {
        this.repo = repo;
        this.project = project;
        this.projectId = project.id();
        this.before = before;
        this.after = after;
    }

    /** Builds the repository under {@code temp} and indexes both commits into a new project of a new user. */
    public static RetrievalFixture index(ApplicationContext context, JdbcClient jdbc, Path temp) {
        return index(context, jdbc, temp, new TestProjects(jdbc).insertUser());
    }

    /** Like {@link #index(ApplicationContext, JdbcClient, Path)}, into a new project of {@code owner}. */
    public static RetrievalFixture index(ApplicationContext context, JdbcClient jdbc, Path temp, UserId owner) {
        Path work = temp.resolve("clinic");
        GitFixture repo = GitFixture.init(work);
        GitFixture.Tree files = tree().file("README.md", README)
                .file("src/main/java/com/acme/OwnerService.java", OWNER_SERVICE)
                .file("src/main/java/com/acme/Owner.java", OWNER)
                .file("src/main/java/com/acme/OwnersServices.java", OWNERS_SERVICES)
                .file("src/main/java/com/acme/VisitValidator.java", VISIT_VALIDATOR);
        String before = repo.commit("main", files).name();
        String after = repo.commit("main", files.file("src/main/java/com/acme/BillingService.java", BILLING_SERVICE))
                .name();
        TestProjects.OwnedProject project = new TestProjects(jdbc).insertProject(owner);
        IndexFixtures.index(context, project.id(), work, before);
        IndexFixtures.index(context, project.id(), work, after);
        return new RetrievalFixture(repo, project, before, after);
    }

    /** The internal project ID. */
    public long projectId() {
        return projectId;
    }

    /** The project's public ID, as the API takes it. */
    public ProjectId project() {
        return project.publicId();
    }

    /** The project's owner. */
    public UserId owner() {
        return project.owner();
    }

    /** The commit without billing. */
    public String before() {
        return before;
    }

    /** The commit with billing. */
    public String after() {
        return after;
    }

    /** The symbol key, or {@code path:start-end} for text, of each chunk, in order. */
    public static List<String> describe(JdbcClient jdbc, List<Long> chunkIds) {
        return chunkIds.stream()
                .map(id -> jdbc.sql("""
                                SELECT coalesce(s.symbol_key, c.start_line || '-' || c.end_line)
                                  FROM code_chunk c LEFT JOIN code_symbol s ON s.id = c.symbol_id
                                 WHERE c.id = ?""").param(id).query(String.class).single())
                .toList();
    }

    /** The IDs of every chunk in the revision. */
    public static List<Long> chunksOf(JdbcClient jdbc, IndexedRevision revision) {
        return jdbc.sql("""
                        SELECT c.id FROM code_chunk c
                         WHERE c.file_blob_id IN (SELECT file_blob_id FROM revision_file WHERE revision_id = ?)""")
                .param(revision.revisionId())
                .query((rs, row) -> rs.getLong(1))
                .list();
    }

    /** Resolves a commit of the fixture. */
    public IndexedRevision revision(IndexingApi indexing, String commit) {
        return indexing.readyRevision(projectId, commit);
    }

    @Override
    public void close() {
        repo.close();
    }
}
