package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.ruanzhu.doorhandle.common.BusinessException;
import java.text.Normalizer;

/** Archive stages belong to their actual operators; destinations are derived only by the server. */
public final class UploadFolders {
    public static final String ROOT = "CDHC";
    public static final String SUPERVISORS = "主管", STAFF = "员工";
    public static final String UPLOAD = "上传图片", DETECTION = "检测图片", REVIEW = "质检图片";
    private static final String ORIGINAL = "/Original/";
    private static final String IMAGES = "images/";
    private UploadFolders() {}

    public static String root(String base) { return ROOT + "/"; }

    private static String operator(boolean supervisor, String employeeNumber, String stage) {
        if (employeeNumber == null || !employeeNumber.matches("[\\p{L}\\p{N}_-]{1,50}")
                || !employeeNumber.startsWith(supervisor ? "SUP-" : "DET-"))
            throw new BusinessException(409, "操作账号缺少有效工号，请核对人员绑定");
        return ROOT + "/" + (supervisor ? SUPERVISORS : STAFF) + "/" + stage + "/" + employeeNumber + "/";
    }

    public static String artifact(boolean supervisor, String employeeNumber, String stage, String taskId, String runId) {
        if (!java.util.Set.of(DETECTION, REVIEW).contains(stage) || taskId == null || !taskId.matches("det_[a-zA-Z0-9_]+")
                || runId == null || !runId.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("无效归档标识");
        String prefix = operator(supervisor, employeeNumber, stage) + taskId + "/" + runId + "/";
        if (prefix.length() > 255) throw new BusinessException(400,"归档目录过长");
        return prefix;
    }

    public static boolean isImagePrefix(String prefix) {
        return prefix != null && (prefix.endsWith(ORIGINAL + IMAGES) || prefix.startsWith(ROOT + "/") && prefix.contains("/" + UPLOAD + "/") && prefix.endsWith("/" + IMAGES));
    }

    public static String originalDirectory(String prefix) {
        return isImagePrefix(prefix) ? prefix.substring(0, prefix.length() - IMAGES.length()) : prefix;
    }

    public static String metadataKey(String imagePrefix) {
        String originalPrefix = originalDirectory(imagePrefix);
        if (originalPrefix == null || !(originalPrefix.endsWith(ORIGINAL) || originalPrefix.startsWith(ROOT + "/") && originalPrefix.contains("/" + UPLOAD + "/") && originalPrefix.endsWith("/"))) {
            throw new BusinessException(409, "原图目录不完整，暂无法保存元数据文件");
        }
        return originalPrefix + "metadata.json";
    }

    public static String batch(String base, boolean supervisor, String employeeNumber, String batchName, String taskId) {
        if (employeeNumber == null || !employeeNumber.matches("[\\p{L}\\p{N}_-]{1,50}")
                || !employeeNumber.startsWith(supervisor ? "SUP-" : "DET-"))
            throw new BusinessException(409, "上传账号缺少可用于 OSS 目录的有效工号，请核对人员绑定");
        if (taskId == null || !taskId.matches("det_[a-zA-Z0-9_]+")) throw new IllegalArgumentException("无效任务编号");
        String name = Normalizer.normalize(batchName, Normalizer.Form.NFKC)
                .replaceAll("[/\\\\\\p{Cc}]", "_").strip();
        String prefix = operator(supervisor, employeeNumber, UPLOAD)
                + name + "_" + taskId + "/" + IMAGES;
        if (prefix.codePointCount(0,prefix.length())+22>255)
            throw new BusinessException(400,"批次目录名称过长，请缩短后上传");
        return prefix;
    }
}
