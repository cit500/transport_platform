package com.plantplatform.service;

import com.plantplatform.config.HeavyBaselineProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class DashboardDataServiceTest {
    @Test
    @SuppressWarnings("unchecked")
    void heavyResultsUseLiveBaselineRulesAndExcludePendingDataFromPassRate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForMap(contains("bridgeCount"))).thenReturn(Map.of(
                "regionCount", 37L, "roadCount", 11742L, "roadLengthKm", 1000.0,
                "bridgeCount", 3L, "tunnelCount", 2L
        ));
        when(jdbc.queryForList(contains("FROM transport_asset a"))).thenReturn(List.of(
                Map.of("assetId", 2L, "assetName", "桥A", "assetType", "BRIDGE", "serviceStatus", "IN_SERVICE", "bridgeDesignLoadTon", 60.0, "bridgeDeckWidthM", 20.0),
                Map.of("assetId", 3L, "assetName", "桥B", "assetType", "BRIDGE", "serviceStatus", "IN_SERVICE", "bridgeDesignLoadTon", 35.0, "bridgeDeckWidthM", 19.5),
                new java.util.HashMap<>(Map.of("assetId", 10L, "assetName", "桥C", "assetType", "BRIDGE", "serviceStatus", "IN_SERVICE"))
        ));
        when(jdbc.queryForList(contains("FROM region r"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("target_key='CHONGQING'"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM analysis_task WHERE task_type='DISASTER'"))).thenReturn(List.of());

        HeavyBaselineProperties props = new HeavyBaselineProperties();
        DashboardDataService service = new DashboardDataService(jdbc, new HeavyRuleEvaluator(), props);
        Map<String, Object> bootstrap = service.bootstrap();

        @SuppressWarnings("unchecked")
        Map<String, Object> defaultVehicle = (Map<String, Object>) bootstrap.get("defaultVehicle");
        assertEquals(40.0, ((Number) defaultVehicle.get("grossWeightTon")).doubleValue());
        assertTrue(String.valueOf(defaultVehicle.get("profileName")).contains("40t"));

        List<Map<String, Object>> heavy = (List<Map<String, Object>>) bootstrap.get("heavyResults");
        assertEquals(3, heavy.size());
        assertEquals("PASS", heavy.get(0).get("passabilityStatus"));
        assertEquals("BLOCKED", heavy.get(1).get("passabilityStatus"));
        assertEquals("PENDING_DATA", heavy.get(2).get("passabilityStatus"));
        assertTrue(heavy.stream().noneMatch(row -> "DENY".equals(row.get("passabilityStatus"))));

        List<Map<String, Object>> summary = (List<Map<String, Object>>) bootstrap.get("passSummary");
        assertEquals(1, summary.size());
        Map<String, Object> bridgeSummary = summary.get(0);
        assertEquals(3, bridgeSummary.get("totalCount"));
        assertEquals(2, bridgeSummary.get("assessedCount"));
        assertEquals(1, bridgeSummary.get("passCount"));
        assertEquals(1, bridgeSummary.get("blockedCount"));
        assertEquals(1, bridgeSummary.get("pendingCount"));
        assertEquals(new BigDecimal("50.0"), bridgeSummary.get("strictPassRate"));
    }
}
