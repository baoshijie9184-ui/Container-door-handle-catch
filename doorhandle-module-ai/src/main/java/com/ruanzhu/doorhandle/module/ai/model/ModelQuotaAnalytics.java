package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/** Daily settled usage, current individual limits and the complete application register. */
public record ModelQuotaAnalytics(String scope, LocalDate startDate, LocalDate endDate,
        List<Usage> usage, List<Allocation> allocations, List<Requests> requests) {
    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    public record Usage(LocalDate day, String modelId, long calls, long inputTokens, long outputTokens) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Allocation(String account, String modelId, Long limit, long spent, long reserved) {}
    public record Requests(String modelId, long pendingCount, long pendingTokens, long approvedCount, long approvedTokens) {}

    static ModelQuotaAnalytics read(JdbcTemplate jdbc, Long owner, int days, LocalDate today) {
        LocalDate start = today.minusDays(days - 1L);
        var usageArgs = new ArrayList<Object>();
        for (LocalDate date : List.of(start, today.plusDays(1)))
            usageArgs.add(date.atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        if (owner != null) usageArgs.add(owner);
        // Model and personal accounts can both carry the same settlement. Count its model entry once.
        var usage = jdbc.query("""
                SELECT DATE(TIMESTAMPADD(HOUR, 8, u.created_at)) AS day, q.model_id, COUNT(*) AS calls,
                       SUM(u.input_tokens) AS input_tokens, SUM(u.output_tokens) AS output_tokens
                FROM llm_quota q JOIN llm_usage u ON u.account_id=q.id
                WHERE q.scope_type='MODEL' AND q.period_key='TOTAL' AND u.entry_type='SETTLE'
                  AND u.created_at>=? AND u.created_at<?
                """ + (owner == null ? "" : " AND u.actor_user_id=?") + " GROUP BY day,q.model_id ORDER BY day,q.model_id",
                (rs,n) -> new Usage(rs.getDate("day").toLocalDate(), rs.getString("model_id"), rs.getLong("calls"),
                        rs.getLong("input_tokens"), rs.getLong("output_tokens")), usageArgs.toArray());
        Object[] accountArgs = owner == null ? new Object[0] : new Object[]{owner};
        var allocations = jdbc.query("""
                SELECT COALESCE(u.username,CONCAT('账号 ',q.owner_user_id)) AS account, q.model_id,
                       q.total_tokens, q.spent_tokens, q.reserved_tokens
                FROM llm_quota q LEFT JOIN users u ON u.id=q.owner_user_id
                WHERE q.scope_type='USER' AND q.period_key='TOTAL'
                """ + (owner == null ? "" : " AND q.owner_user_id=?") + " ORDER BY q.total_tokens DESC,account,q.model_id",
                (rs,n) -> new Allocation(rs.getString("account"), rs.getString("model_id"),
                        rs.getObject("total_tokens", Long.class), rs.getLong("spent_tokens"), rs.getLong("reserved_tokens")), accountArgs);
        var requests = jdbc.query("""
                SELECT resource_id, COUNT(CASE WHEN status='PENDING' THEN 1 END) AS pending_count,
                       SUM(CASE WHEN status='PENDING' THEN requested_tokens ELSE 0 END) AS pending_tokens,
                       COUNT(CASE WHEN status='APPROVED' THEN 1 END) AS approved_count,
                       SUM(CASE WHEN status='APPROVED' THEN requested_tokens ELSE 0 END) AS approved_tokens
                FROM workflow_instance WHERE kind='LLM_QUOTA_APPLICATION' AND status IN ('APPROVED','PENDING')
                """ + (owner == null ? "" : " AND owner_user_id=?") + " GROUP BY resource_id ORDER BY pending_tokens DESC, resource_id",
                (rs,n) -> new Requests(rs.getString("resource_id"), rs.getLong("pending_count"), rs.getLong("pending_tokens"),
                        rs.getLong("approved_count"), rs.getLong("approved_tokens")), accountArgs);
        return new ModelQuotaAnalytics(owner == null ? "team" : "mine", start, today, usage, allocations, requests);
    }
}
