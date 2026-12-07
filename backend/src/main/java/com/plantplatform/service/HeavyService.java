package com.plantplatform.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 重车规则评估及设施级结果持久化。 */
@Service
public class HeavyService {
    private final JdbcTemplate jdbc;
    private final AnalysisStore store;
    private final HeavyRuleEvaluator evaluator;

    public HeavyService(JdbcTemplate jdbc, AnalysisStore store) {
        this(jdbc, store, new HeavyRuleEvaluator());
    }

    @Autowired
    public HeavyService(@Qualifier("platformJdbcTemplate") JdbcTemplate jdbc, AnalysisStore store, HeavyRuleEvaluator evaluator) {
        this.jdbc = jdbc;
        this.store = store;
        this.evaluator = evaluator;
    }

    @Transactional("platformTransactionManager")
    public Map<String,Object> evaluate(Map<String,Object> input) {
        String name = text(input.get("taskName"), "重车通行评估任务");
        long taskId = store.start("HEAVY", name, input);
        double grossWeight = number(input.get("grossWeightTon"), 100);
        double vehicleWidth = number(input.get("vehicleWidthM"), 3.2);
        double vehicleHeight = number(input.get("vehicleHeightM"), 4.5);
        boolean avoidBlocked = bool(input.get("avoidBlocked"), true);
        boolean allowConditional = bool(input.get("allowConditional"), true);
        Map<String, Object> vehicle = Map.of(
                "grossWeightTon", grossWeight,
                "vehicleWidthM", vehicleWidth,
                "vehicleHeightM", vehicleHeight
        );

        List<Map<String,Object>> assets = jdbc.queryForList("""
            SELECT a.id assetId,a.asset_name assetName,a.asset_type assetType,a.service_status serviceStatus,
                   b.design_load_ton bridgeDesignLoadTon,b.deck_width_m bridgeDeckWidthM,
                   t.vertical_clearance_m tunnelVerticalClearanceM,t.horizontal_clearance_m tunnelHorizontalClearanceM
            FROM transport_asset a
            LEFT JOIN bridge_detail b ON b.asset_id=a.id
            LEFT JOIN tunnel_detail t ON t.asset_id=a.id
            WHERE a.service_status<>'CLOSED'
            ORDER BY a.asset_type,a.asset_code
            """);
        List<Map<String,Object>> rows = new ArrayList<>();
        int pass = 0, conditional = 0, blocked = 0, pending = 0;
        for (Map<String,Object> asset : assets) {
            HeavyRuleEvaluator.RuleOutcome outcome = evaluator.evaluate(asset, vehicle);
            String status = outcome.status();
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("assetId", asset.get("assetId"));
            row.put("status", status);
            row.put("reason", outcome.reason());
            row.put("action", outcome.action());
            rows.add(row);
            switch (status) {
                case "PASS" -> pass++;
                case "CONDITIONAL" -> conditional++;
                case "BLOCKED" -> blocked++;
                default -> pending++;
            }
            store.addResult(taskId, "ASSET", "HEAVY_PASS", String.valueOf(asset.get("assetId")), status, outcome.score(),
                Map.of("assetId", asset.get("assetId"), "passabilityStatus", status,
                       "restrictionReason", outcome.reason(), "recommendedAction", outcome.action(), "score", outcome.score()));
        }

        String conclusion = pending == rows.size() ? "PENDING_DATA" : "PASS";
        if ((blocked > 0 && !avoidBlocked) || (conditional > 0 && !allowConditional)) conclusion = "BLOCKED";
        else if (blocked > 0 || conditional > 0) conclusion = "CONDITIONAL";
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id", taskId);
        result.put("taskCode", "HEAVY-" + String.format("%06d", taskId));
        result.put("taskName", name);
        result.put("status", "SUCCESS");
        result.put("rows", rows);
        result.put("pass", pass);
        result.put("conditional", conditional);
        result.put("blocked", blocked);
        result.put("pending", pending);
        result.put("conclusion", conclusion);
        result.put("recommendedDistance", round(25.8 + blocked * 3.1 + conditional * .8));
        result.put("alternativeDistance", round(33.6 + conditional * .7));
        store.complete(taskId, result);
        return result;
    }

    public Map<String,Object> result(long id) { return store.result(id, "HEAVY"); }

    private static String text(Object value, String fallback) { return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value); }
    private static double number(Object value, double fallback) { try { return value == null ? fallback : Double.parseDouble(String.valueOf(value)); } catch (Exception ignored) { return fallback; } }
    private static boolean bool(Object value, boolean fallback) { return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value)); }
    private static double round(double value) { return Math.round(value * 10.0) / 10.0; }
}
