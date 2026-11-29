package com.ruanzhu.doorhandle.module.device.service;

import com.ruanzhu.doorhandle.common.BusinessException;
import java.util.Map;
import java.util.regex.Pattern;

public final class EmployeeNumbers {
    private static final Map<String, String> PREFIXES = Map.of(
            "SUPERVISOR", "SUP", "DETECTION", "DET", "COLLECTION", "COL", "MAINTENANCE", "MNT");
    private static final Pattern PREFIX = Pattern.compile("^(?:EMP|SUP|DET|COL|MNT)-", Pattern.CASE_INSENSITIVE);

    private EmployeeNumbers() {}

    public static String forNewStaff(String position, String number) {
        if (!java.util.Set.of("DETECTION", "COLLECTION", "MAINTENANCE").contains(position == null ? "" : position)) {
            throw new BusinessException(400, "只能新增检测、采集或维修人员");
        }
        String prefix = PREFIXES.get(position);
        String value = number == null ? "" : number.strip().toUpperCase(java.util.Locale.ROOT);
        if (value.matches("[0-9]{3}")) value = prefix + "-" + value;
        if (!value.matches(prefix + "-(?!000)[0-9]{3}")) {
            throw new BusinessException(400, "该岗位工号须为 " + prefix + "- 加三位数字，序号范围 001—999");
        }
        return value;
    }

    public static String forPosition(String position, String number) {
        String prefix = position == null ? null : PREFIXES.get(position);
        if (prefix == null) {
            throw new BusinessException(400, "请选择有效的人员岗位");
        }
        String suffix = number == null ? "" : PREFIX.matcher(number.strip()).replaceFirst("");
        if (suffix.isBlank()) {
            throw new BusinessException(400, "请填写员工编号的序号");
        }
        if (suffix.matches("0[0-9]{3}")) suffix = suffix.substring(1);
        String result = prefix + "-" + suffix;
        if (result.codePointCount(0, result.length()) > 50) {
            throw new BusinessException(400, "员工编号最多 50 个字符");
        }
        return result;
    }
}
