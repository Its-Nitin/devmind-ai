package com.devmind.ai.internal.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;

/**
 * {@code devmind.ai.response-cache.*}: the evaluation response cache (ADR-0006), bound only in the {@code eval}
 * profile, so no other profile can replay or store model output. Defaults are in {@code application-eval.yaml}.
 *
 * @param mode whether cached answers are read, and new ones written
 * @param directory where entries go, one JSON file per key; git-ignored ({@code evaluation/.cache/llm}). Bound as
 *     text, like the evaluation paths: Spring's resource loader rejects a relative path that climbs out of the working
 *     directory
 */
@Profile("eval")
@Validated
@ConfigurationProperties("devmind.ai.response-cache")
record ResponseCacheProperties(@NotNull Mode mode, @NotBlank String directory) {

    Path directoryPath() {
        return Path.of(directory);
    }

    /** How a run uses the cache. */
    enum Mode {
        /** Every call goes to the model; nothing is read or written. */
        OFF,
        /** Hits are replayed; misses call the model and aren't stored. */
        READ_ONLY,
        /** Hits are replayed; misses call the model and are stored. */
        READ_WRITE
    }
}
