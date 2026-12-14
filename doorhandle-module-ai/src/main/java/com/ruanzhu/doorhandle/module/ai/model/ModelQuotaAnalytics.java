package com.ruanzhu.doorhandle.module.ai.model;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;

/** Only model-account settlements count. A matching personal ledger entry is not another call. */
public record ModelQuotaAnalytics(String scope, LocalDate startDate, LocalDate endDate, long calls, long tokens) {
    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    static ModelQuotaAnalytics read(JdbcTemplate jdbc, Long owner, int days, LocalDate today) {
        LocalDate start = today.minusDays(days - 1L);
        var from = start.atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        var until = today.plusDays(1).atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        String sql = """
                SELECT COUNT(*) AS calls, COALESCE(SUM(u.spent_delta), 0) AS tokens
                FROM llm_usage u JOIN llm_quota q ON q.id = u.account_id
                WHERE q.scope_type = 'MODEL' AND q.period_key = 'TOTAL' AND u.entry_type = 'SETTLE'
                  AND u.created_at >= ? AND u.created_at < ?
                """ + (owner == null ? "" : " AND u.actor_user_id = ?");
        return jdbc.queryForObject(sql, (rs, n) -> new ModelQuotaAnalytics(
                owner == null ? "team" : "mine", start, today, rs.getLong("calls"), rs.getLong("tokens")),
                owner == null ? new Object[]{from, until} : new Object[]{from, until, owner});
    }
}
