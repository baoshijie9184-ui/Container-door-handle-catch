package com.ruanzhu.doorhandle.module.detection.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.DetectionAgentReadApi;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.service.BusinessDetectionTasks;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class DetectionAgentReadApiImpl implements DetectionAgentReadApi {
    private static final String[] SUMMARY_COLUMNS = {
            "id", "task_id", "upload_number", "detection_number", "verification_number", "status", "flow_status", "device_name", "total_images", "processed_images",
            "defect_count", "review_status", "review_conclusion", "assignee", "created_at"
    };
    @Autowired private com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger stages;
    @Autowired(required = false) private JdbcTemplate jdbc;
    private final DetectionTaskMapper mapper;
    private final DetectionTaskAccessPolicy accessPolicy;
    public DetectionAgentReadApiImpl(DetectionTaskMapper mapper) { this(mapper, new DetectionTaskAccessPolicy()); }
    @Autowired
    public DetectionAgentReadApiImpl(DetectionTaskMapper mapper, DetectionTaskAccessPolicy accessPolicy) {
        this.mapper = mapper;
        this.accessPolicy = accessPolicy;
    }

    @Override
    public TaskPage tasks(AgentActor actor, int page, int size, boolean qualityOnly) {
        checkPage(page, size);
        QueryWrapper<DetectionTask> query = scope(actor);
        // 去重已派单的上传批次记录（SC），避免与正式检测任务（JC）重复计入列表。
        query.apply(BusinessDetectionTasks.verificationTaskFilter("detection_task."));
        // 复检查询包括待复检及已有复检状态的记录；不把此列表解释为仅待办。
        if (qualityOnly) query.apply(BusinessDetectionTasks.FILTER).isNotNull("review_status");
        long total = mapper.selectCount(query);
        query.select(SUMMARY_COLUMNS).orderByDesc("created_at").orderByDesc("id")
                .last("LIMIT " + size + " OFFSET " + ((page - 1) * size));
        var tasks = mapper.selectList(query);
        Set<String> selfReviews = stages == null ? Set.of() : stages.historicalSelfReviewNumbers(tasks);
        Map<String, String> detectors = detectorAssignees(tasks);
        return new TaskPage(tasks.stream().map(task -> view(task, null,
                task.getDetectionNumber() != null && "REVIEWED".equals(task.getReviewStatus())
                        && selfReviews.contains(task.getDetectionNumber()),
                detectors.get(task.getTaskId()))).toList(), total, page, size);
    }

    @Override
    public TaskView task(AgentActor actor, String taskId) {
        if (taskId == null || !taskId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new IllegalArgumentException("任务编号格式不正确");
        }
        String number=TaskNumbers.normalize(taskId);
        DetectionTask historical=number==null||stages==null?null:stages.snapshot(number);
        if(number!=null && historical==null)throw new SecurityException("任务不存在或无访问权限");
        DetectionTask task = mapper.selectOne(scope(actor).select(SUMMARY_COLUMNS).eq("task_id",historical==null?taskId:historical.getTaskId()));
        if (task == null) throw new SecurityException("任务不存在或无访问权限");
        if(historical!=null && !TaskNumbers.sameReference(number,task.getUploadNumber()) && !TaskNumbers.sameReference(number,task.getDetectionNumber()) && !TaskNumbers.sameReference(number,task.getVerificationNumber()))task=historical;
        String detector = detectorAssignees(List.of(task)).get(task.getTaskId());
        return view(task, number, stages != null && stages.historicalSelfReview(task), detector);
    }

    @Override
    public Metrics metrics(AgentActor actor, int days) {
        if (days < 1 || days > 366) throw new IllegalArgumentException("统计天数必须在 1 到 366 之间");
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusDays(days);
        var query = new QueryWrapper<DetectionTask>();
        boolean supervisor = accessPolicy.applyAgentReadScope(query, actor);
        query.apply(BusinessDetectionTasks.FILTER).ge("created_at", from).lt("created_at", to);
        query.select("COUNT(*) AS taskCount", "COALESCE(SUM(total_images),0) AS imageCount",
                "COALESCE(SUM(processed_images),0) AS processedImageCount",
                "COALESCE(SUM(defect_count),0) AS defectCount");
        var rows = mapper.selectMaps(query);
        Map<String, Object> counts = rows.isEmpty() ? Map.of() : rows.get(0);
        return new Metrics(counts, from, to, supervisor ? "SINGLE_ENTERPRISE" : "OWNED_OR_ASSIGNED");
    }

    private QueryWrapper<DetectionTask> scope(AgentActor actor) {
        QueryWrapper<DetectionTask> query = new QueryWrapper<>();
        accessPolicy.applyAgentReadScope(query, actor);
        return query;
    }

    private Map<String, String> detectorAssignees(List<DetectionTask> tasks) {
        if (jdbc == null || tasks == null || tasks.isEmpty()) return Map.of();
        List<String> ids = tasks.stream().map(DetectionTask::getTaskId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        String placeholders = ids.stream().map(ignored -> "?").collect(Collectors.joining(","));
        String sql = "SELECT w.work_unit_id, COALESCE(NULLIF(w.assigned_user_name, ''), u.username) AS account, e.name AS employee_name "
                + "FROM detection_work_unit w "
                + "LEFT JOIN users u ON w.assignee_user_id REGEXP '^[0-9]+$' AND u.id = CAST(w.assignee_user_id AS UNSIGNED) "
                + "LEFT JOIN employee e ON BINARY e.employee_number = BINARY COALESCE(NULLIF(w.assigned_user_name, ''), u.username) "
                + "WHERE w.strategy = 'OSS_FOLDER' AND COALESCE(w.assignee_user_id, '') <> '' "
                + "AND w.work_unit_id IN (" + placeholders + ")";
        Map<String, String> resolved = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(sql, ids.toArray())) {
            String id = row.get("work_unit_id") == null ? null : String.valueOf(row.get("work_unit_id"));
            String account = row.get("account") == null ? null : String.valueOf(row.get("account")).trim();
            String employeeName = row.get("employee_name") == null ? null : String.valueOf(row.get("employee_name")).trim();
            if (id == null || account == null || account.isEmpty()) continue;
            resolved.put(id, employeeName != null && !employeeName.isEmpty() ? account + "（" + employeeName + "）" : account);
        }
        return resolved;
    }

    private TaskView view(DetectionTask t, String reference, boolean historicalSelfReview, String detectorAssignee) {
        String reviewAssignee = t.getAssignee() == null || t.getAssignee().isBlank() ? null : t.getAssignee().trim();
        return new TaskView(t.getTaskId(), t.getStatus(), t.getFlowStatus(), t.getDeviceName(),
                t.getTotalImages(), t.getProcessedImages(), t.getDefectCount(),
                t.getReviewStatus(), t.getReviewConclusion(), t.getCreatedAt(),
                reference == null ? t.displayNumber() : TaskNumbers.display(reference),
                t.getUploadNumber(), t.getDetectionNumber(), TaskNumbers.display(t.getVerificationNumber()),
                historicalSelfReview, TaskView.collectionForUploadOrNull(t.getUploadNumber()),
                detectorAssignee, reviewAssignee);
    }

    private void checkPage(int page, int size) {
        if (page < 1 || page > 10000 || size < 1 || size > 100) {
            throw new IllegalArgumentException("分页范围：page 1..10000，size 1..100");
        }
    }
}
