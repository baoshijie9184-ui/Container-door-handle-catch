package com.ruanzhu.doorhandle.module.detection.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionQualityWorkflow;
import com.ruanzhu.doorhandle.module.infra.service.OssPreviewStorage;
import com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReviewAnnotations {
    public record Target(String label, List<Double> box) {}
    public record Save(String sourceKey, String basis, Long revision, List<Target> targets) {}
    public record LabelTransition(String fromLabel, String toLabel, int count) {}
    public record LabelCount(String label, int count) {}
    public record CorrectionSummary(
            int editedImageCount,
            int totalCorrectionCount,
            int labelChangedCount,
            int addedCount,
            int removedCount,
            int boxAdjustedCount,
            List<LabelTransition> transitions,
            List<LabelCount> added,
            List<LabelCount> removed
    ) {
        public static CorrectionSummary empty() {
            return new CorrectionSummary(0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of());
        }
    }
    public record DashboardCorrectionSummary(
            int editedTaskCount,
            int editedImageCount,
            int totalCorrectionCount,
            int labelChangedCount,
            int addedCount,
            int removedCount,
            int boxAdjustedCount,
            List<LabelTransition> transitions,
            List<LabelCount> added,
            List<LabelCount> removed
    ) {
        public static DashboardCorrectionSummary empty() {
            return new DashboardCorrectionSummary(0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of());
        }
    }
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Edition(long revision, long userId, String employee, String savedAt, int width, int height,
                          List<Target> targets, List<Target> baselineTargets) {
        public Edition(long revision, long userId, String employee, String savedAt, int width, int height, List<Target> targets) {
            this(revision, userId, employee, savedAt, width, height, targets, null);
        }
    }
    public record Model(String basis, int width, int height, List<Target> targets) {}
    public record View(boolean editable, Edition edition, Model model,
                       CorrectionSummary imageCorrections, CorrectionSummary taskCorrections) {
        public View(boolean editable, Edition edition, Model model) {
            this(editable, edition, model, null, null);
        }
    }
    private static final Set<String> LABELS = Set.of("Normal","Bent","Deformed","Rusty","Missing","Compromised");
    private final DetectionTaskMapper tasks;
    private final DetectionTaskAccessPolicy access;
    private final BusinessUserDirectory users;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final OssPreviewStorage storage;
    private final IndependentVerification verification;
    private final SingleImagePreviewService previewService;
    private final DetectionModelCalls modelCalls;
    @Value("${folder.results.dir:}") private String folderResults;

    public View get(String id, String sourceKey, boolean withModel) {
        var task = task(id, sourceKey, false);
        var actor = users.authenticated();
        var saved = edition(task, sourceKey);
        var loadedModel = withModel ? model(task, sourceKey) : null;
        CorrectionSummary imageDiff = null;
        if (saved != null) {
            List<Target> baseline = saved.baselineTargets();
            if (baseline == null && loadedModel != null) {
                baseline = loadedModel.targets();
            } else if (baseline == null) {
                baseline = safeBaselineFromReport(task, sourceKey, null);
            }
            if (baseline != null) {
                imageDiff = diffSingleImage(baseline, saved.targets());
            }
        }
        return new View(editable(task, actor), saved, loadedModel, imageDiff, null);
    }

    public CorrectionSummary correctionsForTask(String id) {
        var task = tasks.selectOne(new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId, id));
        if (task == null) throw new BusinessException(404, "任务不存在或无访问权限");
        access.assertCanAccess(task, SecurityContextHolder.getContext().getAuthentication());
        return summarizeCorrections(task);
    }

    public CorrectionSummary summarizeCorrections(DetectionTask task) {
        if (task == null || task.getReviewAnnotationsJson() == null || task.getReviewAnnotationsJson().isBlank()) {
            return CorrectionSummary.empty();
        }
        JsonNode root;
        try {
            root = json.readTree(task.getReviewAnnotationsJson());
        } catch (IOException ignored) {
            return CorrectionSummary.empty();
        }
        if (root == null || !root.isObject()) return CorrectionSummary.empty();
        List<String> sourceKeys = readOriginalKeys(task.getOriginalImageKeysJson());
        if (sourceKeys.isEmpty()) return CorrectionSummary.empty();

        int editedImages = 0;
        int labelChanged = 0;
        int added = 0;
        int removed = 0;
        int boxAdjusted = 0;
        Map<String, Integer> transitionCounts = new LinkedHashMap<>();
        Map<String, Integer> addedCounts = new LinkedHashMap<>();
        Map<String, Integer> removedCounts = new LinkedHashMap<>();
        JsonNode cachedReport = null;
        boolean triedReport = false;

        for (String sourceKey : sourceKeys) {
            String entryKey = digest(run(task) + "\n" + sourceKey);
            JsonNode node = root.get(entryKey);
            if (node == null || !node.isObject()) continue;
            Edition saved;
            try {
                saved = json.treeToValue(node, Edition.class);
            } catch (IOException ignored) {
                continue;
            }
            if (saved == null) continue;
            List<Target> baseline = saved.baselineTargets();
            if (baseline == null) {
                if (!triedReport) {
                    triedReport = true;
                    try { cachedReport = loadReport(task); } catch (Exception ignored) { cachedReport = null; }
                }
                baseline = extractReportTargets(cachedReport, sourceKey);
            }
            editedImages++;
            if (baseline == null) continue;
            ImageDiff diff = computeImageDiff(baseline, saved.targets());
            labelChanged += diff.labelChanged;
            added += diff.added;
            removed += diff.removed;
            boxAdjusted += diff.boxAdjusted;
            diff.transitions.forEach((k, v) -> transitionCounts.merge(k, v, Integer::sum));
            diff.addedByLabel.forEach((k, v) -> addedCounts.merge(k, v, Integer::sum));
            diff.removedByLabel.forEach((k, v) -> removedCounts.merge(k, v, Integer::sum));
        }

        if (editedImages == 0) return CorrectionSummary.empty();
        int total = labelChanged + added + removed + boxAdjusted;
        return new CorrectionSummary(
                editedImages, total, labelChanged, added, removed, boxAdjusted,
                toTransitionList(transitionCounts), toLabelCountList(addedCounts), toLabelCountList(removedCounts)
        );
    }

    public DashboardCorrectionSummary summarizeDashboardCorrections(DashboardScope scope) {
        DashboardScope effectiveScope = scope == null ? DashboardScope.ACCOUNT : scope;
        var sqlScope = effectiveScope.forAggregate(access, "dt.");
        String sql = """
                SELECT dt.task_id, dt.dispatch_id, dt.last_finished_event_id, dt.result_json_oss_key,
                       dt.original_image_keys_json, dt.review_annotations_json
                  FROM detection_task dt
                 WHERE dt.review_annotations_json IS NOT NULL
                   AND JSON_LENGTH(dt.review_annotations_json) > 0
                   AND (%s)
                """.formatted(sqlScope.predicate());
        var namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        List<DetectionTask> candidates = namedJdbc.query(sql, sqlScope.parameters(), (rs, rowNum) -> {
            var task = new DetectionTask();
            task.setTaskId(rs.getString("task_id"));
            task.setDispatchId(rs.getString("dispatch_id"));
            task.setLastFinishedEventId(rs.getString("last_finished_event_id"));
            task.setResultJsonOssKey(rs.getString("result_json_oss_key"));
            task.setOriginalImageKeysJson(rs.getString("original_image_keys_json"));
            task.setReviewAnnotationsJson(rs.getString("review_annotations_json"));
            return task;
        });
        return aggregateCorrections(candidates);
    }

    DashboardCorrectionSummary aggregateCorrections(List<DetectionTask> tasksToAggregate) {
        if (tasksToAggregate == null || tasksToAggregate.isEmpty()) return DashboardCorrectionSummary.empty();
        int editedTasks = 0;
        int editedImages = 0;
        int labelChanged = 0;
        int added = 0;
        int removed = 0;
        int boxAdjusted = 0;
        Map<String, Integer> transitionCounts = new LinkedHashMap<>();
        Map<String, Integer> addedCounts = new LinkedHashMap<>();
        Map<String, Integer> removedCounts = new LinkedHashMap<>();

        for (DetectionTask task : tasksToAggregate) {
            CorrectionSummary summary = summarizeCorrections(task);
            if (summary.editedImageCount() <= 0) continue;
            editedTasks++;
            editedImages += summary.editedImageCount();
            labelChanged += summary.labelChangedCount();
            added += summary.addedCount();
            removed += summary.removedCount();
            boxAdjusted += summary.boxAdjustedCount();
            for (var t : summary.transitions()) {
                transitionCounts.merge(t.fromLabel() + "\u0000" + t.toLabel(), t.count(), Integer::sum);
            }
            for (var a : summary.added()) {
                addedCounts.merge(a.label(), a.count(), Integer::sum);
            }
            for (var r : summary.removed()) {
                removedCounts.merge(r.label(), r.count(), Integer::sum);
            }
        }
        if (editedTasks == 0) return DashboardCorrectionSummary.empty();
        int total = labelChanged + added + removed + boxAdjusted;
        return new DashboardCorrectionSummary(
                editedTasks, editedImages, total, labelChanged, added, removed, boxAdjusted,
                toTransitionList(transitionCounts), toLabelCountList(addedCounts), toLabelCountList(removedCounts)
        );
    }

    public SingleImagePreviewService.Preview previewWithModel(
            String id, String sourceKey, Integer modelId, BigDecimal threshold, String callConfigId) {
        var task = task(id, sourceKey, false);
        var call = modelCalls.invocation(callConfigId, modelId, threshold, null, null);
        try (var stream = open(task, sourceKey)) {
            return previewService.detect(stream, -1L, call);
        } catch (BusinessException expected) {
            throw expected;
        } catch (IOException error) {
            throw new BusinessException(409, "当前无法读取复检原图，请稍后重试");
        }
    }

    public View save(String id, Save input) {
        if (input == null || input.revision() == null || input.revision() < 0 || input.basis() == null)
            throw new BusinessException(400, "缺少标注版本");
        var initial = task(id, input.sourceKey(), false);
        var actor = users.authenticated();
        requireEditor(initial, actor);
        var model = model(initial, input.sourceKey());
        if (!model.basis().equals(input.basis())) throw conflict();
        validate(input.targets(), model);
        return transactions.execute(status -> {
            var currentActor = users.lockCurrent(actor.userId(), actor.username());
            var locked = task(id, input.sourceKey(), true);
            requireEditor(locked, currentActor);
            if (!run(locked).equals(run(initial))) throw conflict();
            var previous = edition(locked, input.sourceKey());
            long revision = previous == null ? 0 : previous.revision();
            if (input.revision() != revision) {
                if (previous != null && revision-1 == input.revision() && previous.userId() == currentActor.userId()
                        && previous.targets().equals(input.targets())) {
                    return new View(true, previous, model, diffSingleImage(model.targets(), previous.targets()), summarizeCorrections(locked));
                }
                throw conflict();
            }
            var saved = new Edition(revision+1, currentActor.userId(), currentActor.username(), Instant.now().toString(),
                    model.width(), model.height(), List.copyOf(input.targets()), List.copyOf(model.targets()));
            jdbc.update("UPDATE detection_task SET review_annotations_json=JSON_SET(COALESCE(review_annotations_json,JSON_OBJECT()),?,CAST(? AS JSON)) WHERE id=?",
                    path(locked,input.sourceKey()), json.valueToTree(saved).toString(), locked.getId());
            String updatedJson = jdbc.queryForObject("SELECT review_annotations_json FROM detection_task WHERE id=?", String.class, locked.getId());
            locked.setReviewAnnotationsJson(updatedJson);
            return new View(true, saved, model, diffSingleImage(model.targets(), saved.targets()), summarizeCorrections(locked));
        });
    }

    private DetectionTask task(String id, String key, boolean lock) {
        var query = new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId,id);
        if (lock) query.last("FOR UPDATE");
        var task = tasks.selectOne(query);
        if (task == null) throw new BusinessException(404, "任务不存在或无访问权限");
        access.assertCanAccess(task, SecurityContextHolder.getContext().getAuthentication());
        if (key == null || key.isBlank() || key.length()>1024 || !contains(task.getOriginalImageKeysJson(), key))
            throw new BusinessException(404, "原图不属于当前任务");
        return task;
    }

    private boolean editable(DetectionTask task, BusinessUserDirectory.Identity actor) {
        try { DetectionQualityWorkflow.assertReviewable(task); }
        catch (BusinessException closed) { return false; }
        return access.canOperateQuality(task,actor)
                && IndependentVerification.blockedReason(verification.detector(task.getTaskId()), actor.userId()) == null;
    }
    private void requireEditor(DetectionTask task, BusinessUserDirectory.Identity actor) {
        DetectionQualityWorkflow.assertReviewable(task);
        if (!access.canOperateQuality(task,actor)) throw new BusinessException(403,"仅受派检测员工或主管可调整标注");
        verification.check(task.getTaskId(), actor.userId());
    }
    private String run(DetectionTask task) {
        return task.getTaskId()+"\n"+task.getDispatchId()+"\n"+task.getLastFinishedEventId()+"\n"+task.getResultJsonOssKey();
    }
    private String path(DetectionTask task, String key) {
        return "$.\""+digest(run(task)+"\n"+key)+"\"";
    }
    private static String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private Edition edition(DetectionTask task, String key) {
        String value = jdbc.queryForObject("SELECT JSON_EXTRACT(review_annotations_json,?) FROM detection_task WHERE id=?",
                String.class,path(task,key),task.getId());
        try { return value == null ? null : json.readValue(value, Edition.class); }
        catch (IOException e) { throw new BusinessException(409,"已保存的人工标注读取失败"); }
    }
    private boolean contains(String keys, String key) {
        try {
            if (keys != null) for (var node : json.readTree(keys)) if (key.equals(node.textValue())) return true;
            return false;
        } catch (IOException e) { throw new BusinessException(409,"任务图片清单无法核对"); }
    }
    private static BusinessException conflict() { return new BusinessException(409,"标注版本已变化，请重新打开后调整"); }

    static void validate(List<Target> targets, Model model) {
        if (targets == null || targets.size()>300)
            throw new BusinessException(400,"单张图片的检测框数量须在 0 到 300 之间");
        for (var target : targets) {
            if (target == null || target.label()==null || !LABELS.contains(target.label()) || target.box()==null || target.box().size()!=4)
                throw new BusinessException(400,"框或类别无效");
            var b=target.box();
            if (b.stream().anyMatch(n -> n==null || !Double.isFinite(n)) || b.get(0)<0 || b.get(1)<0
                    || b.get(2)>model.width() || b.get(3)>model.height() || b.get(0)>=b.get(2) || b.get(1)>=b.get(3))
                throw new BusinessException(400,"标注框须位于图片内且有可见面积");
        }
    }

    public JsonNode loadReport(DetectionTask task) {
        if (task.getResultJsonOssKey()==null) throw new BusinessException(409,"此任务没有模型坐标文件");
        try (var stream=open(task,task.getResultJsonOssKey())) {
            byte[] bytes=stream.readNBytes(16*1024*1024+1);
            if (bytes.length>16*1024*1024) throw new BusinessException(413,"坐标文件过大");
            return json.readTree(bytes);
        } catch (BusinessException expected) { throw expected; }
        catch (Exception e) { throw new BusinessException(409,"当前无法读取模型坐标或标注图"); }
    }

    private Model model(DetectionTask task, String sourceKey) {
        return model(task, sourceKey, null);
    }

    private Model model(DetectionTask task, String sourceKey, JsonNode preloadedReport) {
        if (task.getResultJsonOssKey()==null) throw new BusinessException(409,"此任务没有模型坐标文件");
        try {
            JsonNode report = preloadedReport != null ? preloadedReport : loadReport(task);
            JsonNode row=null;
            for (var item : report.path("results")) if (sourceKey.equals(item.path("sourceKey").textValue())) {
                if (row!=null) throw new BusinessException(409,"模型记录中有多份同名原图");
                row=item;
            }
            if (row==null || !row.path("detections").isArray() || row.path("detections").size()>300)
                throw new BusinessException(409,"这张图片缺少可编辑的模型坐标");
            String preview=row.path("previewKey").asText("");
            if (preview.isBlank() || !contains(task.getPreviewImageKeysJson(),preview))
                throw new BusinessException(409,"没有找到本次推理的标注图");
            int width,height;
            try (var stream=open(task,preview); var input=new MemoryCacheImageInputStream(stream)) {
                var readers=ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException("unreadable image");
                var reader=readers.next();
                try { reader.setInput(input,true,true); width=reader.getWidth(0); height=reader.getHeight(0); }
                finally { reader.dispose(); }
            }
            if (width<1 || height<1 || (long)width*height>40_000_000) throw new IOException("unsupported image size");
            var targets=new ArrayList<Target>();
            for (var d : row.path("detections")) {
                var box=new ArrayList<Double>();
                for (var n : d.path("box")) { if (!n.isNumber()) throw new IOException("invalid coordinate"); box.add(n.doubleValue()); }
                targets.add(new Target(d.path("label").asText(),box));
            }
            var result=new Model(digest(run(task)+"\n"+sourceKey+"\n"+row+"\n"+width+"x"+height),width,height,targets);
            validate(targets,result);
            return result;
        } catch (BusinessException expected) { throw expected; }
        catch (Exception e) { throw new BusinessException(409,"当前无法读取模型坐标或标注图"); }
    }

    public Set<String> successfulSources(DetectionTask task) {
        try (var stream=open(task,task.getResultJsonOssKey())) {
            byte[] bytes=stream.readNBytes(16*1024*1024+1);
            if (bytes.length>16*1024*1024) throw new IOException("report too large");
            var sources=new HashSet<String>();
            for (var row:json.readTree(bytes).path("results")) {
                String source=row.path("sourceKey").asText();
                if (!contains(task.getOriginalImageKeysJson(),source) || !contains(task.getPreviewImageKeysJson(),row.path("previewKey").asText())
                        || !sources.add(source)) throw new IOException("invalid result manifest");
            }
            if (task.getSuccessfulImages()==null || sources.size()!=task.getSuccessfulImages()) throw new IOException("result count differs");
            return sources;
        } catch (Exception failure) { throw new BusinessException(409,"无法核对部分成功任务的结果清单"); }
    }

    public record Exported(byte[] jpeg, long revision, List<Target> targets) {}
    public record CopyCandidate(String previewKey, long revision, List<Target> targets) {}

    /**
     * When the reviewer did not modify annotations for {@code sourceKey}, the existing
     * model-rendered preview image in OSS can be copied server-side into the JY archive
     * without downloading/re-encoding the JPEG. Returns null when edited or ineligible.
     */
    public CopyCandidate fastCopyCandidate(DetectionTask task, String sourceKey, JsonNode preloadedReport) {
        if (preloadedReport == null || !contains(task.getOriginalImageKeysJson(), sourceKey)) return null;
        if (edition(task, sourceKey) != null) return null;
        JsonNode row = null;
        for (var item : preloadedReport.path("results")) {
            if (sourceKey.equals(item.path("sourceKey").textValue())) {
                if (row != null) return null;
                row = item;
            }
        }
        if (row == null || !row.path("detections").isArray() || row.path("detections").size() > 300) return null;
        String preview = row.path("previewKey").asText("");
        if (preview.isBlank() || !contains(task.getPreviewImageKeysJson(), preview)) return null;
        var targets = new ArrayList<Target>();
        for (var d : row.path("detections")) {
            var box = new ArrayList<Double>();
            for (var n : d.path("box")) {
                if (!n.isNumber()) return null;
                box.add(n.doubleValue());
            }
            String label = d.path("label").asText();
            if (!LABELS.contains(label) || box.size() != 4) return null;
            targets.add(new Target(label, box));
        }
        return new CopyCandidate(preview, 0L, List.copyOf(targets));
    }

    /** Called with a locked, authorized task by final review submission. */
    public Exported exportImage(DetectionTask task, String sourceKey) {
        return exportImage(task, sourceKey, null);
    }

    public Exported exportImage(DetectionTask task, String sourceKey, JsonNode preloadedReport) {
        if (!contains(task.getOriginalImageKeysJson(),sourceKey)) throw new BusinessException(409,"复检图片不属于当前任务");
        var model=model(task,sourceKey,preloadedReport);
        var saved=edition(task,sourceKey);
        var targets=saved==null?model.targets():saved.targets();
        validate(targets,model);
        try (var stream=open(task,sourceKey)) {
            byte[] source=stream.readNBytes(26214401);
            if (source.length>26214400) throw new IOException("image too large");
            // Inspect dimensions before full decode to bound image allocations.
            try (var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
                var readers=ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException("unreadable image");
                var reader=readers.next();
                try { reader.setInput(input,true,true);
                    if (reader.getWidth(0)!=model.width() || reader.getHeight(0)!=model.height()) throw new IOException("image changed");
                } finally { reader.dispose(); }
            }
            var original=ImageIO.read(new ByteArrayInputStream(source));
            var image=new java.awt.image.BufferedImage(model.width(),model.height(),java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics=image.createGraphics();
            try {
                graphics.drawImage(original,0,0,null);
                graphics.setColor(new java.awt.Color(0,125,85));
                graphics.setStroke(new java.awt.BasicStroke(Math.max(2,model.width()/500f)));
                graphics.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF,java.awt.Font.BOLD,Math.max(12,model.width()/55)));
                for (var target:targets) {
                    var b=target.box();
                    int x=b.get(0).intValue(),y=b.get(1).intValue();
                    graphics.drawRect(x,y,(int)Math.ceil(b.get(2)-b.get(0)),(int)Math.ceil(b.get(3)-b.get(1)));
                    graphics.drawString(target.label(),x,Math.max(graphics.getFontMetrics().getAscent(),y-4));
                }
            } finally { graphics.dispose(); }
            var out=new ByteArrayOutputStream();
            if (!ImageIO.write(image,"jpg",out)) throw new IOException("JPEG encoder unavailable");
            return new Exported(out.toByteArray(),saved==null?0:saved.revision(),targets);
        } catch (IOException error) { throw new BusinessException(409,"复检原图读取或生成失败，请核对图片后重试"); }
    }

    private List<String> readOriginalKeys(String keysJson) {
        if (keysJson == null || keysJson.isBlank()) return List.of();
        try {
            var node = json.readTree(keysJson);
            if (!node.isArray()) return List.of();
            var list = new ArrayList<String>();
            for (var item : node) if (item.isTextual() && !item.textValue().isBlank()) list.add(item.textValue());
            return list;
        } catch (IOException ignored) {
            return List.of();
        }
    }

    private List<Target> safeBaselineFromReport(DetectionTask task, String sourceKey, JsonNode preloadedReport) {
        try {
            JsonNode report = preloadedReport != null ? preloadedReport : loadReport(task);
            return extractReportTargets(report, sourceKey);
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<Target> extractReportTargets(JsonNode report, String sourceKey) {
        if (report == null || sourceKey == null) return null;
        JsonNode row = null;
        for (var item : report.path("results")) {
            if (sourceKey.equals(item.path("sourceKey").textValue())) {
                if (row != null) return null;
                row = item;
            }
        }
        if (row == null || !row.path("detections").isArray()) return null;
        var targets = new ArrayList<Target>();
        for (var d : row.path("detections")) {
            String label = d.path("label").asText();
            var box = new ArrayList<Double>();
            for (var n : d.path("box")) {
                if (n.isNumber()) box.add(n.doubleValue());
            }
            if (LABELS.contains(label) && box.size() == 4) {
                targets.add(new Target(label, List.copyOf(box)));
            }
        }
        return targets;
    }

    private static final class ImageDiff {
        int labelChanged;
        int added;
        int removed;
        int boxAdjusted;
        final Map<String, Integer> transitions = new LinkedHashMap<>();
        final Map<String, Integer> addedByLabel = new LinkedHashMap<>();
        final Map<String, Integer> removedByLabel = new LinkedHashMap<>();
    }

    static CorrectionSummary diffSingleImage(List<Target> before, List<Target> after) {
        ImageDiff diff = computeImageDiff(before, after);
        int total = diff.labelChanged + diff.added + diff.removed + diff.boxAdjusted;
        return new CorrectionSummary(
                1, total, diff.labelChanged, diff.added, diff.removed, diff.boxAdjusted,
                toTransitionList(diff.transitions), toLabelCountList(diff.addedByLabel), toLabelCountList(diff.removedByLabel)
        );
    }

    private static ImageDiff computeImageDiff(List<Target> beforeList, List<Target> afterList) {
        var before = beforeList == null ? List.<Target>of() : beforeList;
        var after = afterList == null ? List.<Target>of() : afterList;
        var diff = new ImageDiff();
        boolean[] matchedBefore = new boolean[before.size()];
        boolean[] matchedAfter = new boolean[after.size()];

        record Pair(int bi, int ai, double score, boolean sameLabel) {}
        var candidates = new ArrayList<Pair>();
        for (int i = 0; i < before.size(); i++) {
            for (int j = 0; j < after.size(); j++) {
                double score = iou(before.get(i).box(), after.get(j).box());
                if (score >= 0.30) {
                    boolean same = Objects.equals(before.get(i).label(), after.get(j).label());
                    candidates.add(new Pair(i, j, score, same));
                }
            }
        }
        candidates.sort((p1, p2) -> {
            int cmp = Double.compare(p2.score(), p1.score());
            if (cmp != 0) return cmp;
            cmp = Boolean.compare(p2.sameLabel(), p1.sameLabel());
            if (cmp != 0) return cmp;
            cmp = Integer.compare(p1.bi(), p2.bi());
            return cmp != 0 ? cmp : Integer.compare(p1.ai(), p2.ai());
        });

        for (var pair : candidates) {
            if (matchedBefore[pair.bi()] || matchedAfter[pair.ai()]) continue;
            matchedBefore[pair.bi()] = true;
            matchedAfter[pair.ai()] = true;
            recordMatchedPair(before.get(pair.bi()), after.get(pair.ai()), diff);
        }

        // If box count is unchanged, match remaining same-index boxes (e.g. a box dragged far from its original position).
        if (before.size() == after.size()) {
            for (int i = 0; i < before.size(); i++) {
                if (!matchedBefore[i] && !matchedAfter[i]) {
                    matchedBefore[i] = true;
                    matchedAfter[i] = true;
                    recordMatchedPair(before.get(i), after.get(i), diff);
                }
            }
        }

        for (int i = 0; i < before.size(); i++) {
            if (!matchedBefore[i]) {
                diff.removed++;
                diff.removedByLabel.merge(before.get(i).label(), 1, Integer::sum);
            }
        }
        for (int j = 0; j < after.size(); j++) {
            if (!matchedAfter[j]) {
                diff.added++;
                diff.addedByLabel.merge(after.get(j).label(), 1, Integer::sum);
            }
        }
        return diff;
    }

    private static void recordMatchedPair(Target before, Target after, ImageDiff diff) {
        if (!Objects.equals(before.label(), after.label())) {
            diff.labelChanged++;
            diff.transitions.merge(before.label() + "\u0000" + after.label(), 1, Integer::sum);
        } else if (maxBoxDelta(before.box(), after.box()) >= 1.0) {
            diff.boxAdjusted++;
        }
    }

    private static double iou(List<Double> a, List<Double> b) {
        if (a == null || b == null || a.size() != 4 || b.size() != 4) return 0.0;
        double interLeft = Math.max(a.get(0), b.get(0));
        double interTop = Math.max(a.get(1), b.get(1));
        double interRight = Math.min(a.get(2), b.get(2));
        double interBottom = Math.min(a.get(3), b.get(3));
        double interArea = Math.max(0.0, interRight - interLeft) * Math.max(0.0, interBottom - interTop);
        if (interArea <= 0.0) return 0.0;
        double areaA = Math.max(0.0, a.get(2) - a.get(0)) * Math.max(0.0, a.get(3) - a.get(1));
        double areaB = Math.max(0.0, b.get(2) - b.get(0)) * Math.max(0.0, b.get(3) - b.get(1));
        double union = areaA + areaB - interArea;
        return union > 0.0 ? interArea / union : 0.0;
    }

    private static double maxBoxDelta(List<Double> a, List<Double> b) {
        if (a == null || b == null || a.size() != 4 || b.size() != 4) return 0.0;
        double max = 0.0;
        for (int i = 0; i < 4; i++) max = Math.max(max, Math.abs(a.get(i) - b.get(i)));
        return max;
    }

    private static List<LabelTransition> toTransitionList(Map<String, Integer> map) {
        return map.entrySet().stream()
                .map(e -> {
                    String[] parts = e.getKey().split("\u0000", 2);
                    return new LabelTransition(parts[0], parts.length > 1 ? parts[1] : "", e.getValue());
                })
                .sorted(Comparator.comparingInt(LabelTransition::count).reversed()
                        .thenComparing(LabelTransition::fromLabel)
                        .thenComparing(LabelTransition::toLabel))
                .toList();
    }

    private static List<LabelCount> toLabelCountList(Map<String, Integer> map) {
        return map.entrySet().stream()
                .map(e -> new LabelCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(LabelCount::count).reversed()
                        .thenComparing(LabelCount::label))
                .toList();
    }

    private InputStream open(DetectionTask task, String key) throws IOException {
        if (key.startsWith("detection/folder-results/") && folderResults!=null && !folderResults.isBlank()) {
            String prefix="detection/folder-results/"+task.getTaskId()+"/"+task.getDispatchId()+"/";
            if (!key.startsWith(prefix) || !task.getTaskId().matches("det_folder_[a-f0-9]{32}") ||
                    task.getDispatchId()==null || !task.getDispatchId().matches("[a-f0-9-]{36}")) throw new IOException("wrong local run");
            String name=key.substring(prefix.length());
            if (name.isBlank() || name.equals(".") || name.equals("..") || name.contains("/") || name.contains("\\")) throw new IOException("invalid result name");
            return Files.newInputStream(Path.of(folderResults,task.getTaskId(),task.getDispatchId(),name));
        }
        // Both keys originate in validated task-owned result records. Close the OSS response with the stream.
        var object=storage.open(key,false);
        return object.getObjectContent();
    }
}
