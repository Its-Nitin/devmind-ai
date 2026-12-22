package com.devmind.impact.internal.application;

import com.devmind.impact.internal.application.ImpactGraph.Revisions;
import com.devmind.impact.internal.domain.BlobDiff;
import com.devmind.impact.internal.domain.ChangeReport;
import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.ChangedSymbol;
import com.devmind.impact.internal.domain.ChangedSymbolDetector;
import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.FindingContext;
import com.devmind.impact.internal.domain.FindingRule;
import com.devmind.impact.internal.domain.Impact;
import com.devmind.impact.internal.domain.SeedReach;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.domain.SourceContents;
import com.devmind.impact.internal.domain.SymbolTable;
import com.devmind.impact.internal.domain.TestPlan;
import com.devmind.impact.internal.domain.TestRecommender;
import com.devmind.impact.internal.domain.Unknown;
import com.devmind.impact.internal.domain.VerifiedFindings;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Analyzes the change between two indexed revisions of a project (M5 steps 5–8): diff, changed symbols, impact, tests,
 * VERIFIED findings, then INFERRED findings from the model. Synchronous and in memory; step 9 runs it in a job and
 * persists the report.
 *
 * <p>Doesn't check access: the caller has authorized the project with {@code ProjectAccessPolicy} (SEC-1) and passes
 * the internal ID it got back. No transaction spans the analysis: resolving a revision may call the model server
 * (SPRING-2), and READY revisions don't change, so each read is its own.
 */
@Service
public class ChangeAnalyzer {

    private final IndexingApi indexing;
    private final RevisionSnapshotApi snapshots;
    private final ImpactGraph graph;
    private final RiskAnalyst risks;
    private final ImpactProperties properties;

    ChangeAnalyzer(
            IndexingApi indexing,
            RevisionSnapshotApi snapshots,
            ImpactGraph graph,
            RiskAnalyst risks,
            ImpactProperties properties) {
        this.indexing = indexing;
        this.snapshots = snapshots;
        this.graph = graph;
        this.risks = risks;
        this.properties = properties;
    }

    /**
     * Analyzes {@code baseRef…headRef}. Both must be READY revisions of the project under the current index config;
     * nothing is diffed otherwise.
     *
     * @param projectId internal project ID, as returned by {@code ProjectAccessPolicy.requireOwner}
     * @param baseRef a commit SHA, or a prefix of at least 7 characters
     * @param headRef the same, for the head revision
     * @throws com.devmind.shared.NotFoundException ({@code revision-not-found}) for a ref the project doesn't have
     * @throws com.devmind.shared.ConflictException ({@code revision-not-ready}, {@code revision-ambiguous}, {@code
     *     revision-outdated}) if a revision can't be analyzed as it is
     */
    public ChangeReport analyze(long projectId, String baseRef, String headRef) {
        return analyze(projectId, baseRef, headRef, phase -> {});
    }

    /**
     * Analyzes {@code baseRef…headRef} as {@link #analyze(long, String, String)} does, reporting each phase before it
     * starts, so a job can show progress and keep its lease (step 9).
     */
    ChangeReport analyze(long projectId, String baseRef, String headRef, AnalysisPhase.Listener listener) {
        listener.starting(AnalysisPhase.DIFF);
        IndexedRevision base = indexing.readyRevision(projectId, baseRef);
        IndexedRevision head = indexing.readyRevision(projectId, headRef);
        SourceContents contents = contents(base, head);
        List<FileChange> files =
                BlobDiff.compare(snapshots.files(base.revisionId()), snapshots.files(head.revisionId()), contents);
        Revisions revisions = new Revisions(
                base.revisionId(),
                new SymbolTable(snapshots.symbols(base.revisionId())),
                head.revisionId(),
                new SymbolTable(snapshots.symbols(head.revisionId())));
        listener.starting(AnalysisPhase.CHANGED_SYMBOLS);
        List<ChangedSymbol> changed = ChangedSymbolDetector.detect(revisions.base(), revisions.head(), files, contents);

        listener.starting(AnalysisPhase.TRAVERSAL);
        List<ChangedSymbol> seeds =
                changed.stream().filter(ChangeAnalyzer::isSeed).toList();
        boolean seedsLeftOut = seeds.size() > properties.maxSeeds();
        List<SeedReach> reaches = graph.reach(
                seedsLeftOut ? seeds.subList(0, properties.maxSeeds()) : seeds, revisions, properties.traversalDepth());
        Impact impact = Impact.merge(reaches, seedsLeftOut, properties.maxImpacted());
        listener.starting(AnalysisPhase.TESTS);
        TestPlan tests = TestRecommender.recommend(changed, reaches, revisions.base(), revisions.head());

        listener.starting(AnalysisPhase.VERIFIED_FINDINGS);
        FindingContext context = new FindingContext(
                changed,
                revisions.base(),
                revisions.head(),
                snapshots.unresolvedEdges(head.revisionId()),
                impact,
                tests,
                graph.directCallers(revisions, removedCallables(changed)),
                graph.mappingReferrers(revisions, typesAround(changed, revisions.head())),
                properties.thresholds());
        FindingRule.Result verified = VerifiedFindings.evaluate(context);

        List<Unknown> unknowns = new ArrayList<>();
        excludedFiles(base, head).ifPresent(unknowns::add);
        if (impact.truncated()) {
            unknowns.add(truncation(seeds.size(), seedsLeftOut));
        }
        unknowns.addAll(verified.unknowns());

        listener.starting(AnalysisPhase.INFERRED_FINDINGS);
        RiskAnalyst.Inferred inferred = risks.infer(
                projectId,
                new RiskAnalyst.Input(
                        base,
                        head,
                        files,
                        changed,
                        revisions.base(),
                        revisions.head(),
                        impact,
                        verified.findings(),
                        contents));
        List<Finding> findings = new ArrayList<>(verified.findings());
        findings.addAll(inferred.findings());
        return new ChangeReport(
                base,
                head,
                files,
                changed,
                impact,
                tests,
                findings,
                unknowns,
                inferred.analysis(),
                inferred.warnings());
    }

