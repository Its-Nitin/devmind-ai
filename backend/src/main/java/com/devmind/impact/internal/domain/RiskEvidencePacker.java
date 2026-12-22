package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Chooses the evidence of the {@code impact-risk} prompt within a token budget (M5 step 8, AI-8): first the edits of
 * the diff ({@code D1..}, in file order), then the impacted main-code symbols ({@code E1..}), nearest first and, at the
 * same depth, those more of the impact goes through. A block that doesn't fit is left out and counted; smaller ones
 * after it may still fit. Pure: contents come through {@link SourceContents}.
 */
public final class RiskEvidencePacker {

    /**
     * Characters that must not reach a quoted attribute of an evidence tag (the same rule as Q&amp;A): a block whose
     * path, symbol or path text has one is left out.
     */
    private static final Pattern UNSAFE_ATTRIBUTE = Pattern.compile("[\"<>\\p{Cntrl}]");

    /** Estimated characters per token, as for Q&amp;A evidence (architecture §7.4). */
    private static final int CHARS_PER_TOKEN = 4;

    /** The tag around a block without its path, symbol and path text: id, side, lines and the closing tag. */
    private static final int TAG_CHARS = 80;

    private RiskEvidencePacker() {}

    /**
     * How much evidence the prompt may hold.
     *
     * @param budgetTokens estimated tokens of all blocks together, tags included
     * @param contextLines unchanged lines shown before and after an edit
     * @param maxBlockLines lines of one block at most; a longer one ends with a line saying how many were cut
     */
    public record Limits(int budgetTokens, int contextLines, int maxBlockLines) {

        public Limits {
            if (budgetTokens < 1 || contextLines < 0 || maxBlockLines < 2) {
                throw new IllegalArgumentException("budget ≥ 1, context lines ≥ 0 and block lines ≥ 2 required");
            }
        }
    }

    /**
     * The chosen evidence.
     *
     * @param evidence by ID, in prompt order: edits, then impacted symbols
     * @param tokens estimated tokens of the chosen blocks
     * @param diffLeftOut edits that didn't fit or couldn't be quoted
     * @param impactedLeftOut impacted main-code symbols that didn't fit or couldn't be quoted
     */
    public record Pack(SequencedMap<String, RiskEvidence> evidence, int tokens, int diffLeftOut, int impactedLeftOut) {

