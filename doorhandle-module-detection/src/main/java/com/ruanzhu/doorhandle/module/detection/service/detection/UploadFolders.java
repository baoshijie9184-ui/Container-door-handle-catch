package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import java.util.regex.Pattern;

/** Physical OSS destinations are issued from the bound employee and the official stage numbers. */
public final class UploadFolders {
    public static final String ROOT = "CDHC";
    public static final String SUPERVISORS = "主管", STAFF = "员工";
    public static final String UPLOAD = "上传图片", DETECTION = "检测图片", REVIEW = "复检图片";
    private static final String ORIGINAL = "/Original/";
    private static final String IMAGES = "images/";
    private static final Pattern NUMBERED_UPLOAD = Pattern.compile(
            "^CDHC/(?:主管/SUP|员工/DET)-[0-9]{3}/SC/(SC-[0-9]{3,})/(?:images/)?$");
    private static final Pattern OLD_UPLOAD = Pattern.compile(
            "^CDHC/(?:主管|员工)/上传图片/[^/]+/[^/]+/(?:images/)?$");
    private UploadFolders() {}

    public static String root(String base) { return ROOT + "/"; }

    private static String owner(boolean supervisor,String employeeNumber) {
        String prefix=supervisor ? "SUP-" : "DET-";
        if (employeeNumber==null || !employeeNumber.matches(prefix+"0?[0-9]{3}"))
            throw new BusinessException(409,"操作账号缺少有效工号，请核对人员绑定");
        String number=employeeNumber.substring(employeeNumber.length()-3);
        if ("000".equals(number)) throw new BusinessException(409,"操作账号工号无效");
        return ROOT+"/"+(supervisor?SUPERVISORS:STAFF)+"/"+prefix+number+"/";
    }

    private static String number(String value,String stage) {
        String normalized=TaskNumbers.normalize(value);
        if (normalized==null || !normalized.equals(value) || !normalized.startsWith(stage+"-"))
            throw new BusinessException(409,"缺少对应的正式业务编号 "+stage);
        return normalized+"/";
    }

    public static String batch(boolean supervisor,String employee,String upload) {
        return owner(supervisor,employee)+"SC/"+number(upload,"SC")+IMAGES;
    }

    public static String detection(boolean supervisor,String employee,String detection) {
        return owner(supervisor,employee)+"JC/"+number(detection,"JC");
    }

    public static String review(boolean supervisor,String employee,String review) {
        return owner(supervisor,employee)+"FJ/"+number(review,"FJ");
    }

    public static String attempt(String prefix,String runId) {
        if (runId==null || !runId.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"))
            throw new IllegalArgumentException("无效批次运行编号");
        return prefix+"runs/"+runId+"/";
    }

    public static boolean isImagePrefix(String prefix) {
        return prefix!=null && prefix.endsWith("/"+IMAGES)
                && (prefix.endsWith(ORIGINAL+IMAGES) || NUMBERED_UPLOAD.matcher(prefix).matches()
                || OLD_UPLOAD.matcher(prefix).matches());
    }

    public static String originalDirectory(String prefix) {
        return isImagePrefix(prefix)?prefix.substring(0,prefix.length()-IMAGES.length()):prefix;
    }

    public static String metadataKey(String imagePrefix) {
        String directory=originalDirectory(imagePrefix);
        if (directory==null || !(directory.endsWith(ORIGINAL) || NUMBERED_UPLOAD.matcher(directory).matches()
                || OLD_UPLOAD.matcher(directory).matches()))
            throw new BusinessException(409,"原图目录不完整，暂无法保存元数据文件");
        return directory+"metadata.json";
    }

    public static String uploadEmployee(String prefix) {
        if (NUMBERED_UPLOAD.matcher(prefix).matches()) return prefix.split("/")[2];
        if (OLD_UPLOAD.matcher(prefix).matches()) return prefix.split("/")[3];
        throw new BusinessException(409,"无法核对上传工号");
    }
}
