package com.devmind.impact.internal.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * What an analysis's result depends on besides its two revisions (M5 step 9): the {@code devmind.impact} settings and
 * the prompt version. Stored with each analysis, and hashed into the job's idempotency key, so a changed setting gets
 * a new analysis while an unchanged one returns the existing analysis.
 *
 * @param json the config as JSON, in a fixed key order
 * @param hash the first 16 hex characters of its SHA-256
 */
record AnalysisConfig(String json, String hash) {

    private static final int HASH_CHARS = 16;

    static AnalysisConfig of(ImpactProperties properties, JsonMapper mapper) {
        ImpactProperties.Risk risk = properties.risk();
        Map<String, Object> riskConfig = new LinkedHashMap<>();
        riskConfig.put("prompt", RiskAnalyst.PROMPT.id() + ".v" + RiskAnalyst.PROMPT.version());
        riskConfig.put("maxOutputTokens", risk.maxOutputTokens());
        riskConfig.put("temperature", risk.temperature());
        riskConfig.put("timeout", risk.timeout().toString());
        riskConfig.put("contextBudgetTokens", risk.contextBudgetTokens());
        riskConfig.put("diffContextLines", risk.diffContextLines());
        riskConfig.put("maxBlockLines", risk.maxBlockLines());

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("traversalDepth", properties.traversalDepth());
        config.put("maxSeeds", properties.maxSeeds());
        config.put("maxImpacted", properties.maxImpacted());
        config.put("apiCallersHigh", properties.apiCallersHigh());
        config.put("blastRadius", properties.blastRadius());
        config.put("risk", riskConfig);
        String json = mapper.writeValueAsString(config);
        return new AnalysisConfig(json, sha256(json).substring(0, HASH_CHARS));
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
