package com.ruanzhu.doorhandle.module.detection.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
    public record Edition(long revision, long userId, String employee, String savedAt, int width, int height, List<Target> targets) {}
    public record Model(String basis, int width, int height, List<Target> targets) {}
    public record View(boolean editable, Edition edition, Model model) {}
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
        return new View(editable(task, actor), edition(task, sourceKey), withModel ? model(task, sourceKey) : null);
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
                        && previous.targets().equals(input.targets())) return new View(true,previous,model);
                throw conflict();
            }
            var saved = new Edition(revision+1, currentActor.userId(), currentActor.username(), Instant.now().toString(),
                    model.width(), model.height(), List.copyOf(input.targets()));
            jdbc.update("UPDATE detection_task SET review_annotations_json=JSON_SET(COALESCE(review_annotations_json,JSON_OBJECT()),?,CAST(? AS JSON)) WHERE id=?",
                    path(locked,input.sourceKey()), json.valueToTree(saved).toString(), locked.getId());
            return new View(true, saved, model);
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