    /**
     * Walked back from: modified, re-signed and deleted symbols (step 6), and added methods and constructors, whose
     * new callers and tests show whether new code is tested.
     */
    private static boolean isSeed(ChangedSymbol change) {
        return change.changeType() != ChangeType.ADDED || isCallable(change.current());
    }

    private static boolean isCallable(RevisionSymbol symbol) {
        return symbol.kind() == SymbolKind.METHOD || symbol.kind() == SymbolKind.CONSTRUCTOR;
    }

    /** Base methods and constructors whose old signature is gone: their base callers may break. */
    private static List<RevisionSymbol> removedCallables(List<ChangedSymbol> changed) {
        List<RevisionSymbol> removed = new ArrayList<>();
        for (ChangedSymbol change : changed) {
            RevisionSymbol before = change.base();
            if (before != null
                    && isCallable(before)
                    && (change.changeType() == ChangeType.DELETED
                            || change.changeType() == ChangeType.SIGNATURE_CHANGED)) {
                removed.add(before);
            }
        }
        return removed;
    }

    /** The head types of main code around each changed symbol (the symbol itself if it's a type), once each. */
    private static List<RevisionSymbol> typesAround(List<ChangedSymbol> changed, SymbolTable head) {
        Map<Long, RevisionSymbol> types = new LinkedHashMap<>();
        for (ChangedSymbol change : changed) {
            RevisionSymbol after = change.head();
            if (after != null && !after.test()) {
                head.enclosingTypes(after).forEach(type -> types.putIfAbsent(type.id(), type));
            }
        }
        return List.copyOf(types.values());
    }

    /** Stored contents, each file read once per analysis. */
    private SourceContents contents(IndexedRevision base, IndexedRevision head) {
        Map<String, String> read = new HashMap<>();
        return (side, path) -> read.computeIfAbsent(side + ":" + path, key -> {
            long revisionId = side == Side.HEAD ? head.revisionId() : base.revisionId();
            return snapshots
                    .content(revisionId, path)
                    .orElseThrow(() -> new IllegalStateException("A file listed for a revision has no content."));
        });
    }

    private Optional<Unknown> excludedFiles(IndexedRevision base, IndexedRevision head) {
        Map<String, Integer> before = snapshots.exclusions(base.revisionId());
        Map<String, Integer> after = snapshots.exclusions(head.revisionId());
        int total = sum(before) + sum(after);
        if (total == 0) {
            return Optional.empty();
        }
        return Optional.of(new Unknown(
                Unknown.Kind.EXCLUDED_FILES,
                "%d file(s) excluded from indexing in base (%s) and %d in head (%s) were not compared."
                        .formatted(sum(before), reasons(before), sum(after), reasons(after))));
    }

    private Unknown truncation(int seeds, boolean seedsLeftOut) {
        String detail = seedsLeftOut
                ? "Only %d of %d changed symbols were walked (devmind.impact.max-seeds)"
                        .formatted(properties.maxSeeds(), seeds)
                : "A traversal limit cut the impact walk";
        return new Unknown(
                Unknown.Kind.IMPACT_TRUNCATED,
                detail + "; more symbols and tests may depend on the change than are listed.");
    }

    private static int sum(Map<String, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static String reasons(Map<String, Integer> counts) {
        return counts.isEmpty()
                ? "none"
                : counts.entrySet().stream()
                        .map(entry -> entry.getKey() + " " + entry.getValue())
                        .collect(Collectors.joining(", "));
    }
}
