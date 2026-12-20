package com.devmind.impact.internal.domain;

import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.RevisionSnapshotApi.UnresolvedEdge;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code API_CONTRACT}: a changed member of main code carries an HTTP mapping annotation (either side), or a changed
 * type, or the type around a changed member, is used by a mapped method of head. MEDIUM.
 *
 * <p>A mapping declared in a type the index doesn't have (an OpenAPI-generated {@code *Api} interface, for example) is
 * invisible: a changed {@code @Override} method of a controller that implements such a type is reported as an
 * unknown, never as "no contract change".
 */
public final class HttpContractRule implements FindingRule {

    private static final Set<String> MAPPINGS =
            Set.of("RequestMapping", "GetMapping", "PostMapping", "PutMapping", "DeleteMapping", "PatchMapping");

    private static final Set<String> CONTROLLERS = Set.of("RestController", "Controller");

    /** Returns whether {@code symbol} is a method with an HTTP mapping annotation. */
    public static boolean isMapped(RevisionSymbol symbol) {
        return symbol.kind() == SymbolKind.METHOD && AnnotationNames.has(symbol.annotations(), MAPPINGS);
    }

    @Override
    public Result apply(FindingContext context) {
        List<Finding> findings = new ArrayList<>();
        List<Unknown> unknowns = new ArrayList<>();
        Set<String> reportedTypes = new HashSet<>();
        for (ChangedSymbol change : context.changed()) {
            RevisionSymbol symbol = change.current();
            if (symbol.test()) {
                continue;
            }
            Optional<String> mapping = change.versions().stream()
                    .flatMap(version -> AnnotationNames.find(version.symbol().annotations(), MAPPINGS).stream())
                    .findFirst();
            if (mapping.isPresent()) {
                findings.add(Finding.verified(
                        Category.API_CONTRACT,
                        Severity.MEDIUM,
                        "HTTP endpoint %s changed".formatted(symbol.name()),
                        "%s; it's mapped with %s.".formatted(change.describe(), mapping.orElseThrow()),
                        List.of(EvidenceRef.of(change.side(), symbol))));
                continue;
            }
            for (RevisionSymbol type : context.table(change).enclosingTypes(symbol)) {
                List<RevisionSymbol> endpoints = context.mappingReferrers().getOrDefault(type.symbolKey(), List.of());
                if (!endpoints.isEmpty() && reportedTypes.add(type.symbolKey())) {
                    findings.add(usedByEndpoints(change, type, endpoints));
                }
            }
            unmappedOverride(change, context).ifPresent(unknowns::add);
        }
        return new Result(findings, unknowns);
    }

    private static Finding usedByEndpoints(ChangedSymbol change, RevisionSymbol type, List<RevisionSymbol> endpoints) {
        List<EvidenceRef> evidence = new ArrayList<>();
        evidence.add(EvidenceRef.of(change.side(), change.current()));
        endpoints.forEach(endpoint -> evidence.add(EvidenceRef.of(Side.HEAD, endpoint)));
        return Finding.verified(
                Category.API_CONTRACT,
                Severity.MEDIUM,
                "%s is used by HTTP endpoint(s)".formatted(type.name()),
                "%s; %s is used by %d mapped method(s): %s."
                        .formatted(
                                change.describe(),
                                type.symbolKey(),
                                endpoints.size(),
                                endpoints.stream()
                                        .map(RevisionSymbol::symbolKey)
                                        .collect(Collectors.joining(", "))),
                evidence);
    }

    /** A changed controller method that overrides a method of a type outside the index, where a mapping may hide. */
    private static Optional<Unknown> unmappedOverride(ChangedSymbol change, FindingContext context) {
        RevisionSymbol method = change.head();
        if (method == null
                || method.kind() != SymbolKind.METHOD
                || !AnnotationNames.has(method.annotations(), Set.of("Override"))) {
            return Optional.empty();
        }
        RevisionSymbol controller = context.head().parent(method);
        if (controller == null || !AnnotationNames.has(controller.annotations(), CONTROLLERS)) {
            return Optional.empty();
        }
        List<String> outside = context.headUnresolved().stream()
                .filter(edge -> edge.sourceSymbolId() == controller.id() && edge.relation() == EdgeRelation.IMPLEMENTS)
                .map(UnresolvedEdge::targetRef)
                .toList();
        if (outside.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Unknown(
                Unknown.Kind.HTTP_MAPPING_NOT_INDEXED,
                "%s overrides a method of %s, which isn't indexed; an HTTP mapping declared there isn't checked."
                        .formatted(method.symbolKey(), String.join(", ", outside))));
    }
}
