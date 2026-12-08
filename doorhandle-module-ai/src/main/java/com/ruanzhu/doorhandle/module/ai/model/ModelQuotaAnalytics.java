package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/** Daily settled usage, current individual limits, request logs, and the complete application register. */
public record ModelQuotaAnalytics(String scope, LocalDate startDate, LocalDate endDate,
        List<Usage> usage, List<Allocation> allocations, List<Requests> requests) {
    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final Set<String> VALID_LOG_STATUSES = Set.of("ALL", "COMPLETED", "ERROR", "NEEDS_REVIEW", "FAILED", "CANCELLED");

    private static final String SAFE_TTFT_EXPR = """
            CASE WHEN JSON_TYPE(JSON_EXTRACT(wu.payload_json, '$.data.firstContentMs')) IN ('INTEGER', 'DOUBLE')
                 THEN CAST(JSON_EXTRACT(wu.payload_json, '$.data.firstContentMs') AS SIGNED)
                 ELSE NULL END""";

    private static final String SAFE_DURATION_EXPR = """
            COALESCE(
                CASE WHEN JSON_TYPE(JSON_EXTRACT(wu.payload_json, '$.data.durationMs')) IN ('INTEGER', 'DOUBLE')
                     THEN CAST(JSON_EXTRACT(wu.payload_json, '$.data.durationMs') AS SIGNED)
                     ELSE NULL END,
                CASE WHEN w.finished_at IS NOT NULL AND w.created_at IS NOT NULL AND w.finished_at >= w.created_at
                     THEN TIMESTAMPDIFF(MICROSECOND, w.created_at, w.finished_at) DIV 1000
                     ELSE NULL END)""";

    public record Usage(LocalDate day, String modelId, long calls, long inputTokens, long outputTokens,
                        long cachedTokens, long totalDurationMs,
                        long totalFirstContentMs, long firstContentCount,
                        long totalDecodeMs, long speedOutputTokens,
                        Double estimatedCostUsd) {
        public Usage(LocalDate day, String modelId, long calls, long inputTokens, long outputTokens) {
            this(day, modelId, calls, inputTokens, outputTokens, 0L, 0L, 0L, 0L, 0L, 0L,
                    ModelPricingCatalog.estimateUsd(modelId, inputTokens, outputTokens, 0L).map(BigDecimal::doubleValue).orElse(null));
        }

        public Usage(LocalDate day, String modelId, long calls, long inputTokens, long outputTokens,
                     long cachedTokens, long totalDurationMs) {
            this(day, modelId, calls, inputTokens, outputTokens, cachedTokens, totalDurationMs, 0L, 0L, 0L, 0L,
                    ModelPricingCatalog.estimateUsd(modelId, inputTokens, outputTokens, cachedTokens).map(BigDecimal::doubleValue).orElse(null));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Allocation(String account, String modelId, Long limit, long spent, long reserved) {}

    public record Requests(String modelId, long pendingCount, long pendingTokens, long approvedCount, long approvedTokens) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LogEntry(long id, String time, String account, String app, String provider,
                           String modelId, String status,
                           Long inputTokens, Long outputTokens, Long cachedTokens,
                           Long durationMs, Long firstContentMs,
                           Double costUsd, String cost, String currency) {}

    public record LogPage(List<LogEntry> items, long total, int page, int size) {}

    static ModelQuotaAnalytics read(JdbcTemplate jdbc, Long owner, int days, LocalDate today) {
        return read(jdbc, owner, days, today, true);
    }

    static ModelQuotaAnalytics read(JdbcTemplate jdbc, Long owner, int days, LocalDate today, boolean includeQuotaMeta) {
        LocalDate start = today.minusDays(days - 1L);
        var usageArgs = new ArrayList<Object>();
        for (LocalDate date : List.of(start, today.plusDays(1)))
            usageArgs.add(date.atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        if (owner != null) usageArgs.add(owner);
        // Model and personal accounts can both carry the same settlement. Count its model entry once.
        String usageSql = """
                SELECT DATE(TIMESTAMPADD(HOUR, 8, u.created_at)) AS day,
                       q.model_id,
                       COUNT(*) AS calls,
                       SUM(COALESCE(u.input_tokens, 0)) AS input_tokens,
                       SUM(COALESCE(u.output_tokens, 0)) AS output_tokens,
                       SUM(COALESCE(u.cached_tokens, 0)) AS cached_tokens,
                       SUM(COALESCE((""" + SAFE_DURATION_EXPR + """
                       ), 0)) AS total_duration_ms,
                       SUM(CASE WHEN (""" + SAFE_TTFT_EXPR + """
                       ) >= 0 THEN (""" + SAFE_TTFT_EXPR + """
                       ) ELSE 0 END) AS total_first_content_ms,
                       SUM(CASE WHEN (""" + SAFE_TTFT_EXPR + """
                       ) >= 0 THEN 1 ELSE 0 END) AS first_content_count,
                       SUM(CASE WHEN (""" + SAFE_TTFT_EXPR + """
                       ) >= 0 AND (""" + SAFE_DURATION_EXPR + """
                       ) > (""" + SAFE_TTFT_EXPR + """
                       ) + 100 AND COALESCE(u.output_tokens, 0) >= 10
                           THEN ((""" + SAFE_DURATION_EXPR + """
                       ) - (""" + SAFE_TTFT_EXPR + """
                       )) ELSE 0 END) AS total_decode_ms,
                       SUM(CASE WHEN (""" + SAFE_TTFT_EXPR + """
                       ) >= 0 AND (""" + SAFE_DURATION_EXPR + """
                       ) > (""" + SAFE_TTFT_EXPR + """
                       ) + 100 AND COALESCE(u.output_tokens, 0) >= 10
                           THEN COALESCE(u.output_tokens, 0) ELSE 0 END) AS speed_output_tokens
                FROM llm_quota q
                JOIN llm_usage u ON u.account_id = q.id
                LEFT JOIN workflow_instance w ON w.id = u.operation_id AND w.kind = 'LLM_PROVIDER_ATTEMPT'
                LEFT JOIN workflow_instance wu ON wu.workbench_item_id = w.workflow_id AND wu.kind = 'WORKBENCH_USAGE'
                WHERE q.scope_type = 'MODEL' AND q.period_key = 'TOTAL' AND u.entry_type = 'SETTLE'
                  AND u.created_at >= ? AND u.created_at < ?
                """ + (owner == null ? "" : " AND u.actor_user_id = ?")
                + " GROUP BY day, q.model_id ORDER BY day, q.model_id";

        var usage = jdbc.query(usageSql,
                (rs, n) -> {
                    String modelId = rs.getString("model_id");
                    long input = rs.getLong("input_tokens");
                    long output = rs.getLong("output_tokens");
                    long cached = rs.getLong("cached_tokens");
                    Double costUsd = ModelPricingCatalog.estimateUsd(modelId, input, output, cached)
                            .map(BigDecimal::doubleValue)
                            .orElse(null);
                    return new Usage(
                            rs.getDate("day").toLocalDate(),
                            modelId,
                            rs.getLong("calls"),
                            input,
                            output,
                            cached,
                            Math.max(0L, rs.getLong("total_duration_ms")),
                            Math.max(0L, rs.getLong("total_first_content_ms")),
                            Math.max(0L, rs.getLong("first_content_count")),
                            Math.max(0L, rs.getLong("total_decode_ms")),
                            Math.max(0L, rs.getLong("speed_output_tokens")),
                            costUsd);
                },
                usageArgs.toArray());
        if (!includeQuotaMeta) {
            return new ModelQuotaAnalytics(owner == null ? "team" : "mine", start, today, usage, List.of(), List.of());
        }
        Object[] accountArgs = owner == null ? new Object[0] : new Object[]{owner};
        var allocations = jdbc.query("""
                SELECT COALESCE(u.username, CONCAT('账号 ', q.owner_user_id)) AS account, q.model_id,
                       q.total_tokens, q.spent_tokens, q.reserved_tokens
                FROM llm_quota q LEFT JOIN users u ON u.id = q.owner_user_id
                WHERE q.scope_type = 'USER' AND q.period_key = 'TOTAL'
                """ + (owner == null ? "" : " AND q.owner_user_id = ?") + " ORDER BY q.total_tokens DESC, account, q.model_id",
                (rs, n) -> new Allocation(rs.getString("account"), rs.getString("model_id"),
                        rs.getObject("total_tokens", Long.class), rs.getLong("spent_tokens"), rs.getLong("reserved_tokens")),
                accountArgs);
        var requests = jdbc.query("""
                SELECT resource_id, COUNT(CASE WHEN status = 'PENDING' THEN 1 END) AS pending_count,
                       SUM(CASE WHEN status = 'PENDING' THEN requested_tokens ELSE 0 END) AS pending_tokens,
                       COUNT(CASE WHEN status = 'APPROVED' THEN 1 END) AS approved_count,
                       SUM(CASE WHEN status = 'APPROVED' THEN requested_tokens ELSE 0 END) AS approved_tokens
                FROM workflow_instance WHERE kind = 'LLM_QUOTA_APPLICATION' AND status IN ('APPROVED', 'PENDING')
                """ + (owner == null ? "" : " AND owner_user_id = ?") + " GROUP BY resource_id ORDER BY pending_tokens DESC, resource_id",
                (rs, n) -> new Requests(rs.getString("resource_id"), rs.getLong("pending_count"), rs.getLong("pending_tokens"),
                        rs.getLong("approved_count"), rs.getLong("approved_tokens")),
                accountArgs);
        return new ModelQuotaAnalytics(owner == null ? "team" : "mine", start, today, usage, allocations, requests);
    }

    static LogPage readLogs(JdbcTemplate jdbc, Long owner, int days, LocalDate today,
                            String provider, String modelId, String status, int page, int size) {
        LocalDate start = today.minusDays(days - 1L);
        LocalDateTime startUtc = start.atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime endUtc = today.plusDays(1).atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();

        String normalizedStatus = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        if (!VALID_LOG_STATUSES.contains(normalizedStatus)) {
            throw new IllegalArgumentException("不支持的请求日志状态筛选");
        }
        String normalizedProvider = provider == null || provider.isBlank() ? "all" : provider.trim().toLowerCase(Locale.ROOT);
        String trimmedModel = modelId == null ? "" : modelId.trim();

        StringBuilder where = new StringBuilder(" WHERE w.kind = 'LLM_PROVIDER_ATTEMPT' AND w.created_at >= ? AND w.created_at < ?");
        var args = new ArrayList<Object>();
        args.add(startUtc);
        args.add(endUtc);
        if (owner != null) {
            where.append(" AND w.owner_user_id = ?");
            args.add(owner);
        }
        if ("ERROR".equals(normalizedStatus)) {
            where.append(" AND w.status IN ('FAILED', 'NEEDS_REVIEW')");
        } else if (!"ALL".equals(normalizedStatus)) {
            where.append(" AND w.status = ?");
            args.add(normalizedStatus);
        }
        if (!trimmedModel.isEmpty()) {
            where.append(" AND w.resource_id = ?");
            args.add(trimmedModel);
        } else if (!"all".equals(normalizedProvider)) {
            switch (normalizedProvider) {
                case "openai" -> where.append(" AND (w.resource_id LIKE 'openai-official:%' OR w.resource_id LIKE 'openai:%')");
                case "dashscope" -> where.append(" AND w.resource_id LIKE 'dashscope:%'");
                case "deepseek" -> where.append(" AND w.resource_id LIKE 'deepseek:%'");
                case "gemini" -> where.append(" AND w.resource_id LIKE 'gemini:%'");
                default -> {
                    if (!com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties.isValidProviderKey(normalizedProvider)) {
                        throw new IllegalArgumentException("不支持的供应商筛选参数");
                    }
                    where.append(" AND SUBSTRING_INDEX(w.resource_id, ':', 1) = ?");
                    args.add(normalizedProvider);
                }
            }
        }

        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance w" + where, Long.class, args.toArray());
        long total = totalObj == null ? 0L : totalObj;

        var pageArgs = new ArrayList<Object>(args);
        pageArgs.add(size);
        pageArgs.add((page - 1) * size);
        String logsSql = """
                SELECT w.id, w.created_at,
                       COALESCE(usr.username, CONCAT('账号 ', w.owner_user_id)) AS account,
                       ar.entry_point,
                       ar.main_agent,
                       CASE WHEN JSON_TYPE(JSON_EXTRACT(wu.payload_json, '$.data.purpose')) = 'STRING'
                            THEN JSON_UNQUOTE(JSON_EXTRACT(wu.payload_json, '$.data.purpose'))
                            ELSE NULL END AS purpose,
                       w.resource_id AS model_id,
                       w.status,
                       u.input_tokens,
                       u.output_tokens,
                       u.cached_tokens,
                       """ + SAFE_DURATION_EXPR + " AS duration_ms,\n"
                + SAFE_TTFT_EXPR + """
                 AS first_content_ms
                FROM workflow_instance w
                LEFT JOIN users usr ON usr.id = w.owner_user_id
                LEFT JOIN workflow_instance wu ON wu.workbench_item_id = w.workflow_id AND wu.kind = 'WORKBENCH_USAGE'
                LEFT JOIN agent_run ar ON ar.run_id = w.run_id
                LEFT JOIN llm_quota q ON q.scope_type = 'MODEL' AND q.subject_key = 0 AND q.model_id = w.resource_id AND q.period_key = 'TOTAL'
                LEFT JOIN llm_usage u ON u.account_id = q.id AND u.operation_id = w.id AND u.entry_key = 'FINAL' AND u.entry_type = 'SETTLE'
                """ + where + " ORDER BY w.id DESC LIMIT ? OFFSET ?";

        var items = jdbc.query(logsSql,
                (rs, n) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    String iso = ts == null ? "" : ts.toLocalDateTime().atOffset(ZoneOffset.UTC).toString();
                    String model = rs.getString("model_id");
                    Long input = rs.getObject("input_tokens", Long.class);
                    Long output = rs.getObject("output_tokens", Long.class);
                    Long cached = rs.getObject("cached_tokens", Long.class);
                    Long durationMs = rs.getObject("duration_ms", Long.class);
                    Long firstContentMs = rs.getObject("first_content_ms", Long.class);
                    if (durationMs != null && durationMs < 0) durationMs = null;
                    if (firstContentMs != null && firstContentMs < 0) firstContentMs = null;
                    BigDecimal estimated = ModelPricingCatalog.estimateUsd(model, input, output, cached).orElse(null);
                    return new LogEntry(
                            rs.getLong("id"),
                            iso,
                            rs.getString("account"),
                            resolveAppLabel(rs.getString("entry_point"), rs.getString("main_agent"), rs.getString("purpose")),
                            resolveProviderKey(model),
                            model,
                            rs.getString("status"),
                            input,
                            output,
                            cached,
                            durationMs,
                            firstContentMs,
                            estimated == null ? null : estimated.doubleValue(),
                            ModelPricingCatalog.formatUsd(estimated),
                            estimated == null ? null : "USD"
                    );
                }, pageArgs.toArray());

        return new LogPage(items, total, page, size);
    }

    static String resolveProviderKey(String modelId) {
        if (modelId == null || modelId.isBlank()) return "other";
        int idx = modelId.indexOf(':');
        String prefix = (idx > 0 ? modelId.substring(0, idx) : modelId).trim().toLowerCase(Locale.ROOT);
        if ("openai-official".equals(prefix) || "openai".equals(prefix)) return "openai";
        return prefix.isEmpty() ? "other" : prefix;
    }

    static String resolveAppLabel(String entryPoint, String mainAgent, String purpose) {
        if (purpose != null && !purpose.isBlank()) {
            String p = purpose.trim().toLowerCase(Locale.ROOT);
            if (p.contains("compact")) return "上下文整理";
            if (p.contains("memory")) return "记忆提炼";
            if (p.contains("probe") || p.contains("json")) return "兼容检测";
        }
        String agent = mainAgent == null ? "" : mainAgent.trim().toLowerCase(Locale.ROOT);
        String entry = entryPoint == null ? "" : entryPoint.trim().toUpperCase(Locale.ROOT);
        if ("CHILD".equals(entry) || (!agent.isEmpty() && !agent.endsWith("-main"))) {
            return switch (agent) {
                case "detection-quality" -> "质检分析";
                case "detection-task" -> "检测任务";
                case "report-assistant" -> "报告助手";
                case "department-analytics" -> "部门分析";
                case "resource-management" -> "资源管理";
                case "model-ops" -> "模型运维";
                default -> "子智能体";
            };
        }
        if ("AGUI".equals(entry)) return "侧边助手";
        if ("CHAT".equals(entry)) return "对话助手";
        return "智能体会话";
    }
}
