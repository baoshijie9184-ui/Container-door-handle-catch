package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.model.GenerateOptions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Per-model supervisor-configured thinking/reasoning policy.
 * Translated safely by each provider adapter so incompatible formats never leak across providers.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModelThinkingPolicy(
        String mode,
        Boolean includeThoughts,
        String paramName,
        String paramValue) {

    public static final Set<String> MODES = Set.of("AUTO", "OFF", "MINIMAL", "LOW", "MEDIUM", "HIGH", "XHIGH", "CUSTOM");
    private static final Set<String> FORBIDDEN_PARAM_ROOTS = Set.of(
            "api_key", "apikey", "authorization", "model", "messages", "contents", "input", "tools", "stream");
    private static final ObjectMapper JSON = new ObjectMapper();

    @JsonIgnore
    public String normalizedMode() {
        if (mode == null || mode.isBlank()) return "AUTO";
        return mode.trim().toUpperCase(Locale.ROOT);
    }

    @JsonIgnore
    public boolean isAuto() {
        return "AUTO".equals(normalizedMode());
    }

    public ModelThinkingPolicy normalized() {
        String resolvedMode = normalizedMode();
        String trimmedName = paramName == null || paramName.isBlank() ? null : paramName.trim();
        String trimmedValue = paramValue == null || paramValue.isBlank() ? null : paramValue.trim();
        if ("AUTO".equals(resolvedMode) && includeThoughts == null && trimmedName == null && trimmedValue == null) {
            return null;
        }
        if (!"CUSTOM".equals(resolvedMode)) {
            trimmedName = null;
            trimmedValue = null;
        }
        return new ModelThinkingPolicy(resolvedMode, includeThoughts, trimmedName, trimmedValue);
    }

    public void validate() {
        String resolvedMode = normalizedMode();
        if (!MODES.contains(resolvedMode)) {
            throw new IllegalArgumentException("模型思考程度无效，仅支持 AUTO/OFF/MINIMAL/LOW/MEDIUM/HIGH/XHIGH/CUSTOM");
        }
        if ("CUSTOM".equals(resolvedMode)) {
            if (paramName == null || paramName.isBlank()) {
                throw new IllegalArgumentException("自定义思考参数需要填写参数名");
            }
            String key = paramName.trim();
            if (!key.matches("[A-Za-z][A-Za-z0-9_.-]{0,63}")) {
                throw new IllegalArgumentException("自定义思考参数名格式无效");
            }
            String[] segments = key.split("\\.");
            if (segments.length > 3) {
                throw new IllegalArgumentException("自定义思考参数层级最多支持 3 层");
            }
            for (String segment : segments) {
                if (segment.isBlank()) throw new IllegalArgumentException("自定义思考参数名格式无效");
            }
            if (FORBIDDEN_PARAM_ROOTS.contains(segments[0].toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("自定义思考参数不能覆盖核心协议字段：" + segments[0]);
            }
            if (paramValue == null || paramValue.isBlank() || paramValue.length() > 512
                    || paramValue.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
                throw new IllegalArgumentException("自定义思考参数值格式无效");
            }
        }
    }

    /** Safely parse a custom string value into Boolean, Long, Double, JSON Map/List, or plain String. */
    public static Object parseParamValue(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if ("true".equalsIgnoreCase(trimmed)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(trimmed)) return Boolean.FALSE;
        if (trimmed.matches("-?[0-9]{1,12}")) {
            try { return Long.parseLong(trimmed); } catch (NumberFormatException ignored) { }
        }
        if (trimmed.matches("-?[0-9]+\\.[0-9]+")) {
            try { return Double.parseDouble(trimmed); } catch (NumberFormatException ignored) { }
        }
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            try { return JSON.readValue(trimmed, Object.class); } catch (Exception ignored) { }
        }
        return trimmed;
    }

    /** Apply this policy to an OpenAI-compatible Chat Completions request builder (DashScope, Kimi, GLM, etc.). */
    public void applyToOpenAiChatOptions(GenerateOptions.Builder builder, String providerKey, String modelName) {
        String resolvedMode = normalizedMode();
        boolean isDashscope = "dashscope".equalsIgnoreCase(providerKey)
                || (modelName != null && modelName.toLowerCase(Locale.ROOT).startsWith("qwen"));
        if ("AUTO".equals(resolvedMode)) {
            return;
        }
        if ("CUSTOM".equals(resolvedMode)) {
            applyCustomBodyParam(builder, paramName, parseParamValue(paramValue));
            return;
        }
        if (isDashscope) {
            if ("OFF".equals(resolvedMode) || "MINIMAL".equals(resolvedMode)) {
                builder.additionalBodyParam("enable_thinking", false);
            } else {
                builder.additionalBodyParam("enable_thinking", true);
                int budget = switch (resolvedMode) {
                    case "LOW" -> 1024;
                    case "MEDIUM" -> 4096;
                    case "HIGH" -> 16384;
                    case "XHIGH" -> 32768;
                    default -> 2048;
                };
                builder.additionalBodyParam("thinking_budget", budget);
            }
            return;
        }
        String effort = switch (resolvedMode) {
            case "OFF" -> "none";
            case "MINIMAL" -> "minimal";
            case "LOW" -> "low";
            case "MEDIUM" -> "medium";
            case "HIGH" -> "high";
            case "XHIGH" -> "xhigh";
            default -> null;
        };
        if (effort != null) {
            builder.additionalBodyParam("reasoning_effort", effort);
        }
    }

    /** Apply this policy to OpenAI Responses API options. */
    public void applyToOpenAiResponsesOptions(GenerateOptions.Builder builder) {
        String resolvedMode = normalizedMode();
        if ("AUTO".equals(resolvedMode)) return;
        if ("CUSTOM".equals(resolvedMode)) {
            if (paramName == null || paramValue == null) return;
            String key = paramName.trim();
            if ("reasoning.effort".equalsIgnoreCase(key) || "reasoningEffort".equalsIgnoreCase(key) || "effort".equalsIgnoreCase(key)) {
                builder.reasoningEffort(paramValue.trim().toLowerCase(Locale.ROOT));
            } else {
                builder.additionalBodyParam(key, parseParamValue(paramValue));
            }
            return;
        }
        if ("OFF".equals(resolvedMode)) return;
        String effort = switch (resolvedMode) {
            case "MINIMAL" -> "minimal";
            case "LOW" -> "low";
            case "MEDIUM" -> "medium";
            case "HIGH" -> "high";
            case "XHIGH" -> "xhigh";
            default -> null;
        };
        if (effort != null) {
            builder.reasoningEffort(effort);
        }
    }

    /** Resolve boolean enableThinking for DeepSeek native ModelRegistry calls. */
    public boolean resolveDeepSeekThinking(boolean defaultEnabled) {
        String resolvedMode = normalizedMode();
        if ("AUTO".equals(resolvedMode)) return defaultEnabled;
        if ("OFF".equals(resolvedMode) || "MINIMAL".equals(resolvedMode)) return false;
        if ("CUSTOM".equals(resolvedMode)) {
            Object parsed = parseParamValue(paramValue);
            return parsed instanceof Boolean b ? b : defaultEnabled;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static void applyCustomBodyParam(GenerateOptions.Builder builder, String dottedName, Object value) {
        if (dottedName == null || dottedName.isBlank()) return;
        String[] parts = dottedName.trim().split("\\.");
        if (parts.length == 1) {
            builder.additionalBodyParam(parts[0], value);
            return;
        }
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> cursor = root;
        for (int i = 1; i < parts.length - 1; i++) {
            Map<String, Object> next = new LinkedHashMap<>();
            cursor.put(parts[i], next);
            cursor = next;
        }
        cursor.put(parts[parts.length - 1], value);
        builder.additionalBodyParam(parts[0], root);
    }

    /** Summary text for audit logs without any sensitive values. */
    public String summaryLabel() {
        String resolvedMode = normalizedMode();
        if ("CUSTOM".equals(resolvedMode) && paramName != null) {
            return "CUSTOM(" + paramName + ")";
        }
        return includeThoughts == null ? resolvedMode : resolvedMode + "(thoughts=" + includeThoughts + ")";
    }
}
