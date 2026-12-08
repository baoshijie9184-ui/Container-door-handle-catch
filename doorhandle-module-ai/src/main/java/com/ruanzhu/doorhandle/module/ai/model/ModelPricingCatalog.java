package com.ruanzhu.doorhandle.module.ai.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Built-in USD per-1M-token reference pricing catalog modeled after CC-Switch's model_pricing table.
 * Computes non-overlapping cost: fresh input + cached input read + output tokens.
 * Returns empty for unpriced custom models so callers never fabricate fake spend figures.
 */
public final class ModelPricingCatalog {
    public static final BigDecimal USD_TO_CNY = new BigDecimal("7.20");
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    public record UnitPrice(double inputPerMillion, double outputPerMillion, double cacheReadPerMillion) {
        public BigDecimal estimateUsd(long freshInputTokens, long outputTokens, long cachedTokens) {
            long fresh = Math.max(0L, freshInputTokens);
            long out = Math.max(0L, outputTokens);
            long cached = Math.max(0L, cachedTokens);
            BigDecimal inputCost = BigDecimal.valueOf(fresh)
                    .multiply(BigDecimal.valueOf(inputPerMillion));
            BigDecimal outputCost = BigDecimal.valueOf(out)
                    .multiply(BigDecimal.valueOf(outputPerMillion));
            BigDecimal cacheCost = BigDecimal.valueOf(cached)
                    .multiply(BigDecimal.valueOf(cacheReadPerMillion));
            return inputCost.add(outputCost).add(cacheCost)
                    .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
        }
    }

    private record Rule(String prefix, UnitPrice price) {}

