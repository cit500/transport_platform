package com.plantplatform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RoadPlanServiceTest {
    @Test void reversesGeometryAndDeduplicatesAssetsInTravelOrderWithoutRequiringAssetCoordinates() {
        var graphs = mock(RoadGraphService.class);
        var jdbc = mock(JdbcTemplate.class);
        var graph = RoadGraphService.build(List.of(new RoadGraphService.Node(1,106,29),
                new RoadGraphService.Node(2,107,29),new RoadGraphService.Node(3,108,29)),
                List.of(new RoadGraphService.Edge(10,1,2,100),new RoadGraphService.Edge(11,2,3,200)),System.nanoTime());
        when(graphs.graph()).thenReturn(graph);
        when(jdbc.queryForList(contains("geometryJson"), any(Object[].class))).thenReturn(List.of(
                Map.of("id",10L,"geometryJson","{\"type\":\"LineString\",\"coordinates\":[[106,29],[107,29]]}"),
                Map.of("id",11L,"geometryJson","{\"type\":\"LineString\",\"coordinates\":[[107,29],[108,29]]}")));
        when(jdbc.queryForList(contains("asset_road_relation"), any(Object[].class))).thenReturn(List.of(
                Map.of("roadEdgeId",10L,"assetId",7L,"assetType","BRIDGE","assetName","桥"),
                Map.of("roadEdgeId",11L,"assetId",7L,"assetType","BRIDGE","assetName","桥"),
                Map.of("roadEdgeId",11L,"assetId",8L,"assetType","TUNNEL","assetName","隧")));
        var service = new RoadPlanService(graphs,jdbc,new ObjectMapper());
        var result = service.plan(Map.of("originLongitude",108,"originLatitude",29,
                "destinationLongitude",106,"destinationLatitude",29));
        assertEquals(List.of(11L,10L),result.get("edgeIds"));
        assertEquals(0.3,(Double)result.get("distanceKm"),1e-9);
        List<?> assets = (List<?>)result.get("assets");
        assertEquals(2,assets.size());
        assertEquals(7L,((Map<?,?>)assets.get(0)).get("id"));
        assertEquals(11L,((Map<?,?>)assets.get(0)).get("firstEdgeId"));
        assertNotNull(((Map<?,?>)assets.get(0)).get("focusLatitude"));
        List<?> segments=(List<?>)result.get("segments");
        List<?> points=(List<?>)((Map<?,?>)segments.get(0)).get("points");
        assertEquals(List.of(29.0,108.0),points.get(0));
    }

    @Test void rejectsMissingOrInvalidCoordinatesBeforeDatabaseAccess() {
        var graphs=mock(RoadGraphService.class);
        var service=new RoadPlanService(graphs,mock(JdbcTemplate.class),new ObjectMapper());
        assertThrows(IllegalArgumentException.class,()->service.plan(Map.of()));
        assertThrows(IllegalArgumentException.class,()->service.plan(Map.of("originLongitude","NaN")));
        verifyNoInteractions(graphs);
    }

    @Test void detoursAroundDisabledAssetEdgesAndReportsUnreachableWhenAllBlocked() {
        var graphs = mock(RoadGraphService.class);
        var jdbc = mock(JdbcTemplate.class);
        var graph = RoadGraphService.build(
                List.of(new RoadGraphService.Node(1, 106, 29),
                        new RoadGraphService.Node(2, 107, 29),
                        new RoadGraphService.Node(3, 108, 29)),
                List.of(new RoadGraphService.Edge(10, 1, 2, 100),
                        new RoadGraphService.Edge(11, 1, 3, 250),
                        new RoadGraphService.Edge(12, 2, 3, 250)),
                System.nanoTime());
        when(graphs.graph()).thenReturn(graph);
        when(jdbc.queryForList(contains("SELECT DISTINCT road_edge_id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("road_edge_id", 11L)));
        when(jdbc.queryForList(contains("geometryJson"), any(Object[].class))).thenReturn(List.of(
                Map.of("id", 10L, "geometryJson", "{\"type\":\"LineString\",\"coordinates\":[[106,29],[107,29]]}"),
                Map.of("id", 12L, "geometryJson", "{\"type\":\"LineString\",\"coordinates\":[[107,29],[108,29]]}")));
        when(jdbc.queryForList(contains("asset_road_relation r JOIN"), any(Object[].class))).thenReturn(List.of());

        var service = new RoadPlanService(graphs, jdbc, new ObjectMapper());
        var detour = service.plan(Map.of(
                "originLongitude", 106, "originLatitude", 29,
                "destinationLongitude", 108, "destinationLatitude", 29,
                "disabledAssetIds", List.of(99L)
        ));
        assertEquals(true, detour.get("reachable"));
        assertEquals(List.of(10L, 12L), detour.get("edgeIds"));
        assertEquals(1, detour.get("disabledEdgeCount"));

        when(jdbc.queryForList(contains("SELECT DISTINCT road_edge_id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("road_edge_id", 11L), Map.of("road_edge_id", 12L)));
        var unreachable = service.plan(Map.of(
                "originLongitude", 106, "originLatitude", 29,
                "destinationLongitude", 108, "destinationLatitude", 29,
                "disabledAssetIds", List.of(99L, 100L)
        ));
        assertEquals(false, unreachable.get("reachable"));
        assertEquals("UNREACHABLE", unreachable.get("status"));
    }

    @Test void searchesOfflinePlacesFromHubsAndDatabaseWithLimitAndDeduplication() {
        var graphs = mock(RoadGraphService.class);
        var jdbc = mock(JdbcTemplate.class);
        var service = new RoadPlanService(graphs, jdbc, new ObjectMapper());

        var defaults = service.searchPlaces("", 5);
        assertEquals(5, defaults.size());
        assertEquals("地标", defaults.get(0).get("category"));
        verifyNoInteractions(jdbc);

        when(jdbc.queryForList(contains("FROM region"), eq("%大渡口%"), anyInt())).thenReturn(List.of(
                Map.of("region_name", "大渡口区", "center_longitude", 106.4823, "center_latitude", 29.4841)));
        when(jdbc.queryForList(contains("FROM transport_asset"), eq("%大渡口%"), eq("%大渡口%"), anyInt()))
                .thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM road_edge"), eq("%大渡口%"), eq("%大渡口%"), anyInt()))
                .thenReturn(List.of());

        var hits = service.searchPlaces("大渡口", 10);
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().anyMatch(x -> "大渡口区".equals(x.get("name")) && "区县".equals(x.get("category"))));
    }
}
