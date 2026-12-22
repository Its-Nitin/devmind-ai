package com.devmind.impact.internal.application;

import static com.devmind.support.GitFixture.tree;

import com.devmind.indexing.internal.application.IndexFixtures;
import com.devmind.support.GitFixture;
import java.nio.file.Path;
import org.springframework.context.ApplicationContext;

/**
 * The impact fixture (M5 steps 5–9): a small repository with two commits, both indexed through the normal pipeline.
 * From base to head:
 * <ul>
 *   <li>{@code OwnerServiceImpl#find(int)}, a {@code @Transactional} implementation of an interface, changes its body;
 *   <li>{@code LegacyMapper#label(Owner)} is deleted while {@code OwnerReport#line} still calls it;
 *   <li>{@code LegacyMapper#shout(String)} is added, and no test reaches it;
 *   <li>{@code Clock} moves to {@code legacy/} unchanged;
 *   <li>a {@code .env} file, excluded at ingestion, appears.
 * </ul>
 */
final class ImpactFixture {

    private static final String SERVICE = """
            package com.acme;

            public interface OwnerService {

                Owner find(int id);
            }
            """;

    private static final String OWNER = """
            package com.acme;

            public class Owner {

                private String name;

                public String getName() {
                    return name;
                }
            }
            """;

    private static final String SERVICE_TESTS = """
            package com.acme;

            import org.junit.jupiter.api.Test;

            class OwnerServiceImplTests {

                private final OwnerService service = new OwnerServiceImpl();

                @Test
                void findsOwner() {
                    service.find(1);
                }
            }
            """;

    private static final String REPORT = """
            package com.acme;

            public class OwnerReport {

                public String line(Owner owner) {
                    return LegacyMapper.label(owner);
                }
            }
            """;

    private static final String REPORT_TEST = """
            package com.acme;

            import org.junit.jupiter.api.Test;

            class ReportTest {

                @Test
                void printsLine() {
                    new OwnerReport().line(new Owner());
                }
            }
            """;

    private static final String CLOCK = """
            package com.acme;

            public class Clock {

                public long now() {
                    return 0L;
                }
            }
            """;

    private ImpactFixture() {}

    /**
     * The fixture's repository and its two commits.
     *
     * @param repo close it after the test
     */
    record Indexed(GitFixture repo, String base, String head) {}

    /** Commits both revisions into a new repository at {@code work} and indexes them into project {@code projectId}. */
    static Indexed index(ApplicationContext context, Path work, long projectId) {
        GitFixture repo = GitFixture.init(work);
        String base = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/OwnerService.java", SERVICE)
                                .file("src/main/java/com/acme/OwnerServiceImpl.java", """
                                        package com.acme;

                                        import org.springframework.transaction.annotation.Transactional;

                                        public class OwnerServiceImpl implements OwnerService {

                                            @Override
                                            @Transactional
                                            public Owner find(int id) {
                                                return new Owner();
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/Owner.java", OWNER)
                                .file("src/main/java/com/acme/LegacyMapper.java", """
                                        package com.acme;

                                        public class LegacyMapper {

                                            public static String label(Owner owner) {
                                                return owner.getName();
                                            }

                                            public static String upper(String text) {
                                                return text.toUpperCase();
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/OwnerReport.java", REPORT)
                                .file("src/main/java/com/acme/Clock.java", CLOCK)
                                .file("src/test/java/com/acme/OwnerServiceImplTests.java", SERVICE_TESTS)
                                .file("src/test/java/com/acme/ReportTest.java", REPORT_TEST))
                .name();
        String head = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/OwnerService.java", SERVICE)
                                .file("src/main/java/com/acme/OwnerServiceImpl.java", """
                                        package com.acme;

                                        import org.springframework.transaction.annotation.Transactional;

                                        public class OwnerServiceImpl implements OwnerService {

                                            @Override
                                            @Transactional
                                            public Owner find(int id) {
                                                Owner owner = new Owner();
                                                return owner;
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/Owner.java", OWNER)
                                .file("src/main/java/com/acme/LegacyMapper.java", """
                                        package com.acme;

                                        public class LegacyMapper {

                                            public static String upper(String text) {
                                                return text.toUpperCase();
                                            }

                                            public static String shout(String text) {
                                                return upper(text) + "!";
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/OwnerReport.java", REPORT)
                                .file("src/main/java/com/acme/legacy/Clock.java", CLOCK)
                                .file(".env", "MODE=demo\n") // excluded at ingestion: can't be compared
                                .file("src/test/java/com/acme/OwnerServiceImplTests.java", SERVICE_TESTS)
                                .file("src/test/java/com/acme/ReportTest.java", REPORT_TEST))
                .name();
        IndexFixtures.index(context, projectId, work, base);
        IndexFixtures.index(context, projectId, work, head);
        return new Indexed(repo, base, head);
    }
}
