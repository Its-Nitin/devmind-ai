package com.devmind.ai;

import java.util.regex.Pattern;

/**
 * A versioned prompt template, {@code resources/prompts/<id>.v<version>.*} (AI-1). Recorded with every chat call
 * (AI-2), so reports can tell which prompt produced an answer.
 *
 * @param id the template name, e.g. {@code qa-answer}
 * @param version the template version, from 1
 */
public record PromptRef(String id, int version) {

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    public PromptRef {
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("prompt id must be lower-case letters, digits and dashes");
        }
        if (version < 1) {
            throw new IllegalArgumentException("prompt version must be at least 1");
        }
    }
}
