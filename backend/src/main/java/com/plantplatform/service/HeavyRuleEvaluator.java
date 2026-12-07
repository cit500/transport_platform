package com.plantplatform.service;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** 确定性重车限载限界判定规则（替代随机模拟）。 */
@Component
public class HeavyRuleEvaluator {
    public static final String METHOD = "RULE_CHECK_V1";
    public static final double BRIDGE_LOAD_WARN_RATIO = 0.85;
    public static final double WIDTH_WARN_RATIO = 0.90;
    public static final double TUNNEL_CLEARANCE_WARN_RATIO = 0.90;

    public record RuleOutcome(String status, String reason, String action, double score, Map<String, Object> metrics) {}

    public RuleOutcome evaluate(Map<String, Object> asset, Map<String, Object> vehicle) {
        if ("CLOSED".equalsIgnoreCase(text(asset.get("serviceStatus")))) {
            return new RuleOutcome("BLOCKED", "设施已停用，不参与重车通行。", "请选择绕行路线。", 0, Map.of());
        }
        Map<?, ?> detail = asset.get("detail") instanceof Map<?, ?> nested ? nested : Map.of();
        String assetType = text(asset.get("assetType"));
        Double grossWeight = positive(vehicle.get("grossWeightTon"));
        Double vehicleWidth = positive(vehicle.get("vehicleWidthM"));
        Double vehicleHeight = positive(vehicle.get("vehicleHeightM"));

        if ("BRIDGE".equalsIgnoreCase(assetType)) {
            return evaluateBridge(asset, detail, grossWeight, vehicleWidth);
        }
        if ("TUNNEL".equalsIgnoreCase(assetType)) {
            return evaluateTunnel(asset, detail, vehicleWidth, vehicleHeight);
        }
        return new RuleOutcome("PENDING_DATA", "未知设施类型，无法判定通行状态。", "请核对设施基础档案。", 10, Map.of());
    }

    private RuleOutcome evaluateBridge(Map<String, Object> asset, Map<?, ?> detail, Double grossWeight, Double vehicleWidth) {
        Double capacity = firstPositive(detail.get("design_load_ton"), asset.get("bridgeDesignLoadTon"), asset.get("design_load_ton"));
        Double deckWidth = firstPositive(detail.get("deck_width_m"), asset.get("bridgeDeckWidthM"), asset.get("deck_width_m"));

        if (capacity == null || grossWeight == null) {
            return new RuleOutcome("PENDING_DATA", "缺少桥梁限载（允许总重）参数。", "请补充桥梁限载参数后复核。", 10, Map.of());
        }
        double loadRatio = grossWeight / capacity;
        Double widthRatio = (deckWidth != null && vehicleWidth != null) ? vehicleWidth / deckWidth : null;
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("designLoadTon", capacity);
        metrics.put("loadRatio", round(loadRatio, 3));
        if (deckWidth != null) metrics.put("deckWidthM", deckWidth);
        if (widthRatio != null) metrics.put("widthRatio", round(widthRatio, 3));

        if (grossWeight > capacity) {
            return new RuleOutcome("BLOCKED",
                    String.format("车辆总重 %.1f t 超过桥梁限载 %.1f t。", grossWeight, capacity),
                    "禁止通行，请绕行其他路径。", 24, metrics);
        }
        if (widthRatio != null && vehicleWidth > deckWidth) {
            return new RuleOutcome("BLOCKED",
                    String.format("车宽 %.2f m 超过桥面宽度 %.2f m。", vehicleWidth, deckWidth),
                    "禁止通行，请绕行其他路径。", 24, metrics);
        }
        boolean loadWarn = loadRatio >= BRIDGE_LOAD_WARN_RATIO;
        boolean widthWarn = widthRatio != null && widthRatio >= WIDTH_WARN_RATIO;
        if (loadWarn || widthWarn) {
            String reason = loadWarn && widthWarn
                    ? String.format("荷载利用率 %.0f%%（≥85%%）且车宽占桥面 %.0f%%（≥90%%），接近限值。", loadRatio * 100, widthRatio * 100)
                    : loadWarn
                    ? String.format("荷载利用率 %.0f%%（%.1f / %.1f t，≥85%%），接近限载阈值。", loadRatio * 100, grossWeight, capacity)
                    : String.format("车宽 %.2f m 占桥面 %.2f m 的 %.0f%%（≥90%%），净宽余量偏小。", vehicleWidth, deckWidth, widthRatio * 100);
            return new RuleOutcome("CONDITIONAL", reason, "建议限速、单车居中通行并复核轴载。", 62, metrics);
        }
        String passReason = deckWidth != null && vehicleWidth != null
                ? String.format("总重 %.1f/%.1f t（%.0f%%）、车宽 %.2f/%.2f m，满足通行要求。", grossWeight, capacity, loadRatio * 100, vehicleWidth, deckWidth)
                : String.format("总重 %.1f/%.1f t（利用率 %.0f%%），满足通行要求。", grossWeight, capacity, loadRatio * 100);
        return new RuleOutcome("PASS", passReason, "可按计划通行。", 92, metrics);
    }

