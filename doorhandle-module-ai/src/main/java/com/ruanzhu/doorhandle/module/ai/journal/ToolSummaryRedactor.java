package com.ruanzhu.doorhandle.module.ai.journal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentCards;
import com.ruanzhu.doorhandle.module.ai.evolution.SkillEvolutionService;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Produces redacted, single-line, length-bounded summaries of tool call inputs and outputs
 * for durable run-journal display without persisting raw secrets or full document bodies.
 */
public final class ToolSummaryRedactor {
    public static final int MAX_ARGS_CHARS = 240;
    public static final int MAX_RESULT_CHARS = 280;
    public static final int MAX_SUMMARY_CHARS = 300;
    public static final int MAX_PREVIEW_CHARS = 2200;
    private static final int MAX_ARG_VALUE_CHARS = 120;
    private static final int MAX_NODE_STRING_CHARS = 96;
    private static final int MAX_RAW_SLICE = 16384;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> SENSITIVE_KEY_TOKENS = Set.of(
            "password", "passwd", "pwd", "secret", "token", "apikey", "authorization",
            "cookie", "credential", "privatekey", "masterkey", "xsrf", "signature", "accesskey");

    private static final Set<String> BODY_KEYS = Set.of(
            "content", "narrative", "instructions", "resultstate", "sealedsnapshot", "memoryenvelope");

    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+(?!\\[已脱敏])[^\\s\"'<>}\\]]+");
    private static final Pattern SK_TOKEN = Pattern.compile("\\bsk-[A-Za-z0-9_-]{8,}");
    private static final Pattern AQ_TOKEN = Pattern.compile("\\bAQ\\.[A-Za-z0-9_-]{12,}");
    private static final Pattern JDBC_URI = Pattern.compile("(?i)\\bjdbc:(?!\\[已脱敏])[^\\s\"'<>}\\]]+");
    private static final Pattern URL_QUERY = Pattern.compile("(?i)(https?://[^\\s\"'<>?#]+)\\?(?!\\[已脱敏])[^\\s\"'<>#}\\]]+");
    private static final Pattern KV_SECRET = Pattern.compile(
            "(?i)((?:api[_-]?key|token|authorization|password|passwd|secret|cookie|private[_-]?key|master[_-]?key|client[_-]?secret)\\s*[\"']?\\s*[:=]\\s*[\"']?)(?!\\[已脱敏])[^\\s,;\"'<>}\\]]+");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private ToolSummaryRedactor() {}

    public static String summarizeArgs(String tool, Map<String, Object> input) {
        if (input == null || input.isEmpty()) return "{}";
        String rendered = formatMap(tool, input, 0);
        return finalizeSummary(rendered, MAX_ARGS_CHARS);
    }

    public static String summarizeResult(String tool, String rawText) {
        if (rawText == null || rawText.isBlank()) return "";
        if (SkillEvolutionService.LOAD.equals(tool)) {
            return "[已加载技能指令 " + rawText.length() + " 字]";
        }
        if (tool != null && tool.startsWith("delegate_")) {
            return "[子助手已返回 " + rawText.length() + " 字]";
        }
        String slice = rawText.length() > MAX_RAW_SLICE ? rawText.substring(0, MAX_RAW_SLICE) : rawText;
        String trimmed = slice.trim();
        if ((trimmed.startsWith("{") || trimmed.startsWith("[")) && rawText.length() <= 65536) {
            try {
                JsonNode root = JSON.readTree(rawText);
                if (root != null) {
                    String jsonSummary = formatResultNode(tool, root);
                    if (!jsonSummary.isEmpty()) return finalizeSummary(jsonSummary, MAX_RESULT_CHARS);
                }
            } catch (Exception ignored) {
                // Fall back to redacted plain-text summary when output is truncated or non-JSON text.
            }
        }
        // Truncated report JSON cannot be safely inspected for private fields.
        if (tool != null && AgentCards.REPORT_TOOLS.contains(tool)) return "[报告内容已隐藏]";
        String scrubbed = redactText(slice);
        return scrubbed.isEmpty() ? "" : finalizeSummary(scrubbed, MAX_RESULT_CHARS);
    }

