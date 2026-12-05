package com.ruanzhu.doorhandle.contracts.detection;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class CollectionCities {
    /** Default recommended collection cities shown first in dropdowns. */
    public static final List<String> NAMES = List.of(
            "大连市", "天津市", "青岛市", "重庆市", "武汉市", "南京市", "上海市", "宁波市", "广州市", "钦州市");
    public static final String INVALID = "请输入有效的中国城市名称（如：厦门市、上海市）";

    private static final String RESOURCE = "/geography/cn-divisions-2025.txt";
    private static final Set<String> MUNICIPALITIES = Set.of("北京市", "天津市", "上海市", "重庆市");
    private static final Map<String, String> CANONICAL_BY_INPUT = loadCanonicalCities();

    private CollectionCities() {}

    public static String canonical(String input) {
        if (input == null || input.isBlank()) return null;
        String name = input.strip();
        String exact = CANONICAL_BY_INPUT.get(name);
        if (exact != null) return exact;
        if (!name.endsWith("市")) {
            return CANONICAL_BY_INPUT.get(name + "市");
        }
        return null;
    }

    private static Map<String, String> loadCanonicalCities() {
        Map<String, String> map = new HashMap<>();
        for (String city : NAMES) {
            map.put(city, city);
        }
        var stream = CollectionCities.class.getResourceAsStream(RESOURCE);
        if (stream == null) {
            return Map.copyOf(map);
        }
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() < 8) continue;
                String code = line.substring(0, 6);
                String name = line.substring(7).strip();
                boolean isMunicipality = code.endsWith("0000") && MUNICIPALITIES.contains(name);
                boolean isPrefecture = code.endsWith("00") && !code.endsWith("0000")
                        && !name.equals("市辖区") && !name.equals("县") && !name.startsWith("省直辖") && !name.startsWith("自治区直辖");
                if (isMunicipality || isPrefecture) {
                    map.put(name, name);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.copyOf(map);
    }
}