    private RuleOutcome evaluateTunnel(Map<String, Object> asset, Map<?, ?> detail, Double vehicleWidth, Double vehicleHeight) {
        Double vertical = firstPositive(detail.get("vertical_clearance_m"), asset.get("tunnelVerticalClearanceM"), asset.get("vertical_clearance_m"));
        Double horizontal = firstPositive(detail.get("horizontal_clearance_m"), asset.get("tunnelHorizontalClearanceM"), asset.get("horizontal_clearance_m"));

        if (vertical == null || horizontal == null || vehicleWidth == null || vehicleHeight == null) {
            return new RuleOutcome("PENDING_DATA", "缺少隧道竖向或横向净空参数。", "请补充隧道净空参数后复核。", 10, Map.of());
        }
        double heightRatio = vehicleHeight / vertical;
        double widthRatio = vehicleWidth / horizontal;
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("verticalClearanceM", vertical);
        metrics.put("horizontalClearanceM", horizontal);
        metrics.put("heightRatio", round(heightRatio, 3));
        metrics.put("widthRatio", round(widthRatio, 3));

        if (vehicleHeight > vertical || vehicleWidth > horizontal) {
            return new RuleOutcome("BLOCKED",
                    String.format("车辆外廓（宽 %.2f m × 高 %.2f m）超过隧道净空（宽 %.2f m × 高 %.2f m）。",
                            vehicleWidth, vehicleHeight, horizontal, vertical),
                    "禁止通行，请选择绕行路线。", 24, metrics);
        }
        if (heightRatio > TUNNEL_CLEARANCE_WARN_RATIO + 1e-9 || widthRatio > TUNNEL_CLEARANCE_WARN_RATIO + 1e-9) {
            return new RuleOutcome("CONDITIONAL",
                    String.format("车辆外廓接近隧道净空阈值（高占比 %.0f%%、宽占比 %.0f%%，>90%%）。",
                            heightRatio * 100, widthRatio * 100),
                    "建议低速谨慎通行并加强现场引导。", 62, metrics);
        }
        return new RuleOutcome("PASS",
                String.format("车辆外廓满足隧道净空要求（高 %.2f/%.2f m，宽 %.2f/%.2f m）。",
                        vehicleHeight, vertical, vehicleWidth, horizontal),
                "可按计划通行。", 92, metrics);
    }

    private static Double firstPositive(Object... values) {
        for (Object value : values) {
            Double parsed = positive(value);
            if (parsed != null) return parsed;
        }
        return null;
    }

    private static Double positive(Object value) {
        if (value == null) return null;
        try {
            double number = Double.parseDouble(String.valueOf(value).trim());
            return Double.isFinite(number) && number > 0 ? number : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static double round(double value, int digits) {
        double scale = Math.pow(10, digits);
        return Math.round(value * scale) / scale;
    }
}
