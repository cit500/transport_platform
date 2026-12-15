package com.plantplatform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** 规划只读数据库，不调用车辆规则，不发布首页重车评估结论。 */
@Service
public class RoadPlanService {
    private static final List<Map<String, Object>> CHONGQING_HUBS = List.of(
            hub("招商局重庆交通科研设计院", "南岸区 · 学府大道", 106.5789, 29.5179),
            hub("解放碑", "渝中区 · 中心商圈", 106.5770, 29.5572),
            hub("观音桥", "江北区 · 商圈枢纽", 106.5305, 29.5754),
            hub("重庆北站", "两江新区 · 铁路枢纽", 106.5501, 29.6094),
            hub("重庆西站", "沙坪坝区 · 铁路枢纽", 106.4375, 29.4998),
            hub("沙坪坝站", "沙坪坝区 · 铁路枢纽", 106.4628, 29.5408),
            hub("重庆江北国际机场", "渝北区 · 航空枢纽", 106.6417, 29.7192),
            hub("南坪", "南岸区 · 交通枢纽", 106.5718, 29.5262),
            hub("杨家坪", "九龙坡区 · 商圈枢纽", 106.5129, 29.5015),
            hub("大坪", "渝中区 · 交通节点", 106.5162, 29.5414),
            hub("重庆大学城", "沙坪坝区 · 高教区", 106.3067, 29.6052),
            hub("寸滩港", "江北区 · 港口物流", 106.6095, 29.6093),
            hub("果园港", "两江新区 · 多式联运港", 106.7985, 29.6194),
            hub("茶园新区", "南岸区 · 东部门户", 106.6524, 29.4926),
            hub("礼嘉", "两江新区 · 北部片区", 106.5061, 29.6693),
            hub("悦来国际博览中心", "两江新区 · 会展片区", 106.5449, 29.7219),
            hub("西部科学城", "高新区 · 含谷片区", 106.3422, 29.5245),
            hub("朝天门", "渝中区 · 两江交汇", 106.5877, 29.5665),
            hub("磁器口", "沙坪坝区 · 嘉陵江岸", 106.4525, 29.5799),
            hub("鱼嘴", "江北区 · 工业物流园", 106.7745, 29.6168),
            hub("西永微电园", "沙坪坝区 · 产业园", 106.3266, 29.5679),
            hub("永川东站", "永川区 · 渝西枢纽", 105.9324, 29.3652),
            hub("万州北站", "万州区 · 渝东北枢纽", 108.4048, 30.8691),
            hub("涪陵北站", "涪陵区 · 渝东南通道", 107.3095, 29.7662)
    );

    private static Map<String, Object> hub(String name, String subtitle, double lon, double lat) {
        return Map.of("name", name, "subtitle", subtitle, "category", "地标", "longitude", lon, "latitude", lat);
    }

    private final RoadGraphService graphs;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public RoadPlanService(RoadGraphService graphs, @Qualifier("platformJdbcTemplate") JdbcTemplate jdbc,
                           ObjectMapper mapper) {
        this.graphs = graphs; this.jdbc = jdbc; this.mapper = mapper;
    }

    /** 搜索重庆常用地标、区县中心、在役桥隧与路网道路，支持纯离线文本起终点检索。 */
    public List<Map<String, Object>> searchPlaces(String rawQuery, int rawLimit) {
        int limit = Math.max(1, Math.min(rawLimit <= 0 ? 12 : rawLimit, 20));
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.isEmpty()) {
            return CHONGQING_HUBS.subList(0, Math.min(limit, 8));
        }

        String lower = query.toLowerCase(Locale.ROOT);
        String like = "%" + query + "%";
        Map<String, Map<String, Object>> dedup = new LinkedHashMap<>();

        for (var hub : CHONGQING_HUBS) {
            if (dedup.size() >= limit) break;
            String name = String.valueOf(hub.get("name")).toLowerCase(Locale.ROOT);
            String sub = String.valueOf(hub.get("subtitle")).toLowerCase(Locale.ROOT);
            if (name.contains(lower) || sub.contains(lower)) {
                dedup.putIfAbsent("hub:" + hub.get("name"), hub);
            }
        }