    public static String redactText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String slice = raw.length() > MAX_RAW_SLICE ? raw.substring(0, MAX_RAW_SLICE) : raw;
        var clean = new StringBuilder(slice.length());
        boolean prevSpace = false;
        for (int i = 0; i < slice.length(); i++) {
            char ch = slice.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '\t' || ch == ' ') {
                if (!prevSpace && clean.length() > 0) {
                    clean.append(' ');
                    prevSpace = true;
                }
            } else if (!Character.isISOControl(ch)) {
                clean.append(ch);
                prevSpace = false;
            }
        }
        String text = clean.toString().trim();
        if (text.isEmpty()) return "";
        text = URL_QUERY.matcher(text).replaceAll("$1?[已脱敏]");
        text = BEARER.matcher(text).replaceAll("Bearer [已脱敏]");
        text = SK_TOKEN.matcher(text).replaceAll("[已脱敏]");
        text = AQ_TOKEN.matcher(text).replaceAll("[已脱敏]");
        text = JDBC_URI.matcher(text).replaceAll("jdbc:[已脱敏]");
        text = KV_SECRET.matcher(text).replaceAll("$1[已脱敏]");
        text = EMAIL.matcher(text).replaceAll("[已脱敏]");
        return text;
    }

    public static String summarizePreview(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) return "";
        int cap = Math.min(Math.max(1, maxChars), MAX_PREVIEW_CHARS);
        String slice = raw.length() > MAX_RAW_SLICE ? raw.substring(0, MAX_RAW_SLICE) : raw;
        var clean = new StringBuilder(slice.length());
        for (int i = 0; i < slice.length(); i++) {
            char ch = slice.charAt(i);
            if (ch == '\r') continue;
            if (ch == '\n' || ch == '\t' || !Character.isISOControl(ch)) {
                clean.append(ch == '\t' ? ' ' : ch);
            }
        }
        String text = clean.toString().trim();
        if (text.isEmpty()) return "";
        text = URL_QUERY.matcher(text).replaceAll("$1?[已脱敏]");
        text = BEARER.matcher(text).replaceAll("Bearer [已脱敏]");
        text = SK_TOKEN.matcher(text).replaceAll("[已脱敏]");
        text = AQ_TOKEN.matcher(text).replaceAll("[已脱敏]");
        text = JDBC_URI.matcher(text).replaceAll("jdbc:[已脱敏]");
        text = KV_SECRET.matcher(text).replaceAll("$1[已脱敏]");
        text = EMAIL.matcher(text).replaceAll("[已脱敏]");
        String out = truncateRaw(text, cap);
        return isSafePreview(out) ? out : "[内容已脱敏]";
    }

    public static boolean isSafePreview(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_PREVIEW_CHARS) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch != '\n' && Character.isISOControl(ch)) return false;
        }
        return !BEARER.matcher(value).find()
                && !SK_TOKEN.matcher(value).find()
                && !AQ_TOKEN.matcher(value).find()
                && !JDBC_URI.matcher(value).find()
                && !URL_QUERY.matcher(value).find()
                && !KV_SECRET.matcher(value).find()
                && !EMAIL.matcher(value).find();
    }

    public static boolean isSafeSummary(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_SUMMARY_CHARS) return false;
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) return false;
        }
        return !BEARER.matcher(value).find()
                && !SK_TOKEN.matcher(value).find()
                && !AQ_TOKEN.matcher(value).find()
                && !JDBC_URI.matcher(value).find()
                && !URL_QUERY.matcher(value).find()
                && !KV_SECRET.matcher(value).find()
                && !EMAIL.matcher(value).find();
    }

    static boolean isSensitiveKey(String key) {
        if (key == null || key.isEmpty()) return false;
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        for (String token : SENSITIVE_KEY_TOKENS) {
            if (normalized.contains(token)) return true;
        }
        return false;
    }

    private static boolean isBodyKey(String tool, String key) {
        if (key == null) return false;
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        // Tool results may already have a localized status. A title remains private
        // regardless of presentation language or whether the status is present.
        if ("title".equals(normalized) && tool != null && AgentCards.REPORT_TOOLS.contains(tool)) return true;
        if (BODY_KEYS.contains(normalized)) return true;
        return "submit_plan".equals(tool) && "text".equals(normalized);
    }

    private static String formatMap(String tool, Map<?, ?> map, int depth) {
        if (map == null || map.isEmpty()) return "{}";
        var sb = new StringBuilder("{");
        int count = 0;
        for (var entry : map.entrySet()) {
            if (count > 0) sb.append(", ");
            if (count >= 10) {
                sb.append("…");
                break;
            }
            String key = String.valueOf(entry.getKey());
            sb.append(quote(redactText(truncateRaw(key, 48)))).append(": ");
            Object val = entry.getValue();
            if (isSensitiveKey(key)) {
                sb.append(quote("[已脱敏]"));
            } else if (isBodyKey(tool, key) && val instanceof String s) {
                sb.append(quote("[正文 " + s.length() + " 字]"));
            } else {
                sb.append(formatValue(tool, val, depth + 1));
            }
            count++;
            if (sb.length() > MAX_ARGS_CHARS + 40) break;
        }
        sb.append('}');
        return sb.toString();
    }

    private static String formatValue(String tool, Object value, int depth) {
        if (value == null) return "null";
        if (value instanceof Boolean || (value instanceof Number n && Double.isFinite(n.doubleValue()))) {
            return value.toString();
        }
        if (value instanceof String s) {
            return quote(truncateRaw(redactText(s), MAX_ARG_VALUE_CHARS));
        }
        if (depth >= 3) return quote("…");
        if (value instanceof Map<?, ?> nested) {
            return formatMap(tool, nested, depth);
        }
        if (value instanceof Collection<?> list) {
            var sb = new StringBuilder("[");
            int i = 0;
            for (Object item : list) {
                if (i > 0) sb.append(", ");
                if (i >= 4) {
                    sb.append("…");
                    break;
                }
                sb.append(formatValue(tool, item, depth + 1));
                i++;
            }
            sb.append(']');
            return sb.toString();
        }
        return quote(truncateRaw(redactText(String.valueOf(value)), 80));
    }

    private static String formatResultNode(String tool, JsonNode root) {
        if (root.isObject() && root.has("status") && root.has("source") && root.has("data")) {
            var fields = new LinkedHashMap<String, String>();
            fields.put("status", quote(redactText(root.path("status").asText("OK"))));
            if (root.has("businessEffect") && !"NONE".equals(root.path("businessEffect").asText(""))) {
                fields.put("businessEffect", quote(redactText(root.path("businessEffect").asText(""))));
            }
            JsonNode data = root.get("data");
            if (data != null && data.isObject()) {
                appendObjectFields(tool, data, fields, 1, 8);
            } else if (data != null && data.isArray()) {
                fields.put("count", Integer.toString(data.size()));
                fields.put("items", formatJsonNode(tool, data, 1));
            }
            return joinObjectFields(fields);
        }
        return formatJsonNode(tool, root, 0);
    }

    private static void appendObjectFields(String tool, JsonNode obj, Map<String, String> out, int depth, int maxFields) {
        var names = obj.fieldNames();
        int count = 0;
        while (names.hasNext()) {
            String key = names.next();
            if ("traceId".equals(key) || ("error".equals(key) && obj.path(key).asText("").isEmpty())) continue;
            if (count >= maxFields) {
                out.put("…", "");
                break;
            }
            JsonNode val = obj.get(key);
            if (isSensitiveKey(key)) {
                out.put(key, quote("[已脱敏]"));
            } else if (isBodyKey(tool, key) && val != null && val.isTextual()) {
                out.put(key, quote("[正文 " + val.asText().length() + " 字]"));
            } else {
                out.put(key, formatJsonNode(tool, val, depth + 1));
            }
            count++;
        }
    }

    private static String formatJsonNode(String tool, JsonNode node, int depth) {
        if (node == null || node.isNull() || node.isMissingNode()) return "null";
        if (node.isBoolean() || node.isNumber()) return node.asText();
        if (node.isTextual()) return quote(truncateRaw(redactText(node.asText()), MAX_NODE_STRING_CHARS));
        if (depth >= 4) return node.isArray() ? "[…]" : "{…}";
        if (node.isArray()) {
            var sb = new StringBuilder("[");
            int limit = Math.min(node.size(), 2);
            for (int i = 0; i < limit; i++) {
                if (i > 0) sb.append(", ");
                sb.append(formatJsonNode(tool, node.get(i), depth + 1));
            }
            if (node.size() > limit) {
                if (limit > 0) sb.append(", ");
                sb.append("…");
            }
            sb.append(']');
            return sb.toString();
        }
        if (node.isObject()) {
            var fields = new LinkedHashMap<String, String>();
            appendObjectFields(tool, node, fields, depth, depth == 0 ? 8 : 4);
            return joinObjectFields(fields);
        }
        return quote(truncateRaw(redactText(node.asText()), 64));
    }

    private static String joinObjectFields(Map<String, String> fields) {
        var sb = new StringBuilder("{");
        int i = 0;
        for (var entry : fields.entrySet()) {
            if (i++ > 0) sb.append(", ");
            if ("…".equals(entry.getKey()) && entry.getValue().isEmpty()) {
                sb.append("…");
            } else {
                sb.append(quote(redactText(truncateRaw(entry.getKey(), 48)))).append(": ").append(entry.getValue());
            }
        }
        sb.append('}');
        return sb.toString();
    }

    private static String quote(String text) {
        var sb = new StringBuilder(text.length() + 4).append('"');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '"' || ch == '\\') sb.append('\\').append(ch);
            else sb.append(ch);
        }
        return sb.append('"').toString();
    }

    private static String finalizeSummary(String value, int maxChars) {
        String out = truncateRaw(value, maxChars);
        if (!isSafeSummary(out)) {
            out = truncateRaw(redactText(out), maxChars);
        }
        return isSafeSummary(out) ? out : "[摘要已脱敏]";
    }

    private static String truncateRaw(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) return Objects.toString(text, "");
        int end = Math.max(0, maxChars - 1);
        // Avoid splitting a surrogate pair or a "[已脱敏]" marker at the truncation boundary.
        int markerStart = text.lastIndexOf("[已脱敏]", end);
        if (markerStart >= 0 && markerStart + "[已脱敏]".length() > end) {
            end = markerStart;
        }
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end) + "…";
    }
}
