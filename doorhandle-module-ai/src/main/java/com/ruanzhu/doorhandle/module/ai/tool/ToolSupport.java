package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.ToolResultBlock;
import java.math.BigDecimal;
import java.util.*;

/** Shared parameter parsing, schema helpers and JSON receipts for business domain tools. */
final class ToolSupport {
    private ToolSupport() {}

    static Map<String, Object> integerSchema(int min, int max, int fallback) {
        return Map.of("type", "integer", "minimum", min, "maximum", max, "default", fallback);
    }

    static Map<String, Object> schema(Map<String, Object> props, List<String> required) {
        return Map.of("type", "object", "properties", props, "required", required, "additionalProperties", false);
    }

    @SuppressWarnings("unchecked")
    static void checkAllowedKeys(Map<String, Object> schema, Map<String, Object> input) {
        var allowed = ((Map<String, Object>) schema.get("properties")).keySet();
        if (!allowed.containsAll(input.keySet())) throw new IllegalArgumentException("工具参数不在白名单中");
    }

    static ToolResultBlock ok(ObjectMapper json, String source, Object data, boolean readOnly, String readMsg, String writeMsg) throws Exception {
        return ToolResultBlock.text(json.writeValueAsString(Map.of(
                "data", data,
                "source", source,
                "status", "OK",
                "businessExecuted", !readOnly,
                "message", readOnly ? readMsg : writeMsg)));
    }

    static String string(Map<String, Object> input, String key) {
        Object value = input.get(key);
        if (!(value instanceof String text) || text.isBlank() || text.length() > 1000) {
            throw new IllegalArgumentException(key + " 必填");
        }
        return text.trim();
    }

    static String optionalString(Map<String, Object> input, String key, String fallback) {
        if (!input.containsKey(key) || input.get(key) == null) return fallback;
        Object value = input.get(key);
        if (!(value instanceof String text)) throw new IllegalArgumentException(key + " 必须为字符串");
        String trimmed = text.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    static String option(Map<String, Object> input, String key, String fallback) {
        String value = optionalString(input, key, fallback);
        return value == null ? fallback : value;
    }

    static int number(Map<String, Object> input, String key, int fallback) {
        if (!input.containsKey(key) || input.get(key) == null) return fallback;
        return intInRange(input, key, 1, 100000);
    }

    static int intInRange(Map<String, Object> input, String key, int min, int max) {
        Object value = input.get(key);
        if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() != n.intValue()) {
            throw new IllegalArgumentException(key + " 必须为整数");
        }
        int result = n.intValue();
        if (result < min || result > max) throw new IllegalArgumentException(key + " 必须在 " + min + " 至 " + max + " 之间");
        return result;
    }

    static Integer optionalInteger(Map<String, Object> input, String key, int min, int max) {
        if (!input.containsKey(key) || input.get(key) == null) return null;
        return intInRange(input, key, min, max);
    }

    static Double optionalDouble(Map<String, Object> input, String key, double min, double max) {
        if (!input.containsKey(key) || input.get(key) == null) return null;
        Object value = input.get(key);
        if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue())) {
            throw new IllegalArgumentException(key + " 必须为数字");
        }
        double result = n.doubleValue();
        if (result < min || result > max) throw new IllegalArgumentException(key + " 必须在 " + min + " 至 " + max + " 之间");
        return result;
    }

    static BigDecimal optionalBigDecimal(Map<String, Object> input, String key, double min, double max) {
        Double d = optionalDouble(input, key, min, max);
        return d == null ? null : BigDecimal.valueOf(d);
    }

    static boolean optionalBoolean(Map<String, Object> input, String key, boolean fallback) {
        if (!input.containsKey(key) || input.get(key) == null) return fallback;
        if (!(input.get(key) instanceof Boolean b)) throw new IllegalArgumentException(key + " 必须为布尔值");
        return b;
    }

    static Boolean optionalNullableBoolean(Map<String, Object> input, String key) {
        if (!input.containsKey(key) || input.get(key) == null) return null;
        if (!(input.get(key) instanceof Boolean b)) throw new IllegalArgumentException(key + " 必须为布尔值");
        return b;
    }
}
