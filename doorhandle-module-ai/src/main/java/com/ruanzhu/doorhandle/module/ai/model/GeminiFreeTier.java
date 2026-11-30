package com.ruanzhu.doorhandle.module.ai.model;

import java.util.Set;

/** These explicitly registered Gemini API models are shared by all active staff without a local quota. */
final class GeminiFreeTier {
    private static final Set<String> SHARED_MODELS = Set.of(
            "gemini:gemini-4-hydrogen", "gemini:gemini-3.5-flash-lite", "gemini:gemini-3.1-flash-lite");

    static boolean shared(String modelId) {
        return modelId != null && SHARED_MODELS.contains(modelId);
    }

    private GeminiFreeTier() {}
}
