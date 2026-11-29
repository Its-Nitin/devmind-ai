package com.devmind.evaluation.internal.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lines {@code start..end} of a file, 1-based and inclusive (architecture §4.2).
 *
 * @param start at least 1
 * @param end at least {@code start}
 */
public record LineRange(int start, int end) {

    private static final Pattern FORMAT = Pattern.compile("(\\d{1,7})(?:-(\\d{1,7}))?");

    /** @throws IllegalArgumentException unless {@code 1 <= start <= end} */
    public LineRange {
        if (start < 1 || end < start) {
            throw new IllegalArgumentException("lines must be 1-based and in order: " + start + "-" + end);
        }
    }

    /**
     * Parses {@code "start-end"} or a single {@code "line"}.
     *
     * @throws IllegalArgumentException if the text has another form or the range is invalid
     */
    public static LineRange parse(String text) {
        Matcher matcher = FORMAT.matcher(text.strip());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("lines must look like 12-20 or 12, not '" + text + "'");
        }
        int start = Integer.parseInt(matcher.group(1));
        String end = matcher.group(2);
        return new LineRange(start, end == null ? start : Integer.parseInt(end));
    }

    /** Whether this range and {@code start..end} share at least one line. */
    public boolean overlaps(int otherStart, int otherEnd) {
        return otherStart <= end && otherEnd >= start;
    }
}
