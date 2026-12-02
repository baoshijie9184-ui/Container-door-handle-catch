package com.ruanzhu.doorhandle.contracts.detection;

import java.util.List;

public final class CollectionCities {
    public static final List<String> NAMES = List.of(
            "大连市", "天津市", "青岛市", "重庆市", "武汉市", "南京市", "上海市", "宁波市", "广州市", "钦州市");
    public static final String INVALID = "请选择名单内的采集城市";

    private CollectionCities() {}

    public static String canonical(String input) {
        if (input == null || input.isBlank()) return null;
        String name = input.strip();
        String city = name.endsWith("市") ? name : name + "市";
        return NAMES.contains(city) ? city : null;
    }
}
