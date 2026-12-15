package com.plantplatform.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResilienceServiceTest {

    private record Harness(ResilienceService service, AnalysisStore store, JdbcTemplate jdbc) {}

    /**
     * 构造包含两段串行受阻桥隧测试图：
     * - 节点1(沙坪坝西永应急点附近 106.386, 29.604) <-> 节点2(106.56, 29.55): 边10(资产9/4共用, 1000m) + 并联备选边13(1300m, 始终开放)
     * - 节点2 <-> 节点4(106.58, 29.52): 边11(资产10, 1000m) —— 唯一通向节点4的道路，且距离远大于其他点，故资产10受阻时节点4会从主网孤立，或若资产9与10串联：
     * 这里让节点3(108.40, 30.76 万州应急点附近) <-> 节点4 via 边14(资产6 1000m)?
     * 为验证「应急抢通解锁后方孤岛资产」，增设：
     *   节点5(106.90, 29.90 孤岛枢纽) 仅通过边15(资产8, 1000m)连到节点6(107.00, 29.95)，
     *   而节点6仅通过边16(资产12, 1000m)连回主网节点4 —— 应急点都在{1,2,3,4}侧，无边直连节点5/6！
     */
    private Harness createHarness() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AnalysisStore store = mock(AnalysisStore.class);
        RoadGraphService graphs = mock(RoadGraphService.class);

        RoadGraphService.Graph graph = RoadGraphService.build(
                List.of(
                        new RoadGraphService.Node(1, 106.386, 29.604), // ST-SPB 吸附点
                        new RoadGraphService.Node(2, 106.062, 29.246), // ST-JJ-WT 吸附点
                        new RoadGraphService.Node(3, 106.584, 29.615), // ST-LJ 吸附点
                        new RoadGraphService.Node(4, 107.350, 29.650), // ST-FL/ST-WZ/ST-YY/ST-QJ 东向吸附点
                        new RoadGraphService.Node(5, 106.520, 29.520), // 位于主城内部，仅经边15(资产8)->节点4连入主网，无应急点直接吸附
                        new RoadGraphService.Node(6, 106.522, 29.522)  // 孤岛末梢，仅经边16(资产12)->节点5连入
                ),
                List.of(
                        new RoadGraphService.Edge(10, 1, 2, 1000),
                        new RoadGraphService.Edge(13, 1, 2, 1300),
                        new RoadGraphService.Edge(11, 2, 3, 1000),
                        new RoadGraphService.Edge(12, 3, 4, 1000),
                        new RoadGraphService.Edge(14, 1, 4, 2200),
                        new RoadGraphService.Edge(15, 4, 5, 1000),
                        new RoadGraphService.Edge(16, 5, 6, 1000)
                ),
                System.nanoTime()
        );
        when(graphs.graph()).thenReturn(graph);

        when(jdbc.queryForList(contains("FROM transport_asset"))).thenReturn(List.of(
                mapOf("assetId", 4L, "assetCode", "BRIDGE-CQ-004", "assetName", "重庆菜园坝长江大桥",
                        "assetType", "BRIDGE", "regionCode", "500103", "longitude", 106.5602, "latitude", 29.5653),
                mapOf("assetId", 6L, "assetCode", "TUNNEL-CQ-001", "assetName", "重庆中梁山隧道",
                        "assetType", "TUNNEL", "regionCode", "500106", "longitude", 106.4094, "latitude", 29.5204),
                mapOf("assetId", 8L, "assetCode", "TUNNEL-CQ-003", "assetName", "重庆铜锣山隧道",
                        "assetType", "TUNNEL", "regionCode", "500157", "longitude", 106.900, "latitude", 29.900),
                mapOf("assetId", 9L, "assetCode", "BRIDGE-CQ-006", "assetName", "重庆长江大桥",
                        "assetType", "BRIDGE", "regionCode", "500103", "longitude", 106.5595, "latitude", 29.5477),
                mapOf("assetId", 10L, "assetCode", "BRIDGE-CQ-007", "assetName", "鹅公岩大桥",
                        "assetType", "BRIDGE", "regionCode", "500107", "longitude", 106.5279, "latitude", 29.5231),
                mapOf("assetId", 12L, "assetCode", "TUNNEL-CQ-005", "assetName", "万开隧道",
                        "assetType", "TUNNEL", "regionCode", "500154", "longitude", 106.950, "latitude", 29.950)
        ));

        when(jdbc.queryForList(contains("FROM asset_road_relation"))).thenReturn(List.of(
                mapOf("assetId", 4L, "roadEdgeId", 10L, "roadName", "菜园坝联络线", "roadRef", "",
                        "roadClass", "trunk_link", "lengthM", 1000.0, "fromNodeId", 1L, "toNodeId", 2L,
                        "regionCode", "500103", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.386,29.604],[106.56,29.55]]}"),
                mapOf("assetId", 9L, "roadEdgeId", 10L, "roadName", "长江大桥通道", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 1L, "toNodeId", 2L,
                        "regionCode", "500103", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.386,29.604],[106.56,29.55]]}"),
                mapOf("assetId", 10L, "roadEdgeId", 11L, "roadName", "鹅公岩大桥", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 2L, "toNodeId", 3L,
                        "regionCode", "500107", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.56,29.55],[106.58,29.52]]}"),
                mapOf("assetId", 6L, "roadEdgeId", 12L, "roadName", "中梁山隧道", "roadRef", "G93",
                        "roadClass", "motorway", "lengthM", 1000.0, "fromNodeId", 3L, "toNodeId", 4L,
                        "regionCode", "500106", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.58,29.52],[106.65,29.50]]}"),
                mapOf("assetId", 8L, "roadEdgeId", 15L, "roadName", "铜锣山隧道", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 4L, "toNodeId", 5L,
                        "regionCode", "500157", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.65,29.50],[106.90,29.90]]}"),
                mapOf("assetId", 12L, "roadEdgeId", 16L, "roadName", "万开孤岛隧道", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 5L, "toNodeId", 6L,
                        "regionCode", "500154", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.90,29.90],[106.95,29.95]]}")
        ));

        when(jdbc.queryForList(contains("FROM region"))).thenReturn(List.of(
                mapOf("regionCode", "500103", "regionName", "渝中区"),
                mapOf("regionCode", "500106", "regionName", "沙坪坝区"),
                mapOf("regionCode", "500107", "regionName", "九龙坡区"),
                mapOf("regionCode", "500154", "regionName", "开州区"),
                mapOf("regionCode", "500157", "regionName", "两江新区")
        ));

        // 灾害任务77：4=DS1, 9=DS4 (边10共用 -> 取最不利DS4), 10=DS2, 6=DS0, 8=DS3, 12=DS3
        // 边15(资产8=DS3) 将阻断通往节点5与6的路径；只有等资产8抢通(第8天)后，资产12(节点5<->6)才从应急点BFS解锁！
        when(jdbc.queryForList(contains("FROM analysis_result"), eq(77L))).thenReturn(List.of(
                mapOf("targetKey", "4", "statusCode", "DS1", "score", 25.0),
                mapOf("targetKey", "9", "statusCode", "DS4", "score", 85.0),
                mapOf("targetKey", "10", "statusCode", "DS2", "score", 48.0),
                mapOf("targetKey", "6", "statusCode", "DS0", "score", 5.0),
                mapOf("targetKey", "8", "statusCode", "DS3", "score", 72.0),
                mapOf("targetKey", "12", "statusCode", "DS3", "score", 72.0)
        ));
        when(jdbc.queryForList(contains("SELECT task_name FROM analysis_task"), eq(String.class), eq(77L)))
                .thenReturn(List.of("测试强震任务"));

        when(store.recent("DISASTER")).thenReturn(List.of(
                mapOf("id", 77L, "taskCode", "DISASTER-000077", "taskName", "测试强震任务",
                        "moduleType", "EARTHQUAKE", "status", "SUCCESS", "riskLevel", "高风险")
        ));
        when(store.recent("RESILIENCE")).thenReturn(List.of());
        when(store.start(eq("RESILIENCE"), anyString(), anyMap())).thenReturn(88L);

        ResilienceService service = new ResilienceService(jdbc, store, graphs);
        return new Harness(service, store, jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void evaluateComputesNdtFBaselineAndWorstCaseEdgeWithoutDbWrites() {
        Harness h = createHarness();
        Map<String, Object> result = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 3,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "criticality_first"
        ));

        assertEquals("DRAFT", result.get("status"));
        verify(h.store(), never()).start(anyString(), anyString(), anyMap());
        verify(h.store(), never()).complete(anyLong(), anyMap());

        // 基准态均归一化为 1.0
        Map<String, Object> baseline = (Map<String, Object>) result.get("baseline");
        assertEquals(1.0, ((Number) baseline.get("n0")).doubleValue(), 1e-6);
        assertEquals(1.0, ((Number) baseline.get("d0")).doubleValue(), 1e-6);
        assertEquals(1.0, ((Number) baseline.get("t0")).doubleValue(), 1e-6);
        assertEquals(1.0, ((Number) baseline.get("f0")).doubleValue(), 1e-6);

        // N-D-T 与 F 合成关系 F = (N + D + T) / 3
        double postN = ((Number) result.get("postN")).doubleValue();
        double postD = ((Number) result.get("postD")).doubleValue();
        double postT = ((Number) result.get("postT")).doubleValue();
        double postF = ((Number) result.get("postF")).doubleValue();
        assertTrue(postN > 0 && postN < 1.0); // 节点5/6孤立 -> LCC 比例 < 1
        assertEquals((postN + postD + postT) / 3.0, postF, 1e-3);

        // 应急点和 N-1 关键桥隧必存在且按 fDropPct 降序
        List<Map<String, Object>> stations = (List<Map<String, Object>>) result.get("emergencyStations");
        assertFalse(stations.isEmpty());
        List<Map<String, Object>> critical = (List<Map<String, Object>>) result.get("criticalAssets");
        assertEquals(6, critical.size());
        assertTrue(((Number) critical.get(0).get("fDropPct")).doubleValue()
                >= ((Number) critical.get(critical.size() - 1).get("fDropPct")).doubleValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoStageEmergencyPassUnlocksIslandAssetAndBuildsSingleAssetCurves() {
        Harness h = createHarness();
        // 给足 5 支队，仍然只有先抢通资产8(第1+7=8天)，才能解锁孤岛边16上的资产12！
        Map<String, Object> res = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 5,
                "startDay", 1,
                "horizonDay", 240,
                "priority", "severity_desc"
        ));

        List<Map<String, Object>> tasks = (List<Map<String, Object>>) res.get("tasks");
        Map<String, Object> asset8 = tasks.stream()
                .filter(t -> Objects.equals(8L, ((Number) t.get("assetId")).longValue()))
                .findFirst().orElseThrow();
        Map<String, Object> asset12 = tasks.stream()
                .filter(t -> Objects.equals(12L, ((Number) t.get("assetId")).longValue()))
                .findFirst().orElseThrow();
        Map<String, Object> asset9 = tasks.stream()
                .filter(t -> Objects.equals(9L, ((Number) t.get("assetId")).longValue()))
                .findFirst().orElseThrow();

        // DS3 应急抢通 7天 / 隧道永久120天; DS4 应急抢通15天 / 桥梁永久180天
        assertEquals(8, ((Number) asset8.get("emergencyOpenDay")).intValue());
        assertEquals(121, ((Number) asset8.get("finishDay")).intValue());
        assertEquals(16, ((Number) asset9.get("emergencyOpenDay")).intValue());
        assertEquals(181, ((Number) asset9.get("finishDay")).intValue());

        // 资产12 被资产8阻断：必须在资产8抢通日(第8天)之后才能开工并带有 unlockedByEmergencyPass 标记
        assertTrue(((Number) asset12.get("startDay")).intValue() >= ((Number) asset8.get("emergencyOpenDay")).intValue());
        assertEquals(Boolean.TRUE, asset12.get("unlockedByEmergencyPass"));

        // 校验单桥两阶段阶梯曲线（0 -> start -> emergencyOpen(0.80) -> finish(1.00)）
        Map<String, Object> assetCurves = (Map<String, Object>) res.get("assetCurves");
        Map<String, Object> curve9 = (Map<String, Object>) assetCurves.get("9");
        List<Map<String, Object>> pts = (List<Map<String, Object>>) curve9.get("points");
        assertTrue(pts.stream().anyMatch(p -> "应急抢通".equals(p.get("stage")) && Math.abs(((Number) p.get("value")).doubleValue() - 0.80) < 1e-6));
        assertTrue(pts.stream().anyMatch(p -> "永久完工".equals(p.get("stage")) && Math.abs(((Number) p.get("value")).doubleValue() - 1.00) < 1e-6));
    }

    @Test
    @SuppressWarnings("unchecked")
    void assetOverridesAdjustSingleFacilityDamageAndRecalculateScore() {
        Harness h = createHarness();
        Map<String, Object> baselineEval = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 3,
                "horizonDay", 180
        ));
        // 把孤岛阻塞的资产8与资产9全部微调为 DS0
        Map<String, Object> overriddenEval = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 3,
                "horizonDay", 180,
                "assetOverrides", Map.of("8", "DS0", "9", "DS0")
        ));

        assertEquals(2, ((Number) overriddenEval.get("overrideCount")).intValue());
        assertTrue(((Number) overriddenEval.get("resilienceScore")).doubleValue()
                > ((Number) baselineEval.get("resilienceScore")).doubleValue());
    }

    @Test
    void savePersistsSummaryAndAllDistrictPlusChongqingRegionRows() {
        Harness h = createHarness();
        Map<String, Object> saved = h.service().save(Map.of(
                "taskName", "测试保存NDT韧性评估",
                "input", Map.of(
                        "disasterTaskId", 77L,
                        "crews", 3,
                        "startDay", 1,
                        "horizonDay", 180,
                        "priority", "criticality_first"
                )
        ));

        assertEquals("SUCCESS", saved.get("status"));
        assertEquals(88L, ((Number) saved.get("id")).longValue());
        assertEquals("RESILIENCE-000088", saved.get("taskCode"));

        verify(h.store()).start(eq("RESILIENCE"), eq("测试保存NDT韧性评估"), anyMap());
        verify(h.store()).addResult(eq(88L), eq("REGION"), eq("RESILIENCE"), eq("500103"), eq("PUBLISHED"), any(), anyMap());
        verify(h.store()).addResult(eq(88L), eq("REGION"), eq("RESILIENCE"), eq("CHONGQING"), eq("PUBLISHED"), any(),
                argThat(m -> m.containsKey("resilienceIndex")
                        && m.containsKey("connectivityScore")
                        && m.containsKey("recoveryCapacity")));
        verify(h.store()).complete(eq(88L), argThat(m -> "SUCCESS".equals(m.get("status"))));
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
