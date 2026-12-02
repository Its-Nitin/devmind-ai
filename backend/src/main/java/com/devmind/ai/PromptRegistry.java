package com.devmind.ai;

import java.util.Map;
import java.util.Set;

/**
 * The versioned prompt templates in {@code resources/prompts} (AI-1), loaded and checked at startup. Each template is
 * a pair of files, {@code <id>.v<version>.system.st} and {@code <id>.v<version>.user.st}.
 *
 * <p>Templates use {@code {{name}}} for a value and {@code {{#name}}...{{/name}}} for a section: a list of maps
 * repeats the section once per map, and a non-empty string or {@code true} renders it once. Rendering is strict:
 * a variable the template needs but isn't given, or one given that the template never uses, fails.
 *
 * <p>Every substituted value has {@code <evidence} and {@code </evidence} tags neutralized, so neither repository
 * content nor the user's question can open or close an evidence block (AI-6).
 */
public interface PromptRegistry {

    /**
     * Renders both messages of {@code ref}.
     *
     * @param vars values by name: strings, numbers, booleans, or lists of such maps for sections
     * @throws IllegalArgumentException for an unknown template, a missing or unused variable, or a value of the wrong
     *     type
     */
    RenderedPrompt render(PromptRef ref, Map<String, ?> vars);

    /** Every template found at startup. */
    Set<PromptRef> templates();
}
