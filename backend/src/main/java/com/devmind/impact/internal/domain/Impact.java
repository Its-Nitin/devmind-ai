package com.devmind.impact.internal.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything that depends on a change: the per-seed walks merged, each symbol once by its shortest path (step 6).
 *
 * @param symbols nearest first, at most the configured limit
 * @param truncated whether a walk was cut, seeds were left out, or the limit dropped symbols: incomplete, an unknown
 */
public record Impact(List<ImpactedSymbol> symbols, boolean truncated) {

    public Impact {
        symbols = List.copyOf(symbols);
    }

    /**
     * Merges the walks.
     *
     * @param seedsLeftOut whether some changed symbols weren't walked
     * @param maxSymbols how many symbols to keep, nearest first
     */
    public static Impact merge(List<SeedReach> reaches, boolean seedsLeftOut, int maxSymbols) {
        Map<String, ImpactedSymbol> nearest = new LinkedHashMap<>();
        boolean truncated = seedsLeftOut;
        for (SeedReach reach : reaches) {
            truncated |= reach.truncated();
            Side side = reach.seed().side();
            for (ReachedSymbol reached : reach.reached()) {
                ImpactedSymbol candidate = new ImpactedSymbol(
                        reached.symbol(), side, reached.depth(), reach.seed().symbolKey(), reached.path());
                nearest.merge(
                        side + ":" + reached.symbol().id(),
                        candidate,
                        (kept, other) -> other.depth() < kept.depth() ? other : kept);
            }
        }
        List<ImpactedSymbol> symbols = new ArrayList<>(nearest.values());
        symbols.sort(Comparator.comparingInt(ImpactedSymbol::depth)
                .thenComparing(symbol -> symbol.symbol().path())
                .thenComparingInt(symbol -> symbol.symbol().startLine()));
        if (symbols.size() > maxSymbols) {
            return new Impact(symbols.subList(0, maxSymbols), true);
        }
        return new Impact(symbols, truncated);
    }
}
