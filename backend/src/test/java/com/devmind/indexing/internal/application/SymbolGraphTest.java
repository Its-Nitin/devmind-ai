package com.devmind.indexing.internal.application;

import static com.devmind.indexing.EdgeProvenance.HEURISTIC;
import static com.devmind.indexing.EdgeProvenance.LLM_INFERRED;
import static com.devmind.indexing.EdgeProvenance.STATIC_NAME_MATCH;
import static com.devmind.indexing.EdgeProvenance.STATIC_RESOLVED;
import static com.devmind.indexing.EdgeRelation.CALLS;
import static com.devmind.indexing.EdgeRelation.OVERRIDES;
import static com.devmind.indexing.EdgeRelation.REFERENCES;
import static com.devmind.indexing.GraphDirection.IN;
import static com.devmind.indexing.GraphDirection.OUT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.GraphDirection;
import com.devmind.indexing.SymbolGraphApi.GraphHop;
import com.devmind.indexing.SymbolGraphApi.GraphNode;
import com.devmind.indexing.SymbolGraphApi.GraphTraversal;
import com.devmind.indexing.internal.application.SymbolGraph.Neighborhood;
import com.devmind.indexing.internal.domain.Traversal;
import com.devmind.indexing.internal.domain.Traversal.Reached;
import com.devmind.indexing.internal.domain.TraversalLimits;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M5 step 3: the bounded traversal over hand-built graphs in Postgres (TEST-4): depth, cycles, fan-out, node and row
 * limits, the override hop, provenance and relation filters, and revision isolation (DB-7, DB-9, AI-12).
 */
@IntegrationTest
class SymbolGraphTest {

    private static final Set<EdgeProvenance> STATIC = Set.of(STATIC_RESOLVED, STATIC_NAME_MATCH, HEURISTIC);
    private static final TraversalLimits LIMITS =
            new TraversalLimits(3, 50, 500, 20_000, Set.of(CALLS, REFERENCES, OVERRIDES), STATIC);

    private final SymbolGraph graph;
    private final JdbcClient jdbc;
    private final TestProjects projects;
    private final TransactionTemplate transactions;

    private long projectId;
    private long revisionId;
    private long blobId;
    private final Map<String, Long> symbols = new HashMap<>();

    @Autowired
    SymbolGraphTest(SymbolGraph graph, JdbcClient jdbc, TransactionTemplate transactions) {
        this.graph = graph;
        this.jdbc = jdbc;
        this.projects = new TestProjects(jdbc);
        this.transactions = transactions;
    }

    @BeforeEach
    void insertARevision() {
        projectId = projects.insertProject().id();
        revisionId = insertRevision();
        blobId = jdbc.sql("""
                        INSERT INTO file_blob (project_id, content_hash, parser_version, language, size_bytes,
                                               line_count, content, parse_status)
                        VALUES (?, ?, 'test', 'java', 0, 0, '', 'OK')
                        RETURNING id
                        """).params(projectId, hex(32)).query(Long.class).single();
        linkBlob(revisionId);
    }

    @Test
    void aChainIsWalkedUpToTheDepth() {
        // Given: a -> b -> c -> d
        edge("a", "b", CALLS);
        edge("b", "c", CALLS);
        edge("c", "d", CALLS);

        // When
        Traversal callers = traverse("d", IN, LIMITS.with(2, LIMITS.relations()));
        Traversal callees = traverse("a", OUT, LIMITS);

        // Then
        assertThat(reached(callers)).containsExactly(tuple("c", 1), tuple("b", 2));
        assertThat(callers.truncated()).isFalse();
        assertThat(reached(callees)).containsExactly(tuple("b", 1), tuple("c", 2), tuple("d", 3));
        assertThat(callees.reached().getLast().edgePath()).hasSize(3);
    }

    @Test
    void aCycleEndsAndEachSymbolComesOnceByItsShortestPath() {
        // Given: a -> b -> c -> a, and a shortcut a -> c
        edge("a", "b", CALLS);
        edge("b", "c", CALLS);
        edge("c", "a", CALLS);
        edge("a", "c", CALLS);

        // When
        Traversal traversal = traverse("a", OUT, LIMITS.with(3, LIMITS.relations()));

        // Then: the seed isn't listed, and c comes once, at depth 1
        assertThat(reached(traversal)).containsExactly(tuple("b", 1), tuple("c", 1));
        assertThat(traversal.truncated()).isFalse();
    }

    @Test
    void aFanOutPastTheLimitIsCutAndFlagged() {
        // Given: four callers of x, the first by edge ID being c1
        for (int i = 1; i <= 4; i++) {
            edge("c" + i, "x", CALLS);
        }
        edge("c1", "x", CALLS); // a second call site of the same caller counts once

        // When
        Traversal cut = traverse("x", IN, limits(3, 500, 20_000));
        Traversal exact = traverse("x", IN, limits(4, 500, 20_000));

        // Then
        assertThat(reached(cut)).containsExactly(tuple("c1", 1), tuple("c2", 1), tuple("c3", 1));
        assertThat(cut.fanOutTruncated()).containsExactly(id("x"));
        assertThat(cut.truncated()).isTrue();
        assertThat(reached(exact)).hasSize(4);
        assertThat(exact.fanOutTruncated()).isEmpty();
        assertThat(exact.truncated()).isFalse();
    }

