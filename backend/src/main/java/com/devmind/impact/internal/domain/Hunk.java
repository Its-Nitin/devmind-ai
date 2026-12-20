package com.devmind.impact.internal.domain;

/**
 * One edit between the base and head content of a file, in unified-diff terms: 1-based start lines and line counts.
 * A side with a count of 0 has nothing there, and its start is the line <em>after which</em> the other side's lines
 * were added or removed (0 at the top of the file).
 */
public record Hunk(int baseStart, int baseCount, int headStart, int headCount) {

    /** @throws IllegalArgumentException if a start or count is negative, or both counts are 0 */
    public Hunk {
        if (baseStart < 0 || baseCount < 0 || headStart < 0 || headCount < 0) {
            throw new IllegalArgumentException("negative hunk bound");
        }
        if (baseCount == 0 && headCount == 0) {
            throw new IllegalArgumentException("empty hunk");
        }
    }

    /** Returns whether the hunk only removes lines: nothing in head. */
    public boolean deletionOnly() {
        return headCount == 0;
    }

    /** The last head line of the hunk; only meaningful unless {@link #deletionOnly()}. */
    public int headEnd() {
        return headStart + headCount - 1;
    }
}
