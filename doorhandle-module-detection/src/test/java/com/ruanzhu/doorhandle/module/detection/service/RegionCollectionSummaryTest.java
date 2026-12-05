package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegionCollectionSummaryTest {
    @Test void captureAllowsConfiguredAndStandardChineseCities() {
        var cities = CollectionCities.NAMES;
        assertEquals(List.of("大连市","天津市","青岛市","重庆市","武汉市","南京市","上海市","宁波市","广州市","钦州市"), cities);
        for (String city : cities) {
            assertEquals(city, CollectionCities.canonical(city));
            assertEquals(city, CollectionCities.canonical(" " + city.substring(0, city.length()-1) + " "));
        }
        assertEquals("厦门市", CollectionCities.canonical("厦门"));
        assertEquals("厦门市", CollectionCities.canonical("厦门市"));
        assertEquals("深圳市", CollectionCities.canonical("深圳"));
        assertEquals("北京市", CollectionCities.canonical("北京市"));
        for (String raw : List.of("", "和平区", "广西钦州市", "上海市市", "未知", "设备A"))
            assertNull(CollectionCities.canonical(raw));
    }
    @Test void matchesWholePlaceNamesAndValidParentage() {
        for (String city : RegisteredRegionNames.COLLECTION_CITIES) {
            assertEquals(city, RegisteredRegionNames.lookup(city));
            assertEquals(city, RegisteredRegionNames.lookup(city.substring(0, city.length() - 1)));
        }
        assertEquals("厦门市", RegisteredRegionNames.lookup("厦门"));
        assertEquals("厦门市", RegisteredRegionNames.lookup("福建省厦门市思明区"));
        assertEquals("深圳市", RegisteredRegionNames.lookup("广东省深圳市南山区"));
        assertEquals("上海市", RegisteredRegionNames.lookup(" 上海市/浦东新区 "));
        assertEquals("武汉市", RegisteredRegionNames.lookup("湖北省_武汉市_洪山区"));
        assertEquals("天津市", RegisteredRegionNames.lookup("天津市和平区"));
        for (String value : List.of("和平区", "上海市海淀区", "返工区", "设备A", "单图检测", "未提供", "北京100张实测", "  "))
            assertNull(RegisteredRegionNames.lookup(value), value);
    }

    @Test void totalsAccountForUnregisteredLocationsWithoutAddingThemToTheRanking() {
        var summary = RegionCollectionSummary.from(List.of(group("天津",7,2), group("天津市",3,1),
                group("天津市和平区",4,1), group("厦门",8,1), group("和平区",8,1), group("北京100张实测",100,1), group(null,6,2), group("未提供",0,1)));
        assertEquals(List.of(new RegionCollectionSummary.Region("天津市",14,4),
                new RegionCollectionSummary.Region("厦门市",8,1)), summary.regions());
        assertEquals(114, summary.unassignedImages());
        assertEquals(5, summary.unassignedTasks());
        assertTrue(RegionCollectionSummary.from(List.of(group("单图检测",1,1))).regions().isEmpty());
        assertEquals(new RegionCollectionSummary(List.of(),0,0), RegionCollectionSummary.from(List.of()));
    }

    private Map<String,Object> group(String region, long images, long tasks) {
        var row = new HashMap<String,Object>();
        row.put("region",region);
        row.put("imageCount",images);
        row.put("taskCount",tasks);
        return row;
    }
}
