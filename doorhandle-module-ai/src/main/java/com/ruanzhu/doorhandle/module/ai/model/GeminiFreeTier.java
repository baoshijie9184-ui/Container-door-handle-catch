package com.ruanzhu.doorhandle.module.ai.model;

import java.util.List;

/** These explicitly registered Gemini API models are shared by all active staff without a local quota. */
final class GeminiFreeTier {
    static final List<String> MODELS = List.of(
            "gemini:gemini-3.5-flash-lite", "gemini:gemini-3.1-flash-lite", "gemini:gemini-4-hydrogen");

    static boolean shared(String modelId) {
        return modelId != null && MODELS.contains(modelId);
    }

    private GeminiFreeTier() {}
}
