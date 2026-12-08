package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;
import com.google.genai.types.ThinkingLevel;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.extensions.model.gemini.formatter.GeminiChatFormatter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Retain native signatures, adapt transferred tool steps, and apply per-model Gemini thinking configuration. */
final class GeminiHistoryFormatter extends GeminiChatFormatter {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String modelName;
    private final ModelThinkingPolicy thinkingPolicy;

    GeminiHistoryFormatter() {
        this("", null);
    }

    GeminiHistoryFormatter(String modelName) {
        this(modelName, null);
    }

    GeminiHistoryFormatter(String modelName, ModelThinkingPolicy thinkingPolicy) {
        this.modelName = modelName == null ? "" : modelName;
        this.thinkingPolicy = thinkingPolicy;
    }

    @Override
    public void applyOptions(
            GenerateContentConfig.Builder configBuilder,
            GenerateOptions options,
            GenerateOptions defaultOptions) {
        super.applyOptions(configBuilder, options, defaultOptions);
        if (hasExplicitThinkingBudget(options) || hasExplicitThinkingBudget(defaultOptions)) {
            return;
        }
        resolveThinkingConfig(modelName, thinkingPolicy).ifPresent(configBuilder::thinkingConfig);
    }

    static Optional<ThinkingConfig> resolveThinkingConfig(String modelName, ModelThinkingPolicy policy) {
        if (policy == null || policy.isAuto()) {
            Optional<ThinkingConfig> base = defaultThinkingConfig(modelName);
            if (policy != null && policy.includeThoughts() != null && base.isPresent()) {
                ThinkingConfig current = base.get();
                ThinkingConfig.Builder builder = ThinkingConfig.builder().includeThoughts(policy.includeThoughts());
                current.thinkingLevel().ifPresent(builder::thinkingLevel);
                current.thinkingBudget().ifPresent(builder::thinkingBudget);
                return Optional.of(builder.build());
            }
            return base;
        }
        String normalized = normalizeModelName(modelName);
        String mode = policy.normalizedMode();
        if ("CUSTOM".equals(mode)) {
            return buildCustomThinkingConfig(policy);
        }
        if ("OFF".equals(mode)) {
            if (normalized.startsWith("gemini-4-")) {
                // Gemini 4 models cannot disable thinking; map OFF to the lowest supported level (LOW).
                return Optional.of(ThinkingConfig.builder()
                        .thinkingLevel(ThinkingLevel.Known.LOW)
                        .includeThoughts(Boolean.TRUE.equals(policy.includeThoughts()))
                        .build());
            }
            if (normalized.startsWith("gemini-3") && !normalized.contains("-image") && !normalized.contains("-tts")) {
                return Optional.of(ThinkingConfig.builder()
                        .thinkingLevel(normalized.contains("pro") || normalized.startsWith("gemini-3.8-flash")
                                ? ThinkingLevel.Known.LOW : ThinkingLevel.Known.MINIMAL)
                        .includeThoughts(Boolean.TRUE.equals(policy.includeThoughts()))
                        .build());
            }
            if (normalized.startsWith("gemini-2.5-")) {
                return Optional.of(ThinkingConfig.builder().thinkingBudget(0).build());
            }
            return Optional.empty();
        }
        boolean include = policy.includeThoughts() != null ? policy.includeThoughts() : true;
        ThinkingConfig.Builder builder = ThinkingConfig.builder().includeThoughts(include);
        switch (mode) {
            case "MINIMAL" -> builder.thinkingLevel(ThinkingLevel.Known.MINIMAL);
            case "LOW" -> builder.thinkingLevel(ThinkingLevel.Known.LOW);
            case "MEDIUM" -> builder.thinkingLevel(ThinkingLevel.Known.MEDIUM);
            case "HIGH" -> builder.thinkingLevel(ThinkingLevel.Known.HIGH);
            case "XHIGH" -> builder.thinkingLevel("XHIGH");
            default -> { return defaultThinkingConfig(modelName); }
        }
        return Optional.of(builder.build());
    }