        public Pack {
            evidence = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(evidence));
        }
    }

    private record Draft(EvidenceRef ref, String via, String content) {}

    /** Packs the edits of {@code files} and the main-code symbols of {@code impact}. */
    public static Pack pack(
            List<FileChange> files,
            SymbolTable base,
            SymbolTable head,
            Impact impact,
            SourceContents contents,
            Limits limits) {
        SequencedMap<String, RiskEvidence> evidence = new LinkedHashMap<>();
        int[] tokens = {0};
        int diffLeftOut = add("D", edits(files, base, head, contents, limits), evidence, tokens, limits);
        int impactedLeftOut = add("E", impacted(impact, contents, limits), evidence, tokens, limits);
        return new Pack(evidence, tokens[0], diffLeftOut, impactedLeftOut);
    }

    /** Adds the drafts that fit, numbering them {@code prefix}1, 2, ...; returns how many were left out. */
    private static int add(
            String prefix,
            List<Draft> drafts,
            SequencedMap<String, RiskEvidence> evidence,
            int[] tokens,
            Limits limits) {
        int leftOut = 0;
        int number = 0;
        for (Draft draft : drafts) {
            String symbol = draft.ref().symbolKey();
            if (UNSAFE_ATTRIBUTE.matcher(draft.ref().path()).find()
                    || (symbol != null && UNSAFE_ATTRIBUTE.matcher(symbol).find())
                    || UNSAFE_ATTRIBUTE.matcher(draft.via()).find()) {
                leftOut++;
                continue;
            }
            int size = tokens(draft);
            if (tokens[0] + size > limits.budgetTokens()) {
                leftOut++;
                continue;
            }
            tokens[0] += size;
            String id = prefix + ++number;
            evidence.put(id, new RiskEvidence(id, draft.ref(), draft.via(), draft.content()));
        }
        return leftOut;
    }

    private static int tokens(Draft draft) {
        String symbol = draft.ref().symbolKey();
        int chars = TAG_CHARS
                + draft.ref().path().length()
                + (symbol == null ? 0 : symbol.length())
                + draft.via().length()
                + draft.content().length();
        return (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }

    /** One draft per edit of a modified file, and one per added or deleted file; renamed files changed nothing. */
    private static List<Draft> edits(
            List<FileChange> files, SymbolTable base, SymbolTable head, SourceContents contents, Limits limits) {
        List<Draft> drafts = new ArrayList<>();
        for (FileChange file : files) {
            switch (file.kind()) {
                case MODIFIED -> {
                    List<String> before = lines(contents.read(Side.BASE, file.path()));
                    List<String> after = lines(contents.read(Side.HEAD, file.path()));
                    for (Hunk hunk : file.hunks()) {
                        drafts.add(edit(file.path(), hunk, before, after, base, head, limits));
                    }
                }
                case ADDED ->
                    wholeFile(file.path(), Side.HEAD, head, contents, limits).ifPresent(drafts::add);
                case DELETED ->
                    wholeFile(file.path(), Side.BASE, base, contents, limits).ifPresent(drafts::add);
                case RENAMED -> {
                    // the same blob under another path: nothing to show
                }
            }
        }
        return drafts;
    }

    private static Draft edit(
            String path,
            Hunk hunk,
            List<String> before,
            List<String> after,
            SymbolTable base,
            SymbolTable head,
            Limits limits) {
        List<String> text = new ArrayList<>();
        int lastBefore = hunk.headCount() > 0 ? hunk.headStart() - 1 : hunk.headStart();
        for (int line = Math.max(1, lastBefore - limits.contextLines() + 1); line <= lastBefore; line++) {
            text.add(" " + after.get(line - 1));
        }
        for (int line = hunk.baseStart(); line < hunk.baseStart() + hunk.baseCount(); line++) {
            text.add("-" + before.get(line - 1));
        }
        for (int line = hunk.headStart(); line < hunk.headStart() + hunk.headCount(); line++) {
            text.add("+" + after.get(line - 1));
        }
        int firstAfter = lastBefore + hunk.headCount() + 1;
        int lastContext = Math.min(after.size(), firstAfter + limits.contextLines() - 1);
        for (int line = firstAfter; line <= lastContext; line++) {
            text.add(" " + after.get(line - 1));
        }

        EvidenceRef ref = hunk.deletionOnly()
                ? ref(Side.BASE, base, path, hunk.baseStart(), hunk.baseStart() + hunk.baseCount() - 1, true)
                : ref(Side.HEAD, head, path, hunk.headStart(), hunk.headEnd(), true);
        return new Draft(ref, "", String.join("\n", cap(text, limits.maxBlockLines())));
    }

    private static Optional<Draft> wholeFile(
            String path, Side side, SymbolTable table, SourceContents contents, Limits limits) {
        List<String> lines = lines(contents.read(side, path));
        if (lines.isEmpty()) {
            return Optional.empty();
        }
        String prefix = side == Side.HEAD ? "+" : "-";
        List<String> text = lines.stream().map(line -> prefix + line).toList();
        return Optional.of(new Draft(
                ref(side, table, path, 1, lines.size(), false),
                "",
                String.join("\n", cap(text, limits.maxBlockLines()))));
    }

    /**
     * The lines {@code start..end} of {@code path}, with a symbol overlapping them: the innermost one for an edit (a
     * hunk adding a method starts on the blank line before it, which is the class's), the first one, i.e. the
     * top-level type, for a whole file. None when no symbol overlaps (imports, say).
     */
    private static EvidenceRef ref(Side side, SymbolTable table, String path, int start, int end, boolean innermost) {
        RevisionSymbol chosen = null;
        for (RevisionSymbol symbol : table.inPath(path)) {
            boolean overlaps = symbol.startLine() <= end && symbol.endLine() >= start;
            if (overlaps && (chosen == null || (innermost && span(symbol) < span(chosen)))) {
                chosen = symbol;
            }
        }
        return new EvidenceRef(side, chosen == null ? null : chosen.symbolKey(), path, start, end);
    }

    private static int span(RevisionSymbol symbol) {
        return symbol.endLine() - symbol.startLine();
    }

    /** Impacted main-code symbols, nearest first, then by how many other impacted symbols' paths go through them. */
    private static List<Draft> impacted(Impact impact, SourceContents contents, Limits limits) {
        Map<String, Integer> through = new HashMap<>();
        for (ImpactedSymbol reached : impact.symbols()) {
            Set<Long> nodes = new HashSet<>();
            for (PathHop hop : reached.path()) {
                nodes.add(hop.sourceId());
                nodes.add(hop.targetId());
            }
            nodes.remove(reached.symbol().id());
            nodes.forEach(id -> through.merge(reached.side() + ":" + id, 1, Integer::sum));
        }
        List<ImpactedSymbol> ranked = new ArrayList<>(impact.symbols().stream()
                .filter(reached -> !reached.symbol().test())
                .toList());
        ranked.sort(Comparator.comparingInt(ImpactedSymbol::depth)
                .thenComparingInt(reached -> -through.getOrDefault(key(reached), 0)));

        List<Draft> drafts = new ArrayList<>();
        for (ImpactedSymbol reached : ranked) {
            RevisionSymbol symbol = reached.symbol();
            List<String> lines = lines(contents.read(reached.side(), symbol.path()));
            int from = Math.min(symbol.startLine(), lines.size() + 1) - 1;
            int to = Math.min(symbol.endLine(), lines.size());
            drafts.add(new Draft(
                    EvidenceRef.of(reached.side(), symbol),
                    ImpactPaths.words(reached.seedKey(), reached.path()),
                    String.join("\n", cap(lines.subList(from, Math.max(from, to)), limits.maxBlockLines()))));
        }
        return drafts;
    }

    private static String key(ImpactedSymbol reached) {
        return reached.side() + ":" + reached.symbol().id();
    }

    /** At most {@code max} lines; a longer text keeps {@code max - 1} and says how many it cut. */
    static List<String> cap(List<String> lines, int max) {
        if (lines.size() <= max) {
            return lines;
        }
        List<String> kept = new ArrayList<>(lines.subList(0, max - 1));
        kept.add("... (" + (lines.size() - max + 1) + " more lines)");
        return kept;
    }

    /** The lines of stored content, as the diff counts them: a final newline ends the last line. */
    static List<String> lines(String content) {
        if (content.isEmpty()) {
            return List.of();
        }
        List<String> lines = List.of(content.split("\n", -1));
        return content.endsWith("\n") ? lines.subList(0, lines.size() - 1) : lines;
    }
}
