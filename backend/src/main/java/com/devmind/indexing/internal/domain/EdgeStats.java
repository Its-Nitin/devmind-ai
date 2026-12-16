package com.devmind.indexing.internal.domain;

/**
 * What edge resolution found in a revision (M5 step 1), stored in {@code repository_revision.stats.edges}. Call sites
 * are method calls, constructor calls and method references.
 *
 * @param files Java files resolved
 * @param callSites every call site
 * @param resolved call sites the symbol solver resolved to a symbol of the revision
 * @param nameMatched call sites matched by name and arity to exactly one method of the revision
 * @param unresolved call sites left with only a {@code name/argc} reference
 * @param external call sites outside the revision: resolved into the JDK, or library calls by their written names
 *     (a receiver, constructor or static import whose type the revision doesn't have, or a chain started by one)
 * @param resolutionRate {@code (resolved + nameMatched) / (resolved + nameMatched + unresolved)}, over the calls
 *     that may target the revision; external calls don't count either way
 * @param filesOverBudget files whose remaining call sites were name-matched because resolution took too long
 * @param filesFailed files the resolver couldn't read at all; they have no edges
 * @param edges edges stored, after merging repeats of the same relationship within a symbol
 */
public record EdgeStats(
        int files,
        int callSites,
        int resolved,
        int nameMatched,
        int unresolved,
        int external,
        double resolutionRate,
        int filesOverBudget,
        int filesFailed,
        int edges) {

    /** These stats with {@code edges} stored, after mapping to symbol IDs. */
    public EdgeStats withEdges(int stored) {
        return new EdgeStats(
                files,
                callSites,
                resolved,
                nameMatched,
                unresolved,
                external,
                resolutionRate,
                filesOverBudget,
                filesFailed,
                stored);
    }
}
