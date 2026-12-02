package com.devmind.ai;

import org.jspecify.annotations.Nullable;

/**
 * Tokens one logical chat call used. A count is null when the provider didn't report it, or when no response arrived.
 *
 * @param inputTokens prompt tokens
 * @param outputTokens generated tokens
 */
public record Usage(@Nullable Integer inputTokens, @Nullable Integer outputTokens) {

    /** No response, so nothing is known. */
    public static final Usage UNKNOWN = new Usage(null, null);

    public Usage {
        if ((inputTokens != null && inputTokens < 0) || (outputTokens != null && outputTokens < 0)) {
            throw new IllegalArgumentException("token counts can't be negative");
        }
    }

    /** The sum per direction; a count stays known if either side knows it (a repair call adds its tokens, AI-2). */
    public Usage plus(Usage other) {
        return new Usage(sum(inputTokens, other.inputTokens), sum(outputTokens, other.outputTokens));
    }

    private static @Nullable Integer sum(@Nullable Integer left, @Nullable Integer right) {
        if (left == null) {
            return right;
        }
        return right == null ? left : left + right;
    }
}
