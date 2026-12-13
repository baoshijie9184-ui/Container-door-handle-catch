package com.ruanzhu.doorhandle.module.report.security;

import com.ruanzhu.doorhandle.contracts.detection.ReportInspectionV1;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.collaboration.BusinessResourceAccess;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class QualityReportResourceAccess implements BusinessResourceAccess {
    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory users;
    private final ReportInspectionV1 tasks;
    public QualityReportResourceAccess(JdbcTemplate jdbc, BusinessUserDirectory users, ReportInspectionV1 tasks) { this.jdbc = jdbc; this.users = users; this.tasks = tasks; }
    public boolean mayRead(AgentActor actor, String scope, String domain, String type, String id) {
        if (!"QUALITY_REPORT".equals(domain) || !"QUALITY_REPORT".equals(type) || id == null || !id.matches("qr-[a-f0-9-]{36}")) return false;
        if (!"PRIVATE".equals(scope) && !"ENTERPRISE".equals(scope)) return false;
        var current = users.current(actor.userId(), actor.username());
        var rows = jdbc.queryForList("SELECT r.owner_user_id,r.status,r.task_id FROM quality_report r WHERE r.report_id=?", id);
        if (rows.isEmpty()) return false;
        var row = rows.get(0); boolean owner = ((Number) row.get("owner_user_id")).longValue() == current.userId();
        if (!owner && ("PRIVATE".equals(scope) || !current.supervisor() || "DRAFT".equals(row.get("status")))) return false;
        return tasks.canRead(new AgentActor(current.userId(), current.username(), current.supervisor() ? AgentActor.Role.SUPERVISOR : AgentActor.Role.INSPECTOR), (String) row.get("task_id"));
    }
}
