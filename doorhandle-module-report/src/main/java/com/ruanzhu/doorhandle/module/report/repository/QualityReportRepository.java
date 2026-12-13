package com.ruanzhu.doorhandle.module.report.repository;

import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.*;
import com.ruanzhu.doorhandle.contracts.detection.ReportInspectionV1.Candidate;

@Repository
public class QualityReportRepository {
    public record Row(String reportId, String previousReportId, long ownerUserId, String ownerUsername,
            String taskId, String title, String narrative, String status, int version, String sourceJson,
            String sourceSha256, String snapshotSha256, LocalDateTime submittedAt, LocalDateTime decidedAt,
            String deciderUsername, String decisionReason, LocalDateTime createdAt, LocalDateTime updatedAt) {}
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public QualityReportRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; this.named=new NamedParameterJdbcTemplate(jdbc); }
    private final RowMapper<Row> mapper=(r,n)->new Row(r.getString("report_id"),r.getString("previous_report_id"),
            r.getLong("owner_user_id"),r.getString("owner_username"),r.getString("task_id"),r.getString("title"),r.getString("narrative"),
            r.getString("status"),r.getInt("version"),r.getString("source_json"),r.getString("source_sha256"),r.getString("snapshot_sha256"),
            r.getObject("submitted_at",LocalDateTime.class),r.getObject("decided_at",LocalDateTime.class),r.getString("decider_username"),
            r.getString("decision_reason"),r.getObject("created_at",LocalDateTime.class),r.getObject("updated_at",LocalDateTime.class));
    public Row get(String id,boolean lock) {
        var rows=jdbc.query("SELECT * FROM quality_report WHERE report_id=?"+(lock?" FOR UPDATE":""),mapper,id);
        return rows.isEmpty()?null:rows.get(0);
    }
    public record Reference(long id, Candidate candidate) {}

    public List<Reference> candidates(String where,Map<String,Object> parameters,long cursor) {
        var p=new HashMap<>(parameters);
        p.put("cursor",cursor);
        return named.query("SELECT r.id,r.report_id,r.task_id FROM quality_report r WHERE "+where+
                " AND r.id<:cursor ORDER BY r.id DESC LIMIT 500",p,
                (rs,n)->new Reference(rs.getLong(1),new Candidate(rs.getString(2),rs.getString(3))));
    }

    public List<Row> selected(String where,Map<String,Object> parameters,List<String> ids) {
        if (ids.isEmpty()) return List.of();
        var p=new HashMap<>(parameters);
        p.put("ids",ids);
        return named.query("SELECT r.* FROM quality_report r WHERE "+where+
                " AND r.report_id IN (:ids) ORDER BY r.id DESC",p,mapper);
    }
    public JdbcTemplate jdbc() { return jdbc; }
}