    private static Optional<ThinkingConfig> buildCustomThinkingConfig(ModelThinkingPolicy policy) {
        if (policy.paramName() == null || policy.paramValue() == null) return Optional.empty();
        String key = policy.paramName().trim();
        if (key.startsWith("thinkingConfig.")) key = key.substring("thinkingConfig.".length());
        if (key.startsWith("thinking_config.")) key = key.substring("thinking_config.".length());
        Object parsed = ModelThinkingPolicy.parseParamValue(policy.paramValue());
        ThinkingConfig.Builder builder = ThinkingConfig.builder();
        boolean touched = false;
        if (policy.includeThoughts() != null) {
            builder.includeThoughts(policy.includeThoughts());
            touched = true;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        if ("thinkinglevel".equals(lower) || "thinking_level".equals(lower)) {
            builder.thinkingLevel(String.valueOf(parsed).trim().toUpperCase(Locale.ROOT));
            touched = true;
        } else if ("thinkingbudget".equals(lower) || "thinking_budget".equals(lower)) {
            if (parsed instanceof Number n) {
                builder.thinkingBudget(n.intValue());
                touched = true;
            }
        } else if ("includethoughts".equals(lower) || "include_thoughts".equals(lower)) {
            if (parsed instanceof Boolean b) {
                builder.includeThoughts(b);
                touched = true;
            }
        } else if (("thinkingconfig".equals(lower) || "thinking_config".equals(lower)) && parsed instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                String sub = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                Object val = entry.getValue();
                if (("thinkinglevel".equals(sub) || "thinking_level".equals(sub)) && val != null) {
                    builder.thinkingLevel(String.valueOf(val).trim().toUpperCase(Locale.ROOT));
                    touched = true;
                } else if (("thinkingbudget".equals(sub) || "thinking_budget".equals(sub)) && val instanceof Number n) {
                    builder.thinkingBudget(n.intValue());
                    touched = true;
                } else if (("includethoughts".equals(sub) || "include_thoughts".equals(sub)) && val instanceof Boolean b) {
                    builder.includeThoughts(b);
                    touched = true;
                }
            }
        }
        return touched ? Optional.of(builder.build()) : Optional.empty();
    }

    private static String normalizeModelName(String modelName) {
        if (modelName == null) return "";
        String normalized = modelName.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("models/")) {
            normalized = normalized.substring("models/".length());
        }
        return normalized;
    }

    static Optional<ThinkingConfig> defaultThinkingConfig(String modelName) {
        if (modelName == null || modelName.isBlank()) return Optional.empty();
        String normalized = normalizeModelName(modelName);
        // Keep flash-lite (already defaults to minimal) and non-chat variants untouched.
        if (normalized.contains("-image") || normalized.contains("-tts") || normalized.contains("-live")
                || normalized.contains("flash-lite")) {
            return Optional.empty();
        }
        boolean highOrMediumDefault = normalized.startsWith("gemini-4-")
                || normalized.startsWith("gemini-3.8-flash")
                || normalized.startsWith("gemini-3.6-flash")
                || normalized.startsWith("gemini-3-flash")
                || normalized.startsWith("gemini-3-pro")
                || normalized.startsWith("gemini-3.1-pro");
        if (!highOrMediumDefault) return Optional.empty();
        return Optional.of(ThinkingConfig.builder()
                .thinkingLevel(ThinkingLevel.Known.LOW)
                .includeThoughts(true)
                .build());
    }

    private static boolean hasExplicitThinkingBudget(GenerateOptions options) {
        return options != null && options.getThinkingBudget() != null;
    }
    @Override
    protected List<Content> doFormat(List<Msg> messages) {
        List<Content> source = super.doFormat(messages);
        int currentTurn = source.size();
        while (currentTurn > 0) {
            Content item = source.get(currentTurn - 1);
            if ("user".equals(item.role().orElse("")) && !onlyToolResults(item)) break;
            currentTurn--;
        }
        var history = new ArrayList<Content>(source.size());
        for (int i = 0; i < source.size(); i++) {
            Content item = source.get(i);
            if (onlyToolResults(item) && !history.isEmpty() && onlyToolResults(history.get(history.size() - 1))) {
                // The API expects all results of a parallel call in one user message, in their original order.
                Content previous = history.get(history.size() - 1);
                var parts = new ArrayList<>(previous.parts().orElseThrow());
                parts.addAll(item.parts().orElseThrow());
                history.set(history.size() - 1, previous.toBuilder().parts(parts).build());
            } else {
                history.add(i >= currentTurn ? withTransferredCall(item) : item);
            }
        }
        return history;
    }

    private static boolean onlyToolResults(Content item) {
        List<Part> parts = item.parts().orElse(List.of());
        return "user".equals(item.role().orElse("")) && !parts.isEmpty()
                && parts.stream().allMatch(part -> part.functionResponse().isPresent());
    }

    private static Content withTransferredCall(Content item) {
        if (!"model".equals(item.role().orElse(""))) return item;
        List<Part> parts = item.parts().orElse(List.of());
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.functionCall().isEmpty()) continue;
            if (part.thoughtSignature().isPresent()) return item;
            // Google's cross-provider history marker applies only to the first call of a tool step.
            var copy = new ArrayList<>(parts);
            copy.set(i, part.toBuilder().thoughtSignature("skip_thought_signature_validator"
                    .getBytes(StandardCharsets.UTF_8)).build());
            return item.toBuilder().parts(copy).build();
        }
        return item;
    }
}