    @Test
    void theNodeLimitKeepsTheNearestAndFlagsTheCut() {
        // Given: x <- c1 <- d1, x <- c2
        edge("c1", "x", CALLS);
        edge("c2", "x", CALLS);
        edge("d1", "c1", CALLS);

        // When
        Traversal traversal = traverse("x", IN, limits(50, 2, 20_000));

        // Then
        assertThat(reached(traversal)).containsExactly(tuple("c1", 1), tuple("c2", 1));
        assertThat(traversal.truncated()).isTrue();
    }

    @Test
    void theRowLimitStopsTheWalkAndFlagsIt() {
        // Given: two layers of three callers each, so the walk makes 3 + 9 rows
        for (int i = 1; i <= 3; i++) {
            edge("c" + i, "x", CALLS);
            for (int j = 1; j <= 3; j++) {
                edge("d" + i + j, "c" + i, CALLS);
            }
        }

        // When
        Traversal cut = traverse("x", IN, limits(50, 500, 5));
        Traversal whole = traverse("x", IN, limits(50, 500, 12));

        // Then: depth 1 is complete before depth 2 starts; the row past the limit, read to detect the cut, is kept
        assertThat(reached(cut)).hasSize(6).startsWith(tuple("c1", 1), tuple("c2", 1), tuple("c3", 1));
        assertThat(cut.truncated()).isTrue();
        assertThat(reached(whole)).hasSize(12);
        assertThat(whole.truncated()).isFalse();
    }

    @Test
    void callersOfAnInterfaceMethodReachItsImplementationThroughTheOverride() {
        // Given: Controller#show -> Svc#find, implemented by Impl#find and Other#find
        edge("Controller#show", "Svc#find", CALLS);
        edge("Impl#find", "Svc#find", OVERRIDES, HEURISTIC);
        edge("Other#find", "Svc#find", OVERRIDES, HEURISTIC);
        edge("Test#run", "Impl#find", CALLS);

        // When
        Traversal fromImpl = traverse("Impl#find", IN, LIMITS);
        Traversal fromInterface = traverse("Svc#find", IN, LIMITS);
        Traversal fromController = traverse("Controller#show", OUT, LIMITS);

        // Then: up through the interface to its callers, never across to the sibling implementation
        assertThat(reached(fromImpl))
                .containsExactly(tuple("Svc#find", 1), tuple("Test#run", 1), tuple("Controller#show", 2));
        assertThat(reached(fromInterface))
                .containsExactly(
                        tuple("Controller#show", 1),
                        tuple("Impl#find", 1),
                        tuple("Other#find", 1),
                        tuple("Test#run", 2));
        assertThat(reached(fromController))
                .containsExactly(tuple("Svc#find", 1), tuple("Impl#find", 2), tuple("Other#find", 2));
    }

    @Test
    void withoutOverridesInTheRelationsThereIsNoDispatchHop() {
        edge("Controller#show", "Svc#find", CALLS);
        edge("Impl#find", "Svc#find", OVERRIDES);

        Traversal traversal = traverse("Impl#find", IN, LIMITS.with(3, Set.of(CALLS)));

        assertThat(traversal.reached()).isEmpty();
    }

    @Test
    void onlyTheRequestedRelationsAndProvenancesAreFollowed() {
        // Given
        edge("caller", "x", CALLS);
        edge("user", "x", REFERENCES);
        edge("guess", "x", CALLS, LLM_INFERRED);

        // When
        Traversal defaults = traverse("x", IN, LIMITS);
        Traversal callsOnly = traverse("x", IN, LIMITS.with(3, Set.of(CALLS)));
        Traversal withInferred = traverse(
                "x", IN, new TraversalLimits(3, 50, 500, 20_000, Set.of(CALLS), Set.of(STATIC_RESOLVED, LLM_INFERRED)));

        // Then: LLM_INFERRED edges only when asked for (AI-12)
        assertThat(reached(defaults)).containsExactly(tuple("caller", 1), tuple("user", 1));
        assertThat(reached(callsOnly)).containsExactly(tuple("caller", 1));
        assertThat(reached(withInferred)).containsExactly(tuple("caller", 1), tuple("guess", 1));
    }

    @Test
    void edgesOfAnotherRevisionAreNeverFollowed() {
        // Given: the same symbols in a second revision, whose edge the first one doesn't have
        long other = insertRevision();
        linkBlob(other);
        edge("a", "b", CALLS);
        jdbc.sql("""
                        INSERT INTO symbol_edge (revision_id, source_symbol_id, target_symbol_id, relation, provenance,
                                                 line)
                        VALUES (?, ?, ?, 'CALLS', 'STATIC_RESOLVED', 1)
                        """).params(other, id("c"), id("b")).update();

        // When
        Traversal traversal = traverse("b", IN, LIMITS);

        // Then
        assertThat(reached(traversal)).containsExactly(tuple("a", 1));
    }

