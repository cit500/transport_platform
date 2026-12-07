package com.plantplatform.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HeavyRuleEvaluatorTest {
    private final HeavyRuleEvaluator evaluator = new HeavyRuleEvaluator();

    private Map<String, Object> vehicle(double weight, double width, double height) {
        return Map.of("grossWeightTon", weight, "vehicleWidthM", width, "vehicleHeightM", height);
    }

    @Test
    void bridgeEvaluatesLoadAndDeckWidthDeterministically() {
        Map<String, Object> bridge = Map.of(
                "assetType", "BRIDGE",
                "serviceStatus", "IN_SERVICE",
                "detail", Map.of("design_load_ton", 100.0, "deck_width_m", 10.0)
        );
        assertEquals("PASS", evaluator.evaluate(bridge, vehicle(80, 3.2, 4.5)).status());
        assertEquals("CONDITIONAL", evaluator.evaluate(bridge, vehicle(85, 3.2, 4.5)).status());
        assertEquals("CONDITIONAL", evaluator.evaluate(bridge, vehicle(60, 9.0, 4.5)).status());
        assertEquals("BLOCKED", evaluator.evaluate(bridge, vehicle(105, 3.2, 4.5)).status());
        assertEquals("BLOCKED", evaluator.evaluate(bridge, vehicle(60, 10.5, 4.5)).status());

        Map<String, Object> missing = Map.of("assetType", "BRIDGE", "serviceStatus", "IN_SERVICE", "detail", Map.of());
        assertEquals("PENDING_DATA", evaluator.evaluate(missing, vehicle(80, 3.2, 4.5)).status());
    }

    @Test
    void tunnelEvaluatesClearancesDeterministically() {
        Map<String, Object> tunnel = Map.of(
                "assetType", "TUNNEL",
                "serviceStatus", "IN_SERVICE",
                "detail", Map.of("vertical_clearance_m", 5.0, "horizontal_clearance_m", 12.0)
        );
        assertEquals("PASS", evaluator.evaluate(tunnel, vehicle(100, 3.2, 4.2)).status());
        assertEquals("PASS", evaluator.evaluate(tunnel, vehicle(100, 3.2, 4.5)).status());
        assertEquals("PASS", evaluator.evaluate(tunnel, vehicle(100, 10.8, 3.5)).status());
        var heightCond = evaluator.evaluate(tunnel, vehicle(100, 3.2, 4.55));
        assertEquals("CONDITIONAL", heightCond.status());
        assertTrue(heightCond.reason().contains(">90%"));
        assertEquals("CONDITIONAL", evaluator.evaluate(tunnel, vehicle(100, 10.9, 3.5)).status());
        assertEquals("BLOCKED", evaluator.evaluate(tunnel, vehicle(100, 3.2, 5.2)).status());
        assertEquals("BLOCKED", evaluator.evaluate(tunnel, vehicle(100, 12.5, 4.0)).status());

        Map<String, Object> missing = Map.of("assetType", "TUNNEL", "serviceStatus", "IN_SERVICE", "detail", Map.of());
        assertEquals("PENDING_DATA", evaluator.evaluate(missing, vehicle(100, 3.2, 4.2)).status());
    }

    @Test
    void closedAssetAlwaysBlocked() {
        Map<String, Object> closed = Map.of(
                "assetType", "BRIDGE",
                "serviceStatus", "CLOSED",
                "detail", Map.of("design_load_ton", 200.0)
        );
        assertEquals("BLOCKED", evaluator.evaluate(closed, vehicle(50, 3.0, 4.0)).status());
    }
}
