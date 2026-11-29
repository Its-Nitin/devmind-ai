package com.devmind.retrieval.internal.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares a question for the three retrievers (M3 step 3). Pure: the identifier splitting comes in as {@code
 * splitTerms}, from the same splitter indexing uses, so query and chunk text agree on the words.
 */
public final class QueryAnalyzer {

    /** A plain identifier, or several joined by {@code .} or {@code #}: {@code ClinicService.savePet}. */
    private static final Pattern IDENTIFIER =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(?:[.#][A-Za-z_$][A-Za-z0-9_$]*)*");

    private static final Pattern SEGMENT_SEPARATOR = Pattern.compile("[.#]");
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$");

    private QueryAnalyzer() {}

    /**
     * The analysis of one question.
     *
     * @param lexicalText the question plus its split identifiers
     * @param orTerms the distinct lowercase words of {@code lexicalText}, letters and digits only, in order, without
     *     stop words
     * @param identifierTokens identifier-like tokens, in order of appearance, each once
     * @param symbolTerms names to look up: each identifier token, the identifier-like or capitalized parts of compound
     *     ones, and the whole question when it's short; at most {@code maxTerms}
     */
    public record Analysis(
            String lexicalText, List<String> orTerms, List<String> identifierTokens, List<String> symbolTerms) {

        public Analysis {
            orTerms = List.copyOf(orTerms);
            identifierTokens = List.copyOf(identifierTokens);
            symbolTerms = List.copyOf(symbolTerms);
        }
    }

    /**
     * Analyzes {@code question}.
     *
     * @param splitTerms the split identifiers of the question, as indexing computes them for chunk text
     * @param orStopWords lowercase words the OR terms leave out
     * @param shortQueryWords a question of at most this many words is also a symbol term, whole
     * @param maxTerms symbol terms kept at most
     */
    public static Analysis analyze(
            String question, String splitTerms, Collection<String> orStopWords, int shortQueryWords, int maxTerms) {
        String lexicalText = splitTerms.isBlank() ? question : question + " " + splitTerms;
        List<String> identifiers = identifierTokens(question);
        return new Analysis(
                lexicalText,
                orTerms(lexicalText, orStopWords),
                identifiers,
                symbolTerms(question, identifiers, shortQueryWords, maxTerms));
    }

    /**
     * Returns the tokens that look like code rather than prose: an upper-case letter after the first character
     * ({@code findOwnerById}, {@code OwnerService}), an underscore ({@code ROLE_}), a {@code #} join ({@code
     * Owner#getPets}), or a {@code .} join with a capitalized part ({@code ClinicService.savePet}, but not {@code
     * e.g}).
     */
    static List<String> identifierTokens(String question) {
        Set<String> tokens = new LinkedHashSet<>();
        Matcher matcher = IDENTIFIER.matcher(question);
        while (matcher.find()) {
            String token = matcher.group();
            if (isIdentifierLike(token)) {
                tokens.add(token);
            }
        }
        return List.copyOf(tokens);
    }

    private static boolean isIdentifierLike(String token) {
        if (token.indexOf('_') >= 0 || token.indexOf('#') >= 0) {
            return true;
        }
        if (token.indexOf('.') >= 0) {
            for (String segment : SEGMENT_SEPARATOR.split(token, -1)) {
                if (Character.isUpperCase(segment.charAt(0)) || hasInnerUpperCase(segment)) {
                    return true;
                }
            }
            return false;
        }
        return hasInnerUpperCase(token);
    }

    private static boolean hasInnerUpperCase(String word) {
        for (int i = 1; i < word.length(); i++) {
            if (Character.isUpperCase(word.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> orTerms(String lexicalText, Collection<String> stopWords) {
        Set<String> terms = new LinkedHashSet<>();
        for (String word : NON_WORD.split(lexicalText.toLowerCase(Locale.ROOT), -1)) {
            if (!word.isEmpty() && !stopWords.contains(word)) {
                terms.add(word);
            }
        }
        return List.copyOf(terms);
    }

    private static List<String> symbolTerms(
            String question, List<String> identifiers, int shortQueryWords, int maxTerms) {
        Set<String> terms = new LinkedHashSet<>();
        for (String token : identifiers) {
            terms.add(token);
            for (String segment : SEGMENT_SEPARATOR.split(token, -1)) {
                // Owner#getPets looks up Owner too: a capitalized part names a type.
                if (!segment.equals(token) && (isIdentifierLike(segment) || Character.isUpperCase(segment.charAt(0)))) {
                    terms.add(segment);
                }
            }
        }
        String whole = EDGE_PUNCTUATION.matcher(question).replaceAll("");
        if (!whole.isEmpty() && WHITESPACE.split(whole, -1).length <= shortQueryWords) {
            terms.add(whole);
        }
        List<String> kept = new ArrayList<>(terms);
        return List.copyOf(kept.subList(0, Math.min(kept.size(), maxTerms)));
    }
}