        if (dedup.size() < limit) {
            try {
                int remain = limit - dedup.size();
                for (var row : jdbc.queryForList(
                        "SELECT region_name, center_longitude, center_latitude FROM region " +
                        "WHERE region_name LIKE ? AND center_longitude IS NOT NULL AND center_latitude IS NOT NULL " +
                        "ORDER BY id LIMIT ?", like, remain)) {
                    String name = String.valueOf(row.get("region_name"));
                    Double lon = toDouble(row.get("center_longitude"));
                    Double lat = toDouble(row.get("center_latitude"));
                    if (lon != null && lat != null) {
                        dedup.putIfAbsent("region:" + name,
                                Map.of("name", name, "subtitle", "重庆市行政区县中心", "category", "区县",
                                        "longitude", lon, "latitude", lat));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (dedup.size() < limit) {
            try {
                int remain = limit - dedup.size();
                for (var row : jdbc.queryForList(
                        "SELECT asset_name, asset_code, asset_type, longitude, latitude FROM transport_asset " +
                        "WHERE service_status<>'CLOSED' AND longitude IS NOT NULL AND latitude IS NOT NULL " +
                        "AND (asset_name LIKE ? OR asset_code LIKE ?) ORDER BY id LIMIT ?", like, like, remain)) {
                    String name = String.valueOf(row.get("asset_name"));
                    String code = row.get("asset_code") == null ? "" : String.valueOf(row.get("asset_code"));
                    String type = "TUNNEL".equals(row.get("asset_type")) ? "隧道" : "桥梁";
                    Double lon = toDouble(row.get("longitude"));
                    Double lat = toDouble(row.get("latitude"));
                    if (lon != null && lat != null) {
                        dedup.putIfAbsent("asset:" + name,
                                Map.of("name", name, "subtitle", code.isBlank() ? "在役" + type : code,
                                        "category", type, "longitude", lon, "latitude", lat));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (dedup.size() < limit) {
            try {
                int remain = limit - dedup.size();
                for (var row : jdbc.queryForList(
                        "SELECT name, MAX(ref) AS ref, ROUND(AVG(lon), 6) AS lon, ROUND(AVG(lat), 6) AS lat " +
                        "FROM (SELECT COALESCE(NULLIF(TRIM(road_name), ''), TRIM(road_ref)) AS name, " +
                        "TRIM(COALESCE(road_ref, '')) AS ref, " +
                        "ST_X(ST_Centroid(ST_SRID(geom, 0))) AS lon, " +
                        "ST_Y(ST_Centroid(ST_SRID(geom, 0))) AS lat " +
                        "FROM road_edge WHERE geom IS NOT NULL AND (road_name LIKE ? OR road_ref LIKE ?) LIMIT 200) t " +
                        "WHERE name IS NOT NULL AND name <> '' GROUP BY name ORDER BY name LIMIT ?",
                        like, like, remain)) {
                    String name = String.valueOf(row.get("name"));
                    String ref = row.get("ref") == null ? "" : String.valueOf(row.get("ref"));
                    Double lon = toDouble(row.get("lon"));
                    Double lat = toDouble(row.get("lat"));
                    if (lon != null && lat != null) {
                        dedup.putIfAbsent("road:" + name,
                                Map.of("name", name, "subtitle", ref.isBlank() ? "路网路段中心" : "道路编号 " + ref,
                                        "category", "道路", "longitude", lon, "latitude", lat));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        return new ArrayList<>(dedup.values()).subList(0, Math.min(dedup.size(), limit));
    }

    private static Double toDouble(Object raw) {
        if (!(raw instanceof Number n)) return null;
        double v = n.doubleValue();
        return Double.isFinite(v) ? v : null;
    }

    public Map<String, Object> plan(Map<String, Object> input) {
        long started = System.nanoTime();
        double olon = coordinate(input, "originLongitude", 180), olat = coordinate(input, "originLatitude", 90);
        double dlon = coordinate(input, "destinationLongitude", 180), dlat = coordinate(input, "destinationLatitude", 90);
        RoadGraphService.Graph graph = graphs.graph();
        List<Long> disabledAssetIds = parseIdList(input.get("disabledAssetIds"), 500);
        Set<Long> disabledEdgeIds = resolveDisabledEdges(disabledAssetIds);
        long snapStart = System.nanoTime();
        var origin = RoadGraphService.nearest(graph, olon, olat);
        var destination = RoadGraphService.nearest(graph, dlon, dlat);
        double snapMs = elapsed(snapStart);
        long solveStart = System.nanoTime();
        var path = PathFinder.solve(graph.adjacency(), origin.id(), destination.id(), disabledEdgeIds);
        double solveMs = elapsed(solveStart);
        boolean detour = !disabledAssetIds.isEmpty();
        String message = !path.reachable()
                ? (detour ? "避开禁行设施后起点与终点在当前路网中不连通" : "起点与终点在当前路网中不连通")
                : origin.id() == destination.id()
                ? "起终点匹配到同一路网节点，路网距离为 0"
                : (detour ? "已完成保通绕行路径规划（已避开 " + disabledAssetIds.size() + " 处禁行设施）" : "已完成双向简化路网最短路径规划");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reachable", path.reachable());
        result.put("status", !path.reachable() ? "UNREACHABLE" : origin.id() == destination.id() ? "SAME_NODE" : "SUCCESS");
        result.put("message", message);
        result.put("disabledAssetIds", disabledAssetIds);
        result.put("disabledEdgeCount", disabledEdgeIds.size());
        result.put("origin", endpoint(origin, olon, olat));
        result.put("destination", endpoint(destination, dlon, dlat));
        result.put("distanceM", path.reachable() ? path.lengthM() : null);
        result.put("distanceKm", path.reachable() ? path.lengthM() / 1000 : null);
        result.put("edgeCount", path.steps().size());
        result.put("nodeIds", path.reachable() ? nodeIds(origin.id(), path.steps()) : List.of());
        result.put("edgeIds", path.steps().stream().map(PathFinder.Step::edgeId).toList());
        result.put("network", Map.of("nodeCount", graph.nodes().size(), "edgeCount", graph.edgeCount(),
                "builtAt", graph.builtAt(), "buildMs", graph.buildMs(), "directionMode", "BIDIRECTIONAL"));

        List<Map<String, Object>> segments = new ArrayList<>();
        LinkedHashMap<Long, Map<String, Object>> assets = new LinkedHashMap<>();
        if (!path.steps().isEmpty()) {
            List<Long> ids = path.steps().stream().map(PathFinder.Step::edgeId).toList();
            String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
            Map<Long, Map<String, Object>> edges = new HashMap<>();
            for (var row : jdbc.queryForList("SELECT id,road_name roadName,road_ref roadRef,road_class roadClass," +
                    "ST_AsGeoJSON(geom,7) geometryJson FROM road_edge WHERE id IN (" + marks + ")", ids.toArray()))
                edges.put(((Number) row.get("id")).longValue(), row);
            Map<Long, List<Map<String, Object>>> bindings = new HashMap<>();
            for (var row : jdbc.queryForList("SELECT r.road_edge_id roadEdgeId,a.id assetId,a.asset_code assetCode," +
                    "a.asset_name assetName,a.asset_type assetType,a.service_status serviceStatus,a.longitude,a.latitude," +
                    "b.design_load_ton designLoadTon,b.deck_width_m deckWidthM," +
                    "t.vertical_clearance_m verticalClearanceM,t.horizontal_clearance_m horizontalClearanceM " +
                    "FROM asset_road_relation r JOIN transport_asset a ON a.id=r.asset_id " +
                    "LEFT JOIN bridge_detail b ON b.asset_id=a.id LEFT JOIN tunnel_detail t ON t.asset_id=a.id " +
                    "WHERE a.service_status<>'CLOSED' AND r.road_edge_id IN (" + marks + ") ORDER BY a.id", ids.toArray()))
                bindings.computeIfAbsent(((Number) row.get("roadEdgeId")).longValue(), k -> new ArrayList<>()).add(row);
            for (var step : path.steps()) {
                var edge = edges.get(step.edgeId());
                if (edge == null) throw new IllegalStateException("路网数据已变化，请重启后端刷新拓扑");
                List<List<Double>> points = geometry(String.valueOf(edge.get("geometryJson")));
                var from = graph.nodes().get(step.from());
                var first = points.get(0); var last = points.get(points.size() - 1);
                if (RoadGraphService.distanceM(from.longitude(), from.latitude(), last.get(1), last.get(0))
                        < RoadGraphService.distanceM(from.longitude(), from.latitude(), first.get(1), first.get(0)))
                    Collections.reverse(points);
                Map<String, Object> segment = new LinkedHashMap<>();
                segment.put("edgeId", step.edgeId()); segment.put("fromNodeId", step.from()); segment.put("toNodeId", step.to());
                segment.put("lengthM", step.lengthM()); segment.put("roadName", edge.get("roadName"));
                segment.put("roadRef", edge.get("roadRef")); segment.put("roadClass", edge.get("roadClass"));
                segment.put("points", points); segments.add(segment);
                for (var row : bindings.getOrDefault(step.edgeId(), List.of())) {
                    long assetId = ((Number) row.get("assetId")).longValue();
                    if (!assets.containsKey(assetId)) {
                        Map<String, Object> asset = new LinkedHashMap<>(row);
                        asset.put("id", assetId); asset.put("firstEdgeId", step.edgeId());
                        asset.put("sequence", assets.size() + 1);
                        // 无台账坐标时仍保留清单，定位到首次经过的绑定边。
                        var focus = points.get(points.size() / 2);
                        asset.put("focusLatitude", row.get("latitude") == null ? focus.get(0) : row.get("latitude"));
                        asset.put("focusLongitude", row.get("longitude") == null ? focus.get(1) : row.get("longitude"));
                        assets.put(assetId, asset);
                    }
                }
            }
        }
        result.put("segments", segments);
        result.put("assets", new ArrayList<>(assets.values()));
        result.put("bridgeCount", assets.values().stream().filter(a -> "BRIDGE".equals(a.get("assetType"))).count());
        result.put("tunnelCount", assets.values().stream().filter(a -> "TUNNEL".equals(a.get("assetType"))).count());
        result.put("timings", Map.of("snapMs", snapMs, "solveMs", solveMs, "totalMs", elapsed(started)));
        return result;
    }

    private Set<Long> resolveDisabledEdges(List<Long> disabledAssetIds) {
        if (disabledAssetIds.isEmpty()) return Set.of();
        String marks = String.join(",", Collections.nCopies(disabledAssetIds.size(), "?"));
        Set<Long> edgeIds = new HashSet<>();
        for (var row : jdbc.queryForList(
                "SELECT DISTINCT road_edge_id FROM asset_road_relation WHERE asset_id IN (" + marks + ")",
                disabledAssetIds.toArray())) {
            Object edgeId = row.get("road_edge_id");
            if (edgeId instanceof Number n) edgeIds.add(n.longValue());
        }
        return edgeIds;
    }

    private static List<Long> parseIdList(Object raw, int maxSize) {
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> list)) throw new IllegalArgumentException("disabledAssetIds 必须为设施编号数组");
        if (list.size() > maxSize) throw new IllegalArgumentException("禁行设施数量不能超过 " + maxSize);
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (Object item : list) {
            try {
                long id = Long.parseLong(String.valueOf(item));
                if (id <= 0) throw new NumberFormatException();
                ids.add(id);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("disabledAssetIds 包含无效设施编号");
            }
        }
        return new ArrayList<>(ids);
    }

    private List<List<Double>> geometry(String json) {
        try {
            JsonNode shape = mapper.readTree(json);
            if (!"LineString".equals(shape.path("type").asText())) throw new IllegalArgumentException();
            List<List<Double>> points = new ArrayList<>();
            for (var pair : shape.path("coordinates")) points.add(List.of(pair.get(1).asDouble(), pair.get(0).asDouble()));
            if (points.size() < 2) throw new IllegalArgumentException();
            return points;
        } catch (Exception e) { throw new IllegalStateException("路径道路几何无效，无法绘制真实路线"); }
    }

    private static List<Long> nodeIds(long origin, List<PathFinder.Step> steps) {
        List<Long> nodes = new ArrayList<>(); nodes.add(origin);
        steps.forEach(s -> nodes.add(s.to())); return nodes;
    }
    private static Map<String, Object> endpoint(RoadGraphService.Node node, double lon, double lat) {
        return Map.of("input", Map.of("longitude", lon, "latitude", lat),
                "node", Map.of("id", node.id(), "longitude", node.longitude(), "latitude", node.latitude()),
                "snapDistanceM", RoadGraphService.distanceM(lon, lat, node.longitude(), node.latitude()));
    }
    private static double coordinate(Map<String, Object> input, String field, int limit) {
        Object raw = input.get(field);
        try {
            if (raw == null || String.valueOf(raw).isBlank()) throw new NumberFormatException();
            double value = Double.parseDouble(String.valueOf(raw));
            if (!Double.isFinite(value) || Math.abs(value) > limit) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException e) { throw new IllegalArgumentException(field + " 必须为有效经纬度（±" + limit + "）"); }
    }
    private static double elapsed(long start) { return (System.nanoTime() - start) / 1e6; }
}
