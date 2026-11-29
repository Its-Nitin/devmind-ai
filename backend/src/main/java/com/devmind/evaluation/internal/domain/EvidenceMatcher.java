package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Decides whether a retrieved item is an expected one (M3 step 5): the paths are equal, and either the expected symbol
 * is the retrieved chunk's symbol, or the line ranges share a line. An expected item with neither a symbol nor lines
 * matches on the path alone.
 *
 * <p>Dataset symbols leave out the package ({@code OwnerRestControllerV1#getOwner(Integer)}); symbol keys have it
 * ({@code org.acme.rest.OwnerRestControllerV1#getOwner(Integer)}), so a key matches when it equals the expected
 * symbol or ends with {@code .} plus it. Whitespace is ignored: datasets write {@code (Integer, String)}, keys {@code
 * (Integer,String)}.
 */
public final class EvidenceMatcher {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private EvidenceMatcher() {}

    /**
     * Returns whether a retrieved item at {@code path}, lines {@code start..end}, of {@code symbol} is {@code
     * expected}.
     *
     * @param symbol the retrieved chunk's symbol key; null for text windows
     */
    public static boolean matches(Expected expected, String path, @Nullable String symbol, int start, int end) {
        if (!expected.path().equals(path)) {
            return false;
        }
        String expectedSymbol = expected.symbol();
        LineRange lines = expected.lineRange();
        if (expectedSymbol == null && lines == null) {
            return true;
        }
        return (expectedSymbol != null && symbolMatches(expectedSymbol, symbol))
                || (lines != null && lines.overlaps(start, end));
    }

    /** Whether {@code retrieved}, a symbol key, names the {@code expected} symbol. */
    static boolean symbolMatches(String expected, @Nullable String retrieved) {
        if (retrieved == null) {
            return false;
        }
        String wanted = WHITESPACE.matcher(expected).replaceAll("");
        String key = WHITESPACE.matcher(retrieved).replaceAll("");
        return key.equals(wanted) || key.endsWith("." + wanted);
    }
}