    // Ordered from most-specific model prefix to broader family prefix (USD per 1M tokens).
    private static final List<Rule> RULES = List.of(
            // Gemini family
            new Rule("gemini-4-neon", new UnitPrice(1.25, 10.00, 0.125)),
            new Rule("gemini-4-hydrogen", new UnitPrice(0.30, 2.50, 0.03)),
            new Rule("gemini-3.5-flash-lite", new UnitPrice(0.10, 0.40, 0.01)),
            new Rule("gemini-3.5-flash", new UnitPrice(0.30, 2.50, 0.03)),
            new Rule("gemini-3.1-flash-lite", new UnitPrice(0.10, 0.40, 0.01)),
            new Rule("gemini-3.1-pro", new UnitPrice(1.25, 10.00, 0.125)),
            new Rule("gemini-2.5-pro", new UnitPrice(1.25, 10.00, 0.125)),
            new Rule("gemini-2.5-flash-lite", new UnitPrice(0.10, 0.40, 0.01)),
            new Rule("gemini-2.5-flash", new UnitPrice(0.30, 2.50, 0.03)),
            new Rule("gemini-2.0-flash", new UnitPrice(0.10, 0.40, 0.01)),
            new Rule("gemini-", new UnitPrice(0.30, 2.50, 0.03)),

            // OpenAI family
            new Rule("gpt-6.2-sol", new UnitPrice(2.50, 10.00, 0.625)),
            new Rule("gpt-5.4-mini", new UnitPrice(0.40, 1.60, 0.10)),
            new Rule("gpt-5.4", new UnitPrice(2.50, 10.00, 0.625)),
            new Rule("gpt-5-mini", new UnitPrice(0.25, 2.00, 0.025)),
            new Rule("gpt-5-nano", new UnitPrice(0.05, 0.40, 0.005)),
            new Rule("gpt-5", new UnitPrice(1.25, 10.00, 0.125)),
            new Rule("gpt-4.1-mini", new UnitPrice(0.40, 1.60, 0.10)),
            new Rule("gpt-4.1-nano", new UnitPrice(0.10, 0.40, 0.025)),
            new Rule("gpt-4.1", new UnitPrice(2.00, 8.00, 0.50)),
            new Rule("gpt-4o-mini", new UnitPrice(0.15, 0.60, 0.075)),
            new Rule("gpt-4o", new UnitPrice(2.50, 10.00, 1.25)),
            new Rule("o4-mini", new UnitPrice(1.10, 4.40, 0.275)),
            new Rule("o3-mini", new UnitPrice(1.10, 4.40, 0.55)),
            new Rule("o3", new UnitPrice(2.00, 8.00, 0.50)),

            // DashScope / Qwen family (converted from official CNY per 1M tokens at 7.2)
            new Rule("qwen3.8-flash", new UnitPrice(0.06, 0.24, 0.012)),
            new Rule("qwen3.5-plus", new UnitPrice(0.11, 0.28, 0.022)),
            new Rule("qwen3-max", new UnitPrice(0.55, 2.20, 0.11)),
            new Rule("qwen-max", new UnitPrice(0.33, 1.33, 0.066)),
            new Rule("qwen-plus", new UnitPrice(0.11, 0.28, 0.022)),
            new Rule("qwen-turbo", new UnitPrice(0.04, 0.08, 0.008)),
            new Rule("qwen-flash", new UnitPrice(0.04, 0.08, 0.008)),
            new Rule("qwq-", new UnitPrice(0.28, 0.84, 0.056)),
            new Rule("qwen", new UnitPrice(0.11, 0.28, 0.022)),

            // DeepSeek family
            new Rule("deepseek-reasoner", new UnitPrice(0.55, 2.19, 0.14)),
            new Rule("deepseek-r1", new UnitPrice(0.55, 2.19, 0.14)),
            new Rule("deepseek-chat", new UnitPrice(0.27, 1.10, 0.07)),
            new Rule("deepseek-flash", new UnitPrice(0.14, 0.55, 0.035)),
            new Rule("deepseek-", new UnitPrice(0.27, 1.10, 0.07)),

            // Kimi / Moonshot family
            new Rule("kimi-k3", new UnitPrice(0.60, 2.50, 0.15)),
            new Rule("kimi-k2", new UnitPrice(0.60, 2.50, 0.15)),
            new Rule("moonshot-v1", new UnitPrice(0.55, 1.65, 0.14)),

            // Zhipu GLM family
            new Rule("glm-4.5-air", new UnitPrice(0.14, 0.55, 0.035)),
            new Rule("glm-4.5", new UnitPrice(0.55, 2.20, 0.14)),
            new Rule("glm-4-flash", new UnitPrice(0.02, 0.02, 0.005)),
            new Rule("glm-4", new UnitPrice(0.40, 1.60, 0.10)),

            // Anthropic Claude family (via OpenRouter / custom gateways)
            new Rule("claude-opus-4", new UnitPrice(15.00, 75.00, 1.50)),
            new Rule("claude-sonnet-4", new UnitPrice(3.00, 15.00, 0.30)),
            new Rule("claude-3-7-sonnet", new UnitPrice(3.00, 15.00, 0.30)),
            new Rule("claude-3-5-sonnet", new UnitPrice(3.00, 15.00, 0.30)),
            new Rule("claude-3-5-haiku", new UnitPrice(0.80, 4.00, 0.08))
    );

    private ModelPricingCatalog() {}

    public static Optional<UnitPrice> find(String modelId) {
        if (modelId == null || modelId.isBlank()) return Optional.empty();
        String raw = modelId.trim().toLowerCase(Locale.ROOT);
        int colon = raw.indexOf(':');
        String name = colon >= 0 ? raw.substring(colon + 1) : raw;
        int slash = name.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < name.length()) {
            name = name.substring(slash + 1);
        }
        for (Rule rule : RULES) {
            if (name.startsWith(rule.prefix())) {
                return Optional.of(rule.price());
            }
        }
        return Optional.empty();
    }

    public static Optional<BigDecimal> estimateUsd(String modelId, Long totalInputTokens, Long outputTokens, Long cachedTokens) {
        if (totalInputTokens == null || outputTokens == null) return Optional.empty();
        long input = Math.max(0L, totalInputTokens);
        long cached = cachedTokens == null ? 0L : Math.min(input, Math.max(0L, cachedTokens));
        long fresh = Math.max(0L, input - cached);
        return find(modelId).map(price -> price.estimateUsd(fresh, outputTokens, cached));
    }

    public static String formatUsd(BigDecimal usd) {
        if (usd == null) return null;
        return "$" + usd.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }
}
