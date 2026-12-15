package com.plantplatform.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResilienceServiceTest {

    private record Harness(ResilienceService service, AnalysisStore store, JdbcTemplate jdbc) {}

    private Harness createHarness() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AnalysisStore store = mock(AnalysisStore.class);
        RoadGraphService graphs = mock(RoadGraphService.class);

        // 4 nodes, 5 edges: parallel 13 (1300m <= 1.5*1000m) serves as alternate for edge 10 (1000m);
        // edge 11 (2<->4) has no 1.5x direct alternate unless routed via 1-3-4 (1200+1000=2200 > 1500)
        RoadGraphService.Graph graph = RoadGraphService.build(
                List.of(
                        new RoadGraphService.Node(1, 106.56, 29.55),
                        new RoadGraphService.Node(2, 106.58, 29.52),
                        new RoadGraphService.Node(3, 106.41, 29.52),
                        new RoadGraphService.Node(4, 106.52, 29.52)
                ),
                List.of(
                        new RoadGraphService.Edge(10, 1, 2, 1000),
                        new RoadGraphService.Edge(13, 1, 2, 1300),
                        new RoadGraphService.Edge(11, 2, 4, 1000),
                        new RoadGraphService.Edge(12, 3, 4, 1000),
                        new RoadGraphService.Edge(14, 1, 3, 1200)
                ),
                System.nanoTime()
        );
        when(graphs.graph()).thenReturn(graph);

        // In-service assets: 9 & 4 share edge 10 (worst-case rule test), 10 on edge 11, 6 on edge 12
        when(jdbc.queryForList(contains("FROM transport_asset"))).thenReturn(List.of(
                mapOf("assetId", 4L, "assetCode", "BRIDGE-CQ-004", "assetName", "重庆菜园坝长江大桥",
                        "assetType", "BRIDGE", "regionCode", "500103", "longitude", 106.5602, "latitude", 29.5653),
                mapOf("assetId", 6L, "assetCode", "TUNNEL-CQ-001", "assetName", "重庆中梁山隧道",
                        "assetType", "TUNNEL", "regionCode", "500106", "longitude", 106.4094, "latitude", 29.5204),
                mapOf("assetId", 9L, "assetCode", "BRIDGE-CQ-006", "assetName", "重庆长江大桥",
                        "assetType", "BRIDGE", "regionCode", "500103", "longitude", 106.5595, "latitude", 29.5477),
                mapOf("assetId", 10L, "assetCode", "BRIDGE-CQ-007", "assetName", "鹅公岩大桥",
                        "assetType", "BRIDGE", "regionCode", "500107", "longitude", 106.5279, "latitude", 29.5231)
        ));

        when(jdbc.queryForList(contains("FROM asset_road_relation"))).thenReturn(List.of(
                mapOf("assetId", 4L, "roadEdgeId", 10L, "roadName", "菜园坝联络线", "roadRef", "",
                        "roadClass", "trunk_link", "lengthM", 1000.0, "fromNodeId", 1L, "toNodeId", 2L,
                        "regionCode", "500103", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.56,29.55],[106.58,29.52]]}"),
                mapOf("assetId", 9L, "roadEdgeId", 10L, "roadName", "石黄隧道-长江大桥", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 1L, "toNodeId", 2L,
                        "regionCode", "500103", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.56,29.55],[106.58,29.52]]}"),
                mapOf("assetId", 10L, "roadEdgeId", 11L, "roadName", "鹅公岩大桥", "roadRef", "",
                        "roadClass", "trunk", "lengthM", 1000.0, "fromNodeId", 2L, "toNodeId", 4L,
                        "regionCode", "500107", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.58,29.52],[106.52,29.52]]}"),
                mapOf("assetId", 6L, "roadEdgeId", 12L, "roadName", "中梁山隧道", "roadRef", "G93",
                        "roadClass", "motorway", "lengthM", 1000.0, "fromNodeId", 3L, "toNodeId", 4L,
                        "regionCode", "500106", "geojson", "{\"type\":\"LineString\",\"coordinates\":[[106.41,29.52],[106.52,29.52]]}")
        ));

        when(jdbc.queryForList(contains("FROM region"))).thenReturn(List.of(
                mapOf("regionCode", "500103", "regionName", "渝中区"),
                mapOf("regionCode", "500106", "regionName", "沙坪坝区"),
                mapOf("regionCode", "500107", "regionName", "九龙坡区"),
                mapOf("regionCode", "500108", "regionName", "南岸区")
        ));

        // Linked disaster task 77: asset 4=DS1, 9=DS4 (shares edge 10 -> edge 10 must be BLOCKED!), 10=DS2, 6=DS0
        when(jdbc.queryForList(contains("FROM analysis_result"), eq(77L))).thenReturn(List.of(
                mapOf("targetKey", "4", "statusCode", "DS1", "score", 25.0),
                mapOf("targetKey", "9", "statusCode", "DS4", "score", 85.0),
                mapOf("targetKey", "10", "statusCode", "DS2", "score", 48.0),
                mapOf("targetKey", "6", "statusCode", "DS0", "score", 5.0)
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
    void evaluateMapsDsWorstCasePerEdgeAndComputesThreeDimensionsWithoutDbWrites() {
        Harness h = createHarness();
        Map<String, Object> result = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 2,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "criticality_first"
        ));

        // 1. Evaluate must be pure draft (no AnalysisStore write calls)
        assertEquals("DRAFT", result.get("status"));
        verify(h.store(), never()).start(anyString(), anyString(), anyMap());
        verify(h.store(), never()).complete(anyLong(), anyMap());
        verify(h.store(), never()).addResult(anyLong(), anyString(), anyString(), anyString(), anyString(), any(), anyMap());

        // 2. Edge 10 is bound to both asset 4 (DS1) and asset 9 (DS4), so worst-case DS4 => BLOCKED
        List<Map<String, Object>> roads = (List<Map<String, Object>>) result.get("roads");
        Map<String, Object> edge10 = roads.stream()
                .filter(r -> Objects.equals(10L, ((Number) r.get("roadEdgeId")).longValue()))
                .findFirst().orElseThrow();
        assertEquals("DS4", edge10.get("damageState"));
        assertEquals("BLOCKED", edge10.get("status"));
        assertEquals(0.0, ((Number) edge10.get("remainingCapacityRatio")).doubleValue(), 1e-6);

        // Edge 11 (asset 10 = DS2) => CONDITIONAL, eta = 0.80
        Map<String, Object> edge11 = roads.stream()
                .filter(r -> Objects.equals(11L, ((Number) r.get("roadEdgeId")).longValue()))
                .findFirst().orElseThrow();
        assertEquals("DS2", edge11.get("damageState"));
        assertEquals("CONDITIONAL", edge11.get("status"));
        assertEquals(0.80, ((Number) edge11.get("remainingCapacityRatio")).doubleValue(), 1e-6);

        // 3. Initial FS = (0.95 + 1.00 + 0.00 + 0.80) / 4 = 0.6875
        assertEquals(0.6875, ((Number) result.get("postFs")).doubleValue(), 1e-4);
        double fr = ((Number) result.get("postFr")).doubleValue();
        double fd = ((Number) result.get("postFd")).doubleValue();
        double ft = ((Number) result.get("postFt")).doubleValue();
        assertEquals((0.6875 + fd + ft) / 3.0, fr, 1e-3);
        assertTrue(((Number) result.get("resilienceScore")).doubleValue() > 50.0);

        // 4. Region metrics must contain real computed districts + CHONGQING
        List<Map<String, Object>> regionMetrics = (List<Map<String, Object>>) result.get("regionMetrics");
        assertTrue(regionMetrics.stream().anyMatch(m -> "CHONGQING".equals(m.get("regionCode"))));
        assertTrue(regionMetrics.stream().anyMatch(m -> "500103".equals(m.get("regionCode"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void crewCountAndPriorityStrategiesChangeScheduleAndDynamicIntegration() {
        Harness h = createHarness();

        // Demo central quake with duration_asc vs severity_desc
        Map<String, Object> shortFirst = h.service().evaluate(Map.of(
                "scenarioId", "demo-central-quake",
                "crews", 1,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "duration_asc"
        ));
        Map<String, Object> severeFirst = h.service().evaluate(Map.of(
                "scenarioId", "demo-central-quake",
                "crews", 1,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "severity_desc"
        ));
        List<Map<String, Object>> shortTasks = (List<Map<String, Object>>) shortFirst.get("tasks");
        List<Map<String, Object>> severeTasks = (List<Map<String, Object>>) severeFirst.get("tasks");
        assertTrue(((Number) shortTasks.get(0).get("durationDay")).intValue()
                <= ((Number) severeTasks.get(0).get("durationDay")).intValue());

        // Increasing crews from 1 to 3 must finish earlier and improve resilience score
        Map<String, Object> threeCrews = h.service().evaluate(Map.of(
                "scenarioId", "demo-central-quake",
                "crews", 3,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "criticality_first"
        ));
        assertTrue(((Number) threeCrews.get("resilienceScore")).doubleValue()
                >= ((Number) severeFirst.get("resilienceScore")).doubleValue());
        assertTrue(((Number) threeCrews.get("fullCompletionDay")).intValue()
                < ((Number) severeFirst.get("fullCompletionDay")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void horizonWindowMarksT90UnreachedWhenRepairsExtendBeyondWindow() {
        Harness h = createHarness();
        // Disaster task 77 has asset 9 = DS4 (240 days). With 30-day horizon, asset 9 isn't repaired yet!
        Map<String, Object> shortHorizon = h.service().evaluate(Map.of(
                "disasterTaskId", 77L,
                "crews", 1,
                "startDay", 1,
                "horizonDay", 30,
                "priority", "severity_desc"
        ));
        assertEquals(Boolean.FALSE, shortHorizon.get("t90Reached"));
        assertNull(shortHorizon.get("t90Day"));
        assertNotNull(shortHorizon.get("t90ObservedDay"));
    }

    @Test
    void savePersistsSummaryAndAllDistrictPlusChongqingRegionRows() {
        Harness h = createHarness();
        Map<String, Object> saved = h.service().save(Map.of(
                "taskName", "测试保存韧性评估",
                "input", Map.of(
                        "scenarioId", "demo-central-quake",
                        "crews", 3,
                        "startDay", 1,
                        "horizonDay", 180,
                        "priority", "criticality_first"
                )
        ));

        assertEquals("SUCCESS", saved.get("status"));
        assertEquals(88L, ((Number) saved.get("id")).longValue());
        assertEquals("RESILIENCE-000088", saved.get("taskCode"));

        verify(h.store()).start(eq("RESILIENCE"), eq("测试保存韧性评估"), anyMap());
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
