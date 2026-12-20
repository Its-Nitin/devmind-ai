package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * {@code SECURITY}: a changed symbol of main code carries a guard annotation ({@code @PreAuthorize}, {@code @Secured},
 * {@code @RolesAllowed}) on either side, so removing one counts, or an enclosing type does, or it lives in a
 * {@code @Configuration} class that defines a {@code SecurityFilterChain} bean. HIGH.
 */
public final class SecuritySensitiveRule implements FindingRule {

    private static final Set<String> GUARDS = Set.of("PreAuthorize", "Secured", "RolesAllowed");

    @Override
    public Result apply(FindingContext context) {
        List<Finding> findings = new ArrayList<>();
        for (ChangedSymbol change : context.changed()) {
            RevisionSymbol symbol = change.current();
            if (symbol.test()) {
                continue;
            }
            SymbolTable table = context.table(change);
            Optional<String> reason = guard(change, table).or(() -> filterChain(symbol, table));
            if (reason.isEmpty()) {
                continue;
            }
            findings.add(Finding.verified(
                    Category.SECURITY,
                    Severity.HIGH,
                    "Security-sensitive change in %s".formatted(symbol.name()),
                    "%s; %s.".formatted(change.describe(), reason.orElseThrow()),
                    List.of(EvidenceRef.of(change.side(), symbol))));
        }
        return Result.of(findings);
    }

    private static Optional<String> guard(ChangedSymbol change, SymbolTable table) {
        for (ChangedSymbol.Version version : change.versions()) {
            Optional<String> own = AnnotationNames.find(version.symbol().annotations(), GUARDS);
            if (own.isPresent()) {
                return Optional.of("it carries " + own.orElseThrow() + " in "
                        + version.side().name().toLowerCase(Locale.ROOT));
            }
        }
        for (RevisionSymbol type : table.enclosingTypes(change.current())) {
            Optional<String> inherited = AnnotationNames.find(type.annotations(), GUARDS);
            if (inherited.isPresent() && type.id() != change.current().id()) {
                return Optional.of("its type " + type.symbolKey() + " carries " + inherited.orElseThrow());
            }
        }
        return Optional.empty();
    }

    private static Optional<String> filterChain(RevisionSymbol symbol, SymbolTable table) {
        List<RevisionSymbol> types = table.enclosingTypes(symbol);
        if (types.isEmpty()) {
            return Optional.empty();
        }
        RevisionSymbol outer = types.getLast();
        if (!AnnotationNames.has(outer.annotations(), Set.of("Configuration"))) {
            return Optional.empty();
        }
        return table.children(outer).stream()
                .filter(member -> member.kind() == SymbolKind.METHOD
                        && AnnotationNames.has(member.annotations(), Set.of("Bean"))
                        && member.signature() != null
                        && member.signature().contains("SecurityFilterChain"))
                .findFirst()
                .map(bean -> "it lives in configuration class " + outer.symbolKey()
                        + ", which defines the SecurityFilterChain bean " + bean.symbolKey());
    }
}