    @Test
    void thePublicApiNamesTheSeedOfEachNodeAndItsHopsByInternalId() {
        // Given: two seeds, each with a caller
        edge("c1", "s1", CALLS);
        edge("c2", "s2", CALLS);
        edge("Impl#find", "s2", OVERRIDES, HEURISTIC);

        // When
        GraphTraversal traversal =
                graph.traverse(revisionId, Set.of(id("s1"), id("s2")), IN, Set.of(), 9); // depth capped at 3

        // Then
        assertThat(traversal.reached())
                .extracting(node -> nameOf(node.symbolId()), node -> nameOf(node.seedId()), GraphNode::depth)
                .containsExactly(tuple("c1", "s1", 1), tuple("c2", "s2", 1), tuple("Impl#find", "s2", 1));
        assertThat(traversal.reached().getLast().path())
                .singleElement()
                .isEqualTo(new GraphHop(id("Impl#find"), id("s2"), OVERRIDES, HEURISTIC, 1));
        assertThat(traversal.truncated()).isFalse();
    }

    @Test
    void aNeighborhoodResolvesEveryHopInItsEdgesOwnDirection() {
        // Given
        edge("Controller#show", "Svc#find", CALLS);
        edge("Impl#find", "Svc#find", OVERRIDES, HEURISTIC);

        // When
        Neighborhood neighborhood =
                transactions.execute(status -> graph.neighborhood(revisionId, id("Impl#find"), IN, LIMITS));

        // Then
        assertThat(Objects.requireNonNull(neighborhood).neighbors())
                .extracting(neighbor -> neighbor.symbol().qualifiedName(), SymbolGraph.Neighbor::depth)
                .containsExactly(tuple("Svc#find", 1), tuple("Controller#show", 2));
        assertThat(neighborhood.neighbors().getLast().path())
                .extracting(
                        hop -> name(hop.from()),
                        hop -> name(hop.to()),
                        SymbolGraph.Hop::relation,
                        SymbolGraph.Hop::provenance)
                .containsExactly(
                        tuple("Impl#find", "Svc#find", OVERRIDES, HEURISTIC),
                        tuple("Controller#show", "Svc#find", CALLS, STATIC_RESOLVED));
        assertThat(neighborhood.truncated()).isFalse();
    }

    private Traversal traverse(String seed, GraphDirection direction, TraversalLimits limits) {
        return graph.traverse(revisionId, Set.of(id(seed)), direction, limits);
    }

    private static TraversalLimits limits(int maxFanOut, int maxNodes, int maxRows) {
        return new TraversalLimits(3, maxFanOut, maxNodes, maxRows, Set.of(CALLS, REFERENCES, OVERRIDES), STATIC);
    }

    private List<org.assertj.core.groups.Tuple> reached(Traversal traversal) {
        return traversal.reached().stream()
                .map((Reached node) -> tuple(nameOf(node.symbolId()), node.depth()))
                .toList();
    }

    private String nameOf(long symbolId) {
        return symbols.entrySet().stream()
                .filter(entry -> entry.getValue() == symbolId)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow();
    }

    private String name(UUID publicId) {
        return jdbc.sql("SELECT qualified_name FROM code_symbol WHERE public_id = ?")
                .param(publicId)
                .query(String.class)
                .single();
    }

    private void edge(String source, String target, EdgeRelation relation) {
        edge(source, target, relation, STATIC_RESOLVED);
    }

    private void edge(String source, String target, EdgeRelation relation, EdgeProvenance provenance) {
        jdbc.sql("""
                        INSERT INTO symbol_edge (revision_id, source_symbol_id, target_symbol_id, relation, provenance,
                                                 line)
                        VALUES (?, ?, ?, ?, ?, 1)
                        """)
                .params(revisionId, id(source), id(target), relation.name(), provenance.name())
                .update();
    }

    /** The symbol named {@code name}, inserted on first use; names sort like the symbols' insertion order. */
    private long id(String name) {
        return symbols.computeIfAbsent(
                name,
                key -> jdbc.sql("""
                        INSERT INTO code_symbol (file_blob_id, kind, name, qualified_name, symbol_key, start_line,
                                                 end_line)
                        VALUES (?, 'METHOD', ?, ?, ?, 1, 1)
                        RETURNING id
                        """)
                        .params(blobId, key, key, key)
                        .query(Long.class)
                        .single());
    }

    private long insertRevision() {
        return jdbc.sql("""
                        INSERT INTO repository_revision (project_id, commit_sha, index_config_hash, status, created_at,
                                                         ready_at)
                        VALUES (?, ?, ?, 'READY', now(), now())
                        RETURNING id
                        """)
                .params(projectId, hex(20), hex(32))
                .query(Long.class)
                .single();
    }

    private void linkBlob(long revision) {
        jdbc.sql("INSERT INTO revision_file (revision_id, path, file_blob_id) VALUES (?, 'src/A.java', ?)")
                .params(revision, blobId)
                .update();
    }

    private static String hex(int bytes) {
        byte[] random = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(random);
        return HexFormat.of().formatHex(random);
    }
}
