package com.ruanzhu.doorhandle.module.detection.service;

import java.util.Locale;

/** Current names for business labels recorded by earlier versions. */
public final class InspectionTerms {
    private InspectionTerms() {}

    public static String reportTitle(String title) {
        return title == null ? null : title.replace("质检报告", "检测报告");
    }

    public static String reviewStation(String station) {
        if (station == null) return null;
        return switch (station) {
            case "人工校验" -> "人工复检";
            case "门把手校验" -> "门把手复检";
            default -> station.replace("质检站", "复检站");
        };
    }

    public static String reviewConclusion(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "CONFIRMED_DEFECT", "DEFECT", "DEFECT_CONFIRMED" -> "确认缺陷";
            case "FALSE_POSITIVE" -> "误报";
            case "NORMAL_RELEASE", "PASS" -> "正常放行";
            case "NEEDS_RECHECK", "RECHECK", "RECHECK_REQUIRED" -> "需二次复查";
            case "REJECT" -> "复检拒绝";
            default -> code.trim();
        };
    }

    public static String dispositionAction(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "RELEASE" -> "正常放行";
            case "REWORK" -> "返工处理";
            case "RECHECK" -> "安排重新检测";
            case "HOLD" -> "待进一步处置";
            case "SCRAP" -> "隔离处理";
            case "ARCHIVE" -> "完成留存";
            default -> code.trim();
        };
    }

    public static String reworkResult(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "FIXED" -> "已修复";
            case "SCRAPPED" -> "已隔离处理";
            case "RECHECK_NEEDED" -> "需重新检测";
            default -> code.trim();
        };
    }

    public static String reviewStatus(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "PENDING" -> "待复检";
            case "REVIEWING" -> "复检中";
            case "REVIEWED" -> "已复检";
            case "SKIPPED" -> "已跳过复检";
            default -> code.trim();
        };
    }

    public static String detectionStatus(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "UPLOADING" -> "上传中";
            case "UPLOADED", "READY", "QUEUED", "PENDING" -> "待初次检测";
            case "DETECTING", "RUNNING", "UPLOADING_RESULT" -> "初次检测中";
            case "COMPLETED" -> "初次检测完成";
            case "PARTIAL_FAILED" -> "初次检测部分失败";
            case "FAILED" -> "初次检测失败";
            case "CANCELLED" -> "已取消";
            default -> code.trim();
        };
    }

    public static String flowStatus(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "DETECTING" -> "初次检测中";
            case "PENDING_REVIEW" -> "待分派复检";
            case "REVIEWING" -> "复检中";
            case "REVIEWED", "CONFIRMED" -> "复检已确认";
            case "REWORK_REQUIRED" -> "待返工";
            case "RECHECK_REQUIRED" -> "待重新检测";
            case "HOLD" -> "待进一步处置";
            case "RELEASED" -> "已放行";
            case "SCRAPPED" -> "已隔离处理";
            case "ARCHIVED" -> "已完成";
            case "FAILED" -> "检测异常";
            default -> code.trim();
        };
    }

    public static String dispositionStatus(String code) {
        if (code == null || code.isBlank()) return null;
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "PENDING" -> "待处置";
            case "DISPOSED" -> "已记录处置";
            default -> code.trim();
        };
    }
}
