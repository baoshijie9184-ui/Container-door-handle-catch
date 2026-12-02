package com.ruanzhu.doorhandle.module.detection.service;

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
}
