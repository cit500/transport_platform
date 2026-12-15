package com.plantplatform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 路网韧性评估引擎（N-D-T + F 三维指标 + 应急可达两阶段抢修 + N-1 关键桥隧识别）。
 *
 * <ul>
 *   <li>N(t)（路网结构）：0.5 × 最大连通分量节点占比 C(t)/C0 + 0.5 × 代表点距离效率 E(t)/E0；</li>
 *   <li>D(t)（路网冗余）：1.5×t0 有效备选绕行通道比例相对灾前保持率；</li>
 *   <li>T(t)（交通服务）：需求加权可达率 P_cab(t) × 通行效率 Φ(t)；</li>
 *   <li>F(t) = (N(t) + D(t) + T(t)) / 3，灾前基准均归一化为 1.0（100%）；</li>
 *   <li>两阶段抢修：DS3 应急抢通 7 天（红→黄限行）/ 永久 90(桥) 或 120(隧) 天；DS4 应急抢通 15 天 / 永久 180(桥) 或 240(隧) 天。</li>
 * </ul>
 */
@Service
public class ResilienceService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final double REDUNDANCY_FACTOR = 1.5;
    private static final double T90_THRESHOLD = 0.90;
    private static final int MAX_OD_COUNT = 24;
    private static final int MAX_OVERLAY_EDGES = 320;

    private final JdbcTemplate jdbc;
    private final AnalysisStore store;
    private final RoadGraphService roadGraphService;

    private volatile NetworkCache cachedNetwork;

    public ResilienceService(@Qualifier("platformJdbcTemplate") JdbcTemplate jdbc,
                             AnalysisStore store,
                             RoadGraphService roadGraphService) {
        this.jdbc = jdbc;
        this.store = store;
        this.roadGraphService = roadGraphService;
    }

    // ------------------------------------------------------------------ 损伤等级与工期映射表

    private record DsSpec(int dsIndex, double eta, double gammaV, double multiplier, String passStatus,
                          boolean blocked, int bridgeEmergencyDays, int tunnelEmergencyDays,
                          int bridgeDays, int tunnelDays) {
        int durationDays(String assetType) {
            return "TUNNEL".equalsIgnoreCase(assetType) ? tunnelDays : bridgeDays;
        }

        int emergencyDays(String assetType) {
            return "TUNNEL".equalsIgnoreCase(assetType) ? tunnelEmergencyDays : bridgeEmergencyDays;
        }
    }

    private static final DsSpec[] DS_SPECS = {
            new DsSpec(0, 1.00, 1.00, 1.00, "PASS", false, 0, 0, 0, 0),
            new DsSpec(1, 0.95, 0.90, 1.0 / 0.90, "PASS", false, 0, 0, 7, 10),
            new DsSpec(2, 0.80, 0.60, 1.0 / 0.60, "CONDITIONAL", false, 0, 0, 30, 45),
            new DsSpec(3, 0.50, 0.00, Double.POSITIVE_INFINITY, "BLOCKED", true, 7, 7, 90, 120),
            new DsSpec(4, 0.00, 0.00, Double.POSITIVE_INFINITY, "BLOCKED", true, 15, 15, 180, 240)
    };

    private record AssetInfo(long assetId, String assetCode, String assetName, String assetType,
                             String regionCode, double longitude, double latitude,
                             List<Long> edgeIds, List<Long> accessNodeIds) {}

    private record BoundEdge(long roadEdgeId, String roadName, String roadRef, String roadClass,
                             double lengthM, long fromNodeId, long toNodeId, String regionCode,
                             List<List<Double>> points, List<Long> boundAssetIds) {}

    private record OdSpec(int id, String name, String originName, String destName,
                          String originRegionCode, String destRegionCode,
                          long originNodeId, long destNodeId, double demandVehH,
                          double baselineTime, List<Long> baselineEdgeIds, Set<Long> baselineAssetIds,
                          boolean hasBaselineAlt) {}

    private record EmergencyStation(String stationId, String label, long nodeId,
                                    double longitude, double latitude) {}

    private record DemoPreset(String scenarioId, String name, String description, Map<Long, Integer> dsByAssetId) {}

    private record OdRuntime(OdSpec spec, boolean reachable, double travelTime,
                             double detourRatio, double efficiency, boolean hasAlt,
                             List<Long> edgeIds) {}

    private record Snapshot(double n, double d, double t, double f,
                            double lccRatio, double distEffRatio,
                            double accessibilityRate, double efficiency,
                            int altCount, List<OdRuntime> odRuntimes,
                            Set<Long> isolatedEdgeIds,
                            Set<Long> detourEdgeIds,
                            Set<Long> blockedOdEdgeIds) {}

    private record ScheduledTask(int rank, AssetInfo asset, int dsIndex, int crewId,
                                 int startDay, Integer emergencyOpenDay, int finishDay,
                                 int emergencyDays, int durationDay,
                                 boolean unlockedByEmergencyPass,
                                 int affectedOdCount, double impactDropPct,
                                 String statusAtHorizon) {}

    /**
     * 紧凑原语图拓扑（供高频 BFS 连通分量与 20 代表点 Dijkstra 使用，不改变 PathFinder 原有契约）。
     */
    private record CompactGraph(int nodeCount, long[] nodeIds, Map<Long, Integer> nodeToIdx,
                                int[] edgeFromIdx, int[] edgeToIdx, long[] edgeIds,
                                double[] edgeLenM, int[][] adjEdgeIdx, int[][] adjNeighborIdx) {}

    private record NetworkCache(String graphBuiltAt, RoadGraphService.Graph graph,
                                CompactGraph compact,
                                List<AssetInfo> assets, Map<Long, AssetInfo> assetById,
                                Map<Long, BoundEdge> boundEdgeById, Map<Long, List<Long>> assetIdsByEdge,
                                Map<Long, List<Long>> allEdgeNodesByEdgeId,
                                List<EmergencyStation> emergencyStations,
                                int[] hubNodeIndices, int lcc0Size, double e0Sum,
                                List<OdSpec> odCorridors, double totalDemand, int baselineAltCount,
                                List<Map<String, Object>> criticalAssets,
                                Map<Long, Map<String, Object>> criticalByAssetId) {}

    // ------------------------------------------------------------------ 预置基础配置

    private record StationDef(String stationId, String label, double lon, double lat) {}

    // 参考 模块开发/RoadNet8786/app/config/ae_point_set.json 预置重庆 6 处片区救援点 + 1 处两江核心点
    private static final List<StationDef> STATION_DEFS = List.of(
            new StationDef("ST-LJ", "两江中心应急点", 106.5840, 29.6150),
            new StationDef("ST-SPB", "沙坪坝西永", 106.3861102, 29.6039641),
            new StationDef("ST-JJ-WT", "江津吴滩", 106.0619153, 29.2455898),
            new StationDef("ST-FL", "涪陵城区", 107.3274646, 29.6492777),
            new StationDef("ST-WZ", "万州天津路", 108.4015859, 30.7566435),
            new StationDef("ST-YY", "云阳云江大道", 108.6984342, 30.9263624),
            new StationDef("ST-QJ", "黔江交通路", 108.7686344, 29.5330917)
    );

    private record HubDef(String label, double lon, double lat) {}

    private static final List<HubDef> HUB_DEFS = List.of(
            new HubDef("渝中解放碑", 106.577, 29.557),
            new HubDef("南岸南坪", 106.571, 29.526),
            new HubDef("两江观音桥", 106.535, 29.575),
            new HubDef("九龙坡杨家坪", 106.512, 29.506),
            new HubDef("沙坪坝三峡广场", 106.462, 29.541),
            new HubDef("大渡口城区", 106.482, 29.484),
            new HubDef("巴南鱼洞", 106.516, 29.383),
            new HubDef("璧山城区", 106.228, 29.592),
            new HubDef("两江礼嘉", 106.493, 29.662),
            new HubDef("两江龙兴", 106.795, 29.690),
            new HubDef("南岸茶园", 106.652, 29.498),
            new HubDef("北碚城区", 106.396, 29.805),
            new HubDef("两江空港", 106.641, 29.729),
            new HubDef("江津几江", 106.259, 29.290),
            new HubDef("永川城区", 105.927, 29.356),
            new HubDef("合川城区", 106.276, 29.972),
            new HubDef("长寿城区", 107.075, 29.858),
            new HubDef("涪陵城区", 107.390, 29.703),
            new HubDef("万州城区", 108.382, 30.811),
            new HubDef("开州城区", 108.393, 31.161)
    );

    private static final List<DemoPreset> DEMO_PRESETS = List.of(
            new DemoPreset(
                    "demo-central-quake",
                    "主城跨江强震情景（默认）",
                    "模拟主城跨江走廊与中梁山通道受强震影响：4座骨干桥隧重度阻断（DS3），2座跨江桥梁中度降效（DS2），2座轻度受损（DS1）。",
                    Map.of(
                            9L, 3,   // 重庆长江大桥
                            10L, 3,  // 鹅公岩大桥
                            4L, 3,   // 重庆菜园坝长江大桥
                            6L, 3,   // 重庆中梁山隧道
                            2L, 2,   // 重庆朝天门长江大桥
                            5L, 2,   // 重庆嘉华大桥
                            3L, 1,   // 重庆鱼洞长江大桥
                            11L, 1,  // 双碑隧道
                            8L, 0,   // 重庆铜锣山隧道
                            12L, 0   // 万开隧道
                    )
            ),
            new DemoPreset(
                    "demo-corridor-extreme",
                    "极端跨江+穿山复合震害情景",
                    "模拟极端震害叠加影响：核心跨江大桥与中梁山隧道严重毁坏（DS4），多条东西向隧道与跨江通道同步阻断或限行。",
                    Map.of(
                            9L, 4,   // 重庆长江大桥
                            6L, 4,   // 重庆中梁山隧道
                            2L, 3,   // 重庆朝天门长江大桥
                            8L, 3,   // 重庆铜锣山隧道
                            12L, 3,  // 万开隧道
                            3L, 2,   // 重庆鱼洞长江大桥
                            5L, 2,   // 重庆嘉华大桥
                            10L, 2,  // 鹅公岩大桥
                            11L, 2,  // 双碑隧道
                            4L, 1    // 重庆菜园坝长江大桥
                    )
            )
    );

    private record CandidateOdDef(String originName, String destName, String originRegion, String destRegion,
                                  double originLon, double originLat, double destLon, double destLat,
                                  double demandVehH) {}

    private static final List<CandidateOdDef> CANONICAL_ODS = List.of(
            new CandidateOdDef("渝中解放碑", "南岸南坪", "500103", "500108", 106.577, 29.557, 106.571, 29.526, 2600),
            new CandidateOdDef("渝中朝天门", "南岸弹子石", "500103", "500108", 106.587, 29.566, 106.590, 29.584, 2200),
            new CandidateOdDef("渝中大坪", "两江观音桥", "500103", "500157", 106.521, 29.539, 106.535, 29.575, 2800),
            new CandidateOdDef("九龙坡杨家坪", "南岸四公里", "500107", "500108", 106.512, 29.506, 106.595, 29.517, 2400),
            new CandidateOdDef("大渡口城区", "巴南鱼洞", "500104", "500113", 106.482, 29.484, 106.516, 29.383, 1900),
            new CandidateOdDef("沙坪坝三峡广场", "璧山城区", "500106", "500120", 106.462, 29.541, 106.228, 29.592, 2100),
            new CandidateOdDef("沙坪坝双碑", "两江礼嘉", "500106", "500157", 106.453, 29.593, 106.493, 29.662, 1850),
            new CandidateOdDef("九龙坡石桥铺", "沙坪坝大学城", "500107", "500106", 106.484, 29.529, 106.302, 29.603, 2300),
            new CandidateOdDef("两江悦来", "两江龙兴", "500157", "500157", 106.536, 29.718, 106.795, 29.690, 1650),
            new CandidateOdDef("万州城区", "开州城区", "500101", "500154", 108.382, 30.811, 108.393, 31.161, 1500),
            new CandidateOdDef("北碚城区", "两江空港", "500109", "500157", 106.396, 29.805, 106.641, 29.729, 1600),
            new CandidateOdDef("巴南龙洲湾", "九龙坡西彭", "500113", "500107", 106.544, 29.381, 106.332, 29.342, 1450),
            new CandidateOdDef("两江鱼嘴", "渝中菜园坝", "500157", "500103", 106.774, 29.627, 106.551, 29.550, 1750),
            new CandidateOdDef("南岸茶园", "两江江北嘴", "500108", "500157", 106.652, 29.498, 106.578, 29.579, 2050),
            new CandidateOdDef("沙坪坝磁器口", "两江照母山", "500106", "500157", 106.449, 29.579, 106.512, 29.629, 1950),
            new CandidateOdDef("长寿城区", "两江新区", "500115", "500157", 107.075, 29.858, 106.584, 29.615, 1400),
            new CandidateOdDef("江津几江", "大渡口城区", "500116", "500104", 106.259, 29.290, 106.482, 29.484, 1350),
            new CandidateOdDef("永川城区", "九龙坡含谷", "500118", "500107", 105.927, 29.356, 106.352, 29.486, 1250),
            new CandidateOdDef("合川城区", "北碚城区", "500117", "500109", 106.276, 29.972, 106.396, 29.805, 1200),
            new CandidateOdDef("涪陵城区", "南岸茶园", "500102", "500108", 107.390, 29.703, 106.652, 29.498, 1300)
    );

    // ------------------------------------------------------------------ bootstrap

    public Map<String, Object> bootstrap() {
        NetworkCache net = ensureNetwork();
        Map<String, Object> out = new LinkedHashMap<>();

        List<Map<String, Object>> demos = new ArrayList<>();
        for (DemoPreset preset : DEMO_PRESETS) {
            demos.add(buildDemoView(preset, net));
        }
        out.put("demoScenarios", demos);

        List<Map<String, Object>> disasterTasks = new ArrayList<>();
        for (Map<String, Object> task : store.recent("DISASTER")) {
            if (!"SUCCESS".equals(String.valueOf(task.get("status")))) continue;
            long taskId = toLong(task.get("id"), 0L);
            if (taskId <= 0) continue;
            Map<String, Object> row = new LinkedHashMap<>(task);
            Map<Long, Integer> dsMap = loadDisasterTaskDamageMap(taskId);
            List<Map<String, Object>> preview = buildScenarioAssetList(dsMap, net);
            int damaged = (int) preview.stream().filter(a -> toInt(a.get("dsIndex"), 0) > 0).count();
            row.put("damagedCount", damaged);
            row.put("assets", preview);
            disasterTasks.add(row);
        }
        out.put("disasterTasks", disasterTasks);

        List<Map<String, Object>> assetRows = new ArrayList<>();
        for (AssetInfo asset : net.assets()) {
            assetRows.add(assetBaseMap(asset));
        }
        out.put("assets", assetRows);
        out.put("recentTasks", store.recent("RESILIENCE").stream()
                .filter(t -> "SUCCESS".equals(String.valueOf(t.get("status"))))
                .toList());

        out.put("emergencyStations", emergencyStationMaps(net));
        out.put("criticalAssets", net.criticalAssets());
        out.put("baseline", baselineSummaryMap(net));

        out.put("defaults", Map.of(
                "scenarioId", DEMO_PRESETS.get(0).scenarioId(),
                "crews", 3,
                "startDay", 1,
                "horizonDay", 180,
                "priority", "criticality_first"
        ));
        out.put("priorities", List.of(
                Map.of("value", "criticality_first", "label", "关键影响优先"),
                Map.of("value", "duration_asc", "label", "短工期优先"),
                Map.of("value", "severity_desc", "label", "重损优先")
        ));

        Map<String, Object> netStats = new LinkedHashMap<>();
        try {
            Map<String, Object> dbStats = jdbc.queryForMap("""
                    SELECT (SELECT COUNT(*) FROM road_node) nodeCount,
                           (SELECT COUNT(*) FROM road_edge) roadCount,
                           (SELECT ROUND(COALESCE(SUM(length_m),0)/1000,2) FROM road_edge) roadLengthKm
                    """);
            if (dbStats != null) netStats.putAll(dbStats);
        } catch (RuntimeException ignored) {
            netStats.put("nodeCount", net.graph().nodes().size());
            netStats.put("roadCount", net.graph().edgeCount());
        }
        netStats.put("assetCount", net.assets().size());
        netStats.put("odCount", net.odCorridors().size());
        netStats.put("hubCount", net.hubNodeIndices().length);
        netStats.put("emergencyStationCount", net.emergencyStations().size());
        out.put("network", netStats);
        return out;
    }

    // ------------------------------------------------------------------ evaluate（纯计算，不落库）

    public Map<String, Object> evaluate(Map<String, Object> input) {
        long tStart = System.nanoTime();
        Map<String, Object> safeInput = input == null ? Map.of() : input;
        NetworkCache net = ensureNetwork();

        int crews = Math.max(1, Math.min(5, toInt(safeInput.get("crews"), 3)));
        int startDay = Math.max(0, Math.min(30, toInt(safeInput.get("startDay"), 1)));
        int horizonDay = Math.max(30, Math.min(720, toInt(safeInput.get("horizonDay"), 180)));
        String priority = normalizePriority(text(safeInput.get("priority"), "criticality_first"));

        // 1. 解析灾后初始损伤情景 + 支持单设施 DS0–DS4 微调覆盖
        Long disasterTaskId = safeInput.get("disasterTaskId") == null || String.valueOf(safeInput.get("disasterTaskId")).isBlank()
                ? null : toLong(safeInput.get("disasterTaskId"), 0L);
        String requestedScenarioId = text(safeInput.get("scenarioId"), DEMO_PRESETS.get(0).scenarioId());

        String scenarioSource;
        String scenarioId;
        String scenarioName;
        Map<Long, Integer> initialDsMap;

        if (disasterTaskId != null && disasterTaskId > 0) {
            scenarioSource = "DISASTER_TASK";
            scenarioId = "disaster-" + disasterTaskId;
            scenarioName = resolveDisasterTaskName(disasterTaskId);
            initialDsMap = loadDisasterTaskDamageMap(disasterTaskId);
        } else {
            DemoPreset preset = findPreset(requestedScenarioId);
            scenarioSource = "DEMO";
            scenarioId = preset.scenarioId();
            scenarioName = preset.name();
            initialDsMap = mapPresetToInServiceAssets(preset, net);
        }

        Map<Long, Integer> postDsMap = new LinkedHashMap<>();
        for (AssetInfo asset : net.assets()) {
            int ds = Math.max(0, Math.min(4, initialDsMap.getOrDefault(asset.assetId(), 0)));
            postDsMap.put(asset.assetId(), ds);
        }

        int overrideCount = 0;
        if (safeInput.get("assetOverrides") instanceof Map<?, ?> overrides) {
            for (Map.Entry<?, ?> entry : overrides.entrySet()) {
                long aid = toLong(entry.getKey(), 0L);
                if (!postDsMap.containsKey(aid) || entry.getValue() == null) continue;
                int customDs = entry.getValue() instanceof Number n
                        ? Math.max(0, Math.min(4, n.intValue()))
                        : parseDsIndex(String.valueOf(entry.getValue()), -1);
                if (!Objects.equals(postDsMap.get(aid), customDs)) {
                    postDsMap.put(aid, customDs);
                    overrideCount++;
                }
            }
        }

        // 2. 灾后初始快照 (t = 0)
        Snapshot postSnapshot = evaluateSnapshot(postDsMap, net);

        // 3. 应急可达约束下的两阶段抢修排程
        List<ScheduledTask> tasks = scheduleRepairs(net, postDsMap, crews, startDay, horizonDay, priority);
        Map<Long, ScheduledTask> taskByAssetId = new LinkedHashMap<>();
        for (ScheduledTask task : tasks) {
            taskByAssetId.put(task.asset().assetId(), task);
        }

        // 4. 事件驱动时间轴（t=0，各抢通日，各永久完工日，horizonDay）
        TreeSet<Integer> eventDays = new TreeSet<>();
        eventDays.add(0);
        eventDays.add(horizonDay);
        for (ScheduledTask t : tasks) {
            if (t.emergencyOpenDay() != null) eventDays.add(t.emergencyOpenDay());
            eventDays.add(t.finishDay());
        }
        int fullCompletionDay = tasks.stream().mapToInt(ScheduledTask::finishDay).max().orElse(0);

        List<Map<String, Object>> fullTimeline = new ArrayList<>();
        Map<String, List<Map<String, Object>>> odSnapshotsByDay = new LinkedHashMap<>();
        Map<String, Map<String, Object>> corridorOverlaysByDay = new LinkedHashMap<>();
        Map<String, List<Long>> isolatedEdgeIdsByDay = new LinkedHashMap<>();
        Set<Long> geometryRequestEdgeIds = new LinkedHashSet<>(net.boundEdgeById().keySet());
        Snapshot horizonSnapshot = postSnapshot;

        for (int day : eventDays) {
            Map<Long, Integer> dsAtDay = new LinkedHashMap<>(postDsMap);
            List<Long> completedAssetIds = new ArrayList<>();
            List<Long> emergencyAssetIds = new ArrayList<>();
            for (ScheduledTask task : tasks) {
                if (task.finishDay() <= day) {
                    dsAtDay.put(task.asset().assetId(), 0);
                    completedAssetIds.add(task.asset().assetId());
                } else if (task.dsIndex() >= 3 && task.emergencyOpenDay() != null && task.emergencyOpenDay() <= day) {
                    dsAtDay.put(task.asset().assetId(), 2); // 抢通后按 DS2 限行开放（黄灯）
                    emergencyAssetIds.add(task.asset().assetId());
                }
            }
            Snapshot snap = day == 0 ? postSnapshot : evaluateSnapshot(dsAtDay, net);
            if (day == horizonDay) horizonSnapshot = snap;

            int remaining = tasks.size() - completedAssetIds.size();
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", day);
            point.put("timeH", day * 24);
            point.put("n", round4(snap.n()));
            point.put("d", round4(snap.d()));
            point.put("t", round4(snap.t()));
            point.put("f", round4(snap.f()));
            point.put("lccRatio", round4(snap.lccRatio()));
            point.put("distEffRatio", round4(snap.distEffRatio()));
            point.put("accessibilityRate", round4(snap.accessibilityRate()));
            point.put("efficiencyRate", round4(snap.efficiency()));
            point.put("functionRetentionRate", round4(snap.f()));
            point.put("emergencyOpenedCount", emergencyAssetIds.size());
            point.put("completedCount", completedAssetIds.size());
            point.put("remainingCount", remaining);
            point.put("emergencyAssetIds", emergencyAssetIds);
            point.put("completedAssetIds", completedAssetIds);
            fullTimeline.add(point);

            if (day <= horizonDay) {
                List<Map<String, Object>> odSnapList = new ArrayList<>();
                for (OdRuntime rt : snap.odRuntimes()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("odDemandId", rt.spec().id());
                    item.put("reachable", rt.reachable());
                    item.put("travelTime", rt.reachable() ? round2(rt.travelTime()) : null);
                    item.put("detourRatio", rt.reachable() ? round3(rt.detourRatio()) : null);
                    odSnapList.add(item);
                }
                String dayKey = String.valueOf(day);
                odSnapshotsByDay.put(dayKey, odSnapList);

                List<Long> detourEdges = snap.detourEdgeIds().stream().limit(MAX_OVERLAY_EDGES).toList();
                List<Long> blockedOdEdges = snap.blockedOdEdgeIds().stream().limit(MAX_OVERLAY_EDGES).toList();
                List<Long> isoEdges = snap.isolatedEdgeIds().stream().limit(MAX_OVERLAY_EDGES).toList();

                geometryRequestEdgeIds.addAll(detourEdges);
                geometryRequestEdgeIds.addAll(blockedOdEdges);
                geometryRequestEdgeIds.addAll(isoEdges);

                corridorOverlaysByDay.put(dayKey, Map.of(
                        "detourEdgeIds", detourEdges,
                        "blockedEdgeIds", blockedOdEdges
                ));
                isolatedEdgeIdsByDay.put(dayKey, isoEdges);
            }
        }

        List<Map<String, Object>> windowTimeline = fullTimeline.stream()
                .filter(p -> toInt(p.get("day"), 0) <= horizonDay)
                .toList();

        // 右连续矩形积分 [0, horizonDay]
        double nAvg = integrateMetric(fullTimeline, "n", horizonDay);
        double dAvg = integrateMetric(fullTimeline, "d", horizonDay);
        double tAvg = integrateMetric(fullTimeline, "t", horizonDay);
        double fAvg = integrateMetric(fullTimeline, "f", horizonDay);

        double resilienceScore = round2(fAvg * 100.0);
        String resilienceLevel = classifyResilienceLevel(resilienceScore);
        Integer t90Day = findFirstThresholdDay(windowTimeline, T90_THRESHOLD);
        Integer t90ObservedDay = findFirstThresholdDay(fullTimeline, T90_THRESHOLD);
        boolean t90Reached = t90Day != null;

        // 5. 组装绑定路段、设施、抢修队列、单座恢复曲线、OD 与 N-1 关键桥隧
        List<Map<String, Object>> roadList = new ArrayList<>();
        int blockedRoadCount = 0;
        int reducedRoadCount = 0;
        double affectedRoadLengthM = 0;
        for (BoundEdge edge : net.boundEdgeById().values()) {
            int worstDs = 0;
            for (Long aid : edge.boundAssetIds()) {
                worstDs = Math.max(worstDs, postDsMap.getOrDefault(aid, 0));
            }
            DsSpec spec = DS_SPECS[worstDs];
            if (spec.blocked()) blockedRoadCount++;
            else if ("CONDITIONAL".equals(spec.passStatus())) reducedRoadCount++;
            if (worstDs > 0) affectedRoadLengthM += edge.lengthM();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("roadEdgeId", edge.roadEdgeId());
            row.put("roadName", edge.roadName());
            row.put("roadRef", edge.roadRef());
            row.put("roadClass", edge.roadClass());
            row.put("lengthM", round2(edge.lengthM()));
            row.put("regionCode", edge.regionCode());
            row.put("dsIndex", worstDs);
            row.put("damageState", "DS" + worstDs);
            row.put("status", spec.passStatus());
            row.put("passabilityStatus", spec.passStatus());
            row.put("remainingCapacityRatio", round2(spec.eta()));
            row.put("gammaV", round2(spec.gammaV()));
            row.put("boundAssetIds", edge.boundAssetIds());
            row.put("points", edge.points());
            roadList.add(row);
        }

        List<Map<String, Object>> assetResults = new ArrayList<>();
        Map<String, Object> assetCurves = new LinkedHashMap<>();
        int damagedAssetCount = 0;
        for (AssetInfo asset : net.assets()) {
            int ds = postDsMap.getOrDefault(asset.assetId(), 0);
            if (ds > 0) damagedAssetCount++;
            DsSpec spec = DS_SPECS[ds];
            ScheduledTask task = taskByAssetId.get(asset.assetId());

            Map<String, Object> item = assetBaseMap(asset);
            item.put("dsIndex", ds);
            item.put("damageState", "DS" + ds);
            item.put("damageLevel", "DS" + ds);
            item.put("initialEta", round2(spec.eta()));
            item.put("passabilityStatus", spec.passStatus());
            item.put("roadEdgeIds", asset.edgeIds());
            if (task != null) {
                item.put("crewId", task.crewId());
                item.put("startDay", task.startDay());
                item.put("emergencyOpenDay", task.emergencyOpenDay());
                item.put("emergencyDays", task.emergencyDays());
                item.put("finishDay", task.finishDay());
                item.put("durationDay", task.durationDay());
                item.put("unlockedByEmergencyPass", task.unlockedByEmergencyPass());
                item.put("statusAtHorizon", task.statusAtHorizon());
                item.put("affectedOdCount", task.affectedOdCount());
                List<Map<String, Object>> singleCurve = buildSingleAssetCurve(task, horizonDay);
                item.put("recoveryCurve", singleCurve);
                assetCurves.put(String.valueOf(asset.assetId()), Map.of(
                        "assetId", asset.assetId(),
                        "assetName", asset.assetName(),
                        "assetType", asset.assetType(),
                        "damageState", "DS" + ds,
                        "startDay", task.startDay(),
                        "emergencyOpenDay", task.emergencyOpenDay() == null ? -1 : task.emergencyOpenDay(),
                        "finishDay", task.finishDay(),
                        "points", singleCurve
                ));
            } else {
                item.put("crewId", null);
                item.put("startDay", null);
                item.put("emergencyOpenDay", null);
                item.put("emergencyDays", 0);
                item.put("finishDay", 0);
                item.put("durationDay", 0);
                item.put("unlockedByEmergencyPass", false);
                item.put("statusAtHorizon", "intact");
                item.put("affectedOdCount", 0);
                item.put("recoveryCurve", List.of(
                        Map.of("day", 0, "value", 1.0, "stage", "完好"),
                        Map.of("day", horizonDay, "value", 1.0, "stage", "完好")
                ));
            }
            assetResults.add(item);
        }

        List<Map<String, Object>> taskList = new ArrayList<>();
        for (ScheduledTask task : tasks) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rank", task.rank());
            row.put("assetId", task.asset().assetId());
            row.put("assetCode", task.asset().assetCode());
            row.put("assetName", task.asset().assetName());
            row.put("assetType", task.asset().assetType());
            row.put("regionCode", task.asset().regionCode());
            row.put("longitude", task.asset().longitude());
            row.put("latitude", task.asset().latitude());
            row.put("damageState", "DS" + task.dsIndex());
            row.put("dsIndex", task.dsIndex());
            row.put("crewId", task.crewId());
            row.put("startDay", task.startDay());
            row.put("emergencyOpenDay", task.emergencyOpenDay());
            row.put("emergencyDays", task.emergencyDays());
            row.put("finishDay", task.finishDay());
            row.put("durationDay", task.durationDay());
            row.put("unlockedByEmergencyPass", task.unlockedByEmergencyPass());
            row.put("affectedOdCount", task.affectedOdCount());
            row.put("impactDropPct", task.impactDropPct());
            row.put("roadEdgeIds", task.asset().edgeIds());
            row.put("statusAtHorizon", task.statusAtHorizon());
            taskList.add(row);
        }

        List<Map<String, Object>> odResultList = new ArrayList<>();
        double baselineTotalTime = 0;
        double postTotalTime = 0;
        int unreachableOdCount = 0;
        for (OdRuntime rt : postSnapshot.odRuntimes()) {
            baselineTotalTime += rt.spec().baselineTime();
            if (rt.reachable()) postTotalTime += rt.travelTime();
            else unreachableOdCount++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("odDemandId", rt.spec().id());
            row.put("corridorName", rt.spec().name());
            row.put("originNode", rt.spec().originName());
            row.put("destinationNode", rt.spec().destName());
            row.put("originRegionCode", rt.spec().originRegionCode());
            row.put("destinationRegionCode", rt.spec().destRegionCode());
            row.put("demandVehH", Math.round(rt.spec().demandVehH()));
            row.put("baselineTime", round2(rt.spec().baselineTime()));
            row.put("postTime", rt.reachable() ? round2(rt.travelTime()) : null);
            row.put("reachable", rt.reachable());
            row.put("detourRatio", rt.reachable() ? round3(rt.detourRatio()) : null);
            row.put("hasAlt", rt.hasAlt());
            row.put("traversedAssetIds", rt.spec().baselineAssetIds());
            odResultList.add(row);
        }

        // 批量补齐多视角叠加边几何
        Map<String, List<List<Double>>> edgeGeometries = loadEdgeGeometries(geometryRequestEdgeIds, net);

        // 6. 真实区县与 CHONGQING 汇总指标（适配首页雷达图与区县着色契约）
        List<Map<String, Object>> regionMetrics = computeRegionMetrics(
                net, postDsMap, taskByAssetId, postSnapshot, horizonSnapshot,
                resilienceScore, horizonDay);

        double elapsedMs = round2((System.nanoTime() - tStart) / 1e6);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "DRAFT");
        result.put("moduleType", "RESILIENCE");
        result.put("evaluatedAt", LocalDateTime.now().format(TIME_FMT));
        result.put("computeMs", elapsedMs);

        result.put("scenarioSource", scenarioSource);
        result.put("scenarioId", scenarioId);
        result.put("scenarioName", scenarioName);
        result.put("disasterTaskId", disasterTaskId);
        result.put("overrideCount", overrideCount);
        result.put("params", Map.of(
                "crews", crews,
                "startDay", startDay,
                "horizonDay", horizonDay,
                "priority", priority
        ));

        result.put("baseline", baselineSummaryMap(net));
        result.put("emergencyStations", emergencyStationMaps(net));
        result.put("criticalAssets", net.criticalAssets());

        result.put("resilienceScore", resilienceScore);
        result.put("resilienceLevel", resilienceLevel);
        result.put("nAvg", round4(nAvg));
        result.put("dAvg", round4(dAvg));
        result.put("tAvg", round4(tAvg));
        result.put("fAvg", round4(fAvg));
        result.put("postN", round4(postSnapshot.n()));
        result.put("postD", round4(postSnapshot.d()));
        result.put("postT", round4(postSnapshot.t()));
        result.put("postF", round4(postSnapshot.f()));
        result.put("postLccRatio", round4(postSnapshot.lccRatio()));
        result.put("postDistEffRatio", round4(postSnapshot.distEffRatio()));
        result.put("accessibilityRate", round4(postSnapshot.accessibilityRate()));
        result.put("postAccessibilityRate", round4(postSnapshot.accessibilityRate()));
        result.put("efficiencyRate", round4(postSnapshot.efficiency()));
        result.put("functionRetentionRate", round4(postSnapshot.f()));

        result.put("t90Day", t90Day);
        result.put("t90Reached", t90Reached);
        result.put("t90ObservedDay", t90ObservedDay);
        result.put("fullCompletionDay", fullCompletionDay);
        result.put("recoveryTimeH", t90Day != null ? t90Day * 24 : null);

        result.put("damagedAssetCount", damagedAssetCount);
        result.put("totalAssetCount", net.assets().size());
        result.put("blockedRoadCount", blockedRoadCount);
        result.put("reducedRoadCount", reducedRoadCount);
        result.put("affectedRoadLengthKm", round2(affectedRoadLengthM / 1000.0));
        result.put("unreachableOdCount", unreachableOdCount);
        result.put("totalOdCount", net.odCorridors().size());
        result.put("baselineTotalTravelTime", round2(baselineTotalTime));
        result.put("postTotalTravelTime", round2(postTotalTime));

        result.put("timeline", windowTimeline);
        result.put("fullTimeline", fullTimeline);
        result.put("tasks", taskList);
        result.put("assetCurves", assetCurves);
        result.put("odResults", odResultList);
        result.put("odSnapshotsByDay", odSnapshotsByDay);
        result.put("assets", assetResults);
        result.put("roads", roadList);
        result.put("edgeGeometries", edgeGeometries);
        result.put("corridorOverlaysByDay", corridorOverlaysByDay);
        result.put("isolatedEdgeIdsByDay", isolatedEdgeIdsByDay);
        result.put("regionMetrics", regionMetrics);
        return result;
    }

    // ------------------------------------------------------------------ save（唯一落库入口）

    @Transactional("platformTransactionManager")
    public Map<String, Object> save(Map<String, Object> body) {
        Map<String, Object> safeBody = body == null ? Map.of() : body;
        String taskName = text(safeBody.get("taskName"), "路网韧性评估任务");
        Map<String, Object> evalInput = safeBody.get("input") instanceof Map<?, ?> m
                ? castMap(m)
                : safeBody;

        Map<String, Object> evaluated = evaluate(evalInput);
        long taskId = store.start("RESILIENCE", taskName, evalInput);

        Object rmObj = evaluated.get("regionMetrics");
        if (rmObj instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> row)) continue;
                String code = text(row.get("regionCode"), null);
                if (code == null) continue;
                double resilienceIndex = toDouble(row.get("resilienceIndex"), 80.0);
                double connectivityScore = toDouble(row.get("connectivityScore"), 80.0);
                double recoveryCapacity = toDouble(row.get("recoveryCapacity"), 80.0);
                store.addResult(taskId, "REGION", "RESILIENCE", code, "PUBLISHED", resilienceIndex,
                        Map.of(
                                "resilienceIndex", resilienceIndex,
                                "connectivityScore", connectivityScore,
                                "recoveryCapacity", recoveryCapacity
                        ));
            }
        }

        evaluated.put("id", taskId);
        evaluated.put("taskCode", "RESILIENCE-" + String.format("%06d", taskId));
        evaluated.put("taskName", taskName);
        evaluated.put("status", "SUCCESS");
        evaluated.put("savedAt", LocalDateTime.now().format(TIME_FMT));

        store.complete(taskId, evaluated);
        return evaluated;
    }

    public Map<String, Object> result(long id) {
        return store.result(id, "RESILIENCE");
    }

    // ------------------------------------------------------------------ 基准图缓存、代表点、应急点、N-1 关键识别

    private NetworkCache ensureNetwork() {
        RoadGraphService.Graph graph = roadGraphService.graph();
        NetworkCache current = cachedNetwork;
        if (current != null && Objects.equals(current.graphBuiltAt(), graph.builtAt())) {
            return current;
        }
        synchronized (this) {
            graph = roadGraphService.graph();
            if (cachedNetwork != null && Objects.equals(cachedNetwork.graphBuiltAt(), graph.builtAt())) {
                return cachedNetwork;
            }
            cachedNetwork = buildNetworkCache(graph);
            return cachedNetwork;
        }
    }

    private NetworkCache buildNetworkCache(RoadGraphService.Graph graph) {
        CompactGraph compact = buildCompactGraph(graph);

        List<Map<String, Object>> assetRows = jdbc.queryForList("""
                SELECT id assetId, asset_code assetCode, asset_name assetName, asset_type assetType,
                       region_code regionCode, longitude, latitude
                FROM transport_asset
                WHERE service_status <> 'CLOSED'
                ORDER BY id
                """);

        List<Map<String, Object>> relRows = jdbc.queryForList("""
                SELECT r.asset_id assetId, e.id roadEdgeId, e.road_name roadName, e.road_ref roadRef,
                       e.road_class roadClass, e.length_m lengthM, e.from_node_id fromNodeId,
                       e.to_node_id toNodeId, e.region_code regionCode, ST_AsGeoJSON(e.geom) geojson
                FROM asset_road_relation r
                JOIN road_edge e ON e.id = r.road_edge_id
                ORDER BY r.asset_id, e.id
                """);

        Map<Long, List<Long>> edgesByAsset = new LinkedHashMap<>();
        Map<Long, List<Long>> assetIdsByEdge = new LinkedHashMap<>();
        Map<Long, Set<Long>> accessNodesByAsset = new LinkedHashMap<>();
        Map<Long, Map<String, Object>> rawEdgeById = new LinkedHashMap<>();

        for (Map<String, Object> row : relRows) {
            long assetId = toLong(row.get("assetId"), 0L);
            long edgeId = toLong(row.get("roadEdgeId"), 0L);
            long fromId = toLong(row.get("fromNodeId"), 0L);
            long toId = toLong(row.get("toNodeId"), 0L);
            if (assetId <= 0 || edgeId <= 0) continue;
            edgesByAsset.computeIfAbsent(assetId, k -> new ArrayList<>()).add(edgeId);
            assetIdsByEdge.computeIfAbsent(edgeId, k -> new ArrayList<>()).add(assetId);
            if (fromId > 0) accessNodesByAsset.computeIfAbsent(assetId, k -> new LinkedHashSet<>()).add(fromId);
            if (toId > 0) accessNodesByAsset.computeIfAbsent(assetId, k -> new LinkedHashSet<>()).add(toId);
            rawEdgeById.putIfAbsent(edgeId, row);
        }

        Map<Long, BoundEdge> boundEdgeById = new LinkedHashMap<>();
        for (Map.Entry<Long, Map<String, Object>> entry : rawEdgeById.entrySet()) {
            long edgeId = entry.getKey();
            Map<String, Object> row = entry.getValue();
            List<List<Double>> pts = parseGeoJsonPoints(text(row.get("geojson"), null));
            long fromId = toLong(row.get("fromNodeId"), 0L);
            long toId = toLong(row.get("toNodeId"), 0L);
            if (pts.size() < 2) {
                RoadGraphService.Node fn = graph.nodes().get(fromId);
                RoadGraphService.Node tn = graph.nodes().get(toId);
                if (fn != null && tn != null) {
                    pts = List.of(
                            List.of(fn.latitude(), fn.longitude()),
                            List.of(tn.latitude(), tn.longitude())
                    );
                }
            }
            boundEdgeById.put(edgeId, new BoundEdge(
                    edgeId,
                    text(row.get("roadName"), text(row.get("roadRef"), "桥梁/隧道关联路段 #" + edgeId)),
                    text(row.get("roadRef"), ""),
                    text(row.get("roadClass"), ""),
                    toDouble(row.get("lengthM"), 500.0),
                    fromId,
                    toId,
                    text(row.get("regionCode"), ""),
                    pts,
                    List.copyOf(assetIdsByEdge.getOrDefault(edgeId, List.of()))
            ));
        }

        Map<Long, List<Long>> allEdgeNodes = new HashMap<>();
        for (int eIdx = 0; eIdx < compact.edgeIds().length; eIdx++) {
            allEdgeNodes.put(compact.edgeIds()[eIdx], List.of(
                    compact.nodeIds()[compact.edgeFromIdx()[eIdx]],
                    compact.nodeIds()[compact.edgeToIdx()[eIdx]]
            ));
        }

        List<AssetInfo> assets = new ArrayList<>();
        Map<Long, AssetInfo> assetById = new LinkedHashMap<>();
        for (Map<String, Object> row : assetRows) {
            long id = toLong(row.get("assetId"), 0L);
            if (id <= 0) continue;
            double lon = toDouble(row.get("longitude"), 106.55);
            double lat = toDouble(row.get("latitude"), 29.56);
            List<Long> eIds = List.copyOf(edgesByAsset.getOrDefault(id, List.of()));
            Set<Long> accNodes = new LinkedHashSet<>(accessNodesByAsset.getOrDefault(id, Set.of()));
            if (accNodes.isEmpty()) {
                RoadGraphService.Node nearest = RoadGraphService.nearest(graph, lon, lat);
                if (nearest != null) accNodes.add(nearest.id());
            }
            AssetInfo info = new AssetInfo(
                    id,
                    text(row.get("assetCode"), "ASSET-" + id),
                    text(row.get("assetName"), "设施-" + id),
                    text(row.get("assetType"), "BRIDGE"),
                    text(row.get("regionCode"), ""),
                    lon, lat, eIds, List.copyOf(accNodes)
            );
            assets.add(info);
            assetById.put(id, info);
        }

        // 1. 吸附应急救援接入点
        List<EmergencyStation> stations = new ArrayList<>();
        for (StationDef s : STATION_DEFS) {
            RoadGraphService.Node nearest = RoadGraphService.nearest(graph, s.lon(), s.lat());
            if (nearest != null) {
                stations.add(new EmergencyStation(s.stationId(), s.label(), nearest.id(),
                        nearest.longitude(), nearest.latitude()));
            }
        }

        // 2. 基准最大连通分量 LCC0 与 ~20 个片区代表点基准效率 E0
        boolean[] lcc0 = computeLargestComponent(compact, Set.of());
        int lcc0Size = 0;
        for (boolean in : lcc0) if (in) lcc0Size++;

        int[] hubIndices = selectHubIndices(graph, compact, lcc0);
        double e0Sum = computeHubInverseDistanceSum(compact, hubIndices, Set.of(), Map.of());

        // 3. 验证 20–24 组代表性 OD 走廊并覆盖全部 10 座在役桥隧
        List<OdSpec> odCorridors = buildVerifiedOdCorridors(graph, assets, boundEdgeById, assetIdsByEdge);
        double totalDemand = odCorridors.stream().mapToDouble(OdSpec::demandVehH).sum();
        int baselineAltCount = (int) odCorridors.stream().filter(OdSpec::hasBaselineAlt).count();

        NetworkCache partial = new NetworkCache(
                graph.builtAt(), graph, compact,
                List.copyOf(assets), Map.copyOf(assetById),
                Map.copyOf(boundEdgeById), assetIdsByEdge, allEdgeNodes,
                List.copyOf(stations),
                hubIndices, Math.max(1, lcc0Size), Math.max(1e-12, e0Sum),
                List.copyOf(odCorridors), totalDemand, baselineAltCount,
                List.of(), Map.of()
        );

        // 4. 预计算 N-1 关键桥隧识别排名
        List<Map<String, Object>> critical = new ArrayList<>();
        Map<Long, Map<String, Object>> critMap = new LinkedHashMap<>();
        for (AssetInfo asset : assets) {
            Map<Long, Integer> singleBlock = Map.of(asset.assetId(), 4);
            Snapshot n1 = evaluateSnapshot(singleBlock, partial);
            double fDropPct = round2(Math.max(0.0, (1.0 - n1.f()) * 100.0));
            double nDropPct = round2(Math.max(0.0, (1.0 - n1.n()) * 100.0));
            double dDropPct = round2(Math.max(0.0, (1.0 - n1.d()) * 100.0));
            double tDropPct = round2(Math.max(0.0, (1.0 - n1.t()) * 100.0));

            int interruptedOd = 0;
            int affectedOd = 0;
            for (OdRuntime rt : n1.odRuntimes()) {
                if (!rt.reachable()) {
                    interruptedOd++;
                    affectedOd++;
                } else if (rt.detourRatio() > 1.005 || rt.spec().baselineAssetIds().contains(asset.assetId())) {
                    affectedOd++;
                }
            }

            String advice = interruptedOd > 0
                    ? String.format("单座阻断致全网 F 下降 %.1f%%、中断 %d 组 / 影响 %d 组 OD，建议列为抗震防护与优先保通首位",
                    fDropPct, interruptedOd, affectedOd)
                    : affectedOd > 0
                    ? String.format("单座阻断致全网 F 下降 %.1f%%、影响 %d 组监测走廊绕行，建议提前预置应急保通通道",
                    fDropPct, affectedOd)
                    : String.format("单座阻断致全网 F 下降 %.1f%%（结构效率折减 %.1f%%），局部路网具备一定绕行冗余",
                    fDropPct, nDropPct);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("assetId", asset.assetId());
            row.put("assetCode", asset.assetCode());
            row.put("assetName", asset.assetName());
            row.put("assetType", asset.assetType());
            row.put("regionCode", asset.regionCode());
            row.put("longitude", asset.longitude());
            row.put("latitude", asset.latitude());
            row.put("fDropPct", fDropPct);
            row.put("nDropPct", nDropPct);
            row.put("dDropPct", dDropPct);
            row.put("tDropPct", tDropPct);
            row.put("interruptedOdCount", interruptedOd);
            row.put("affectedOdCount", affectedOd);
            row.put("advice", advice);
            critical.add(row);
            critMap.put(asset.assetId(), row);
        }
        critical.sort(Comparator
                .comparingDouble((Map<String, Object> m) -> toDouble(m.get("fDropPct"), 0)).reversed()
                .thenComparing(Comparator.comparingInt((Map<String, Object> m) -> toInt(m.get("interruptedOdCount"), 0)).reversed())
                .thenComparing(Comparator.comparingInt((Map<String, Object> m) -> toInt(m.get("affectedOdCount"), 0)).reversed())
                .thenComparingLong(m -> toLong(m.get("assetId"), 0)));

        for (int i = 0; i < critical.size(); i++) {
            critical.get(i).put("rank", i + 1);
        }

        return new NetworkCache(
                graph.builtAt(), graph, compact,
                List.copyOf(assets), Map.copyOf(assetById),
                Map.copyOf(boundEdgeById), assetIdsByEdge, allEdgeNodes,
                List.copyOf(stations),
                hubIndices, Math.max(1, lcc0Size), Math.max(1e-12, e0Sum),
                List.copyOf(odCorridors), totalDemand, baselineAltCount,
                List.copyOf(critical), Map.copyOf(critMap)
        );
    }

    private static CompactGraph buildCompactGraph(RoadGraphService.Graph graph) {
        int n = graph.nodes().size();
        long[] nodeIds = new long[n];
        Map<Long, Integer> nodeToIdx = new HashMap<>(n * 2);
        int idx = 0;
        for (Long nid : graph.nodes().keySet()) {
            nodeIds[idx] = nid;
            nodeToIdx.put(nid, idx);
            idx++;
        }

        // 无向图按唯一 edgeId 编号
        List<PathFinder.Step> uniqueSteps = new ArrayList<>();
        Set<Long> seenEdges = new HashSet<>();
        for (List<PathFinder.Step> steps : graph.adjacency().values()) {
            for (PathFinder.Step s : steps) {
                if (seenEdges.add(s.edgeId())) uniqueSteps.add(s);
            }
        }
        int m = uniqueSteps.size();
        int[] edgeFrom = new int[m];
        int[] edgeTo = new int[m];
        long[] edgeIds = new long[m];
        double[] edgeLen = new double[m];
        List<List<Integer>> adjEdges = new ArrayList<>(n);
        List<List<Integer>> adjNeighbors = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            adjEdges.add(new ArrayList<>(4));
            adjNeighbors.add(new ArrayList<>(4));
        }

        for (int e = 0; e < m; e++) {
            PathFinder.Step s = uniqueSteps.get(e);
            int u = nodeToIdx.getOrDefault(s.from(), -1);
            int v = nodeToIdx.getOrDefault(s.to(), -1);
            if (u < 0 || v < 0) continue;
            edgeFrom[e] = u;
            edgeTo[e] = v;
            edgeIds[e] = s.edgeId();
            edgeLen[e] = s.lengthM();
            adjEdges.get(u).add(e);
            adjNeighbors.get(u).add(v);
            if (u != v) {
                adjEdges.get(v).add(e);
                adjNeighbors.get(v).add(u);
            }
        }

        int[][] adjEArr = new int[n][];
        int[][] adjNArr = new int[n][];
        for (int i = 0; i < n; i++) {
            List<Integer> le = adjEdges.get(i);
            List<Integer> ln = adjNeighbors.get(i);
            adjEArr[i] = new int[le.size()];
            adjNArr[i] = new int[ln.size()];
            for (int k = 0; k < le.size(); k++) {
                adjEArr[i][k] = le.get(k);
                adjNArr[i][k] = ln.get(k);
            }
        }

        return new CompactGraph(n, nodeIds, nodeToIdx, edgeFrom, edgeTo, edgeIds, edgeLen, adjEArr, adjNArr);
    }

    private static int[] selectHubIndices(RoadGraphService.Graph graph, CompactGraph compact, boolean[] lcc0) {
        LinkedHashSet<Integer> selected = new LinkedHashSet<>();
        for (HubDef def : HUB_DEFS) {
            RoadGraphService.Node nearest = RoadGraphService.nearest(graph, def.lon(), def.lat());
            if (nearest == null) continue;
            Integer i = compact.nodeToIdx().get(nearest.id());
            if (i != null && lcc0[i]) selected.add(i);
        }
        if (selected.size() < 4) {
            for (int i = 0; i < compact.nodeCount() && selected.size() < 20; i++) {
                if (lcc0[i]) selected.add(i);
            }
        }
        int[] out = new int[selected.size()];
        int k = 0;
        for (int v : selected) out[k++] = v;
        return out;
    }

    private List<OdSpec> buildVerifiedOdCorridors(RoadGraphService.Graph graph,
                                                   List<AssetInfo> assets,
                                                   Map<Long, BoundEdge> boundEdgeById,
                                                   Map<Long, List<Long>> assetIdsByEdge) {
        List<OdSpec> verified = new ArrayList<>();
        Set<String> seenNodePairs = new HashSet<>();
        Set<Long> coveredAssets = new HashSet<>();
        int nextId = 1;

        for (CandidateOdDef def : CANONICAL_ODS) {
            if (verified.size() >= MAX_OD_COUNT) break;
            RoadGraphService.Node origin = RoadGraphService.nearest(graph, def.originLon(), def.originLat());
            RoadGraphService.Node dest = RoadGraphService.nearest(graph, def.destLon(), def.destLat());
            if (origin == null || dest == null || origin.id() == dest.id()) continue;
            String key = origin.id() + "->" + dest.id();
            if (!seenNodePairs.add(key)) continue;

            OdSpec spec = verifyOdSpec(nextId, def.originName() + " → " + def.destName(),
                    def.originName(), def.destName(), def.originRegion(), def.destRegion(),
                    origin.id(), dest.id(), def.demandVehH(), graph, assetIdsByEdge);
            if (spec != null) {
                verified.add(spec);
                coveredAssets.addAll(spec.baselineAssetIds());
                nextId++;
            }
        }

        for (AssetInfo asset : assets) {
            if (verified.size() >= MAX_OD_COUNT) break;
            if (coveredAssets.contains(asset.assetId())) continue;
            for (Long edgeId : asset.edgeIds()) {
                BoundEdge edge = boundEdgeById.get(edgeId);
                if (edge == null) continue;
                long originNode = expandOutward(graph, edge.fromNodeId(), edgeId, 3);
                long destNode = expandOutward(graph, edge.toNodeId(), edgeId, 3);
                if (originNode == destNode) continue;
                String key = originNode + "->" + destNode;
                if (seenNodePairs.contains(key)) continue;

                OdSpec spec = verifyOdSpec(nextId,
                        asset.assetName() + "北端 → " + asset.assetName() + "南端",
                        asset.assetName() + "通道入口",
                        asset.assetName() + "通道出口",
                        asset.regionCode(),
                        edge.regionCode().isBlank() ? asset.regionCode() : edge.regionCode(),
                        originNode, destNode, 1600.0, graph, assetIdsByEdge);
                if (spec != null) {
                    seenNodePairs.add(key);
                    verified.add(spec);
                    coveredAssets.addAll(spec.baselineAssetIds());
                    nextId++;
                    break;
                }
            }
        }

        if (verified.isEmpty() && graph.nodes().size() >= 2) {
            List<Long> nodeIds = new ArrayList<>(graph.nodes().keySet());
            for (int i = 0; i < nodeIds.size() && verified.size() < MAX_OD_COUNT; i++) {
                for (int j = nodeIds.size() - 1; j > i && verified.size() < MAX_OD_COUNT; j--) {
                    long u = nodeIds.get(i);
                    long v = nodeIds.get(j);
                    String key = u + "->" + v;
                    if (seenNodePairs.contains(key)) continue;
                    OdSpec spec = verifyOdSpec(nextId, "节点" + u + " → 节点" + v,
                            "节点" + u, "节点" + v, "500103", "500108",
                            u, v, 1500.0, graph, assetIdsByEdge);
                    if (spec != null) {
                        seenNodePairs.add(key);
                        verified.add(spec);
                        nextId++;
                    }
                }
            }
        }

        return verified;
    }

    private OdSpec verifyOdSpec(int id, String name, String originName, String destName,
                                String originRegion, String destRegion,
                                long originNodeId, long destNodeId, double demandVehH,
                                RoadGraphService.Graph graph,
                                Map<Long, List<Long>> assetIdsByEdge) {
        PathFinder.Result base = PathFinder.solve(graph.adjacency(), originNodeId, destNodeId, Set.of());
        if (!base.reachable() || base.lengthM() <= 0) return null;

        List<Long> edgeIds = new ArrayList<>();
        Set<Long> assetIds = new LinkedHashSet<>();
        Set<Long> baseAssetEdges = new HashSet<>();
        for (PathFinder.Step step : base.steps()) {
            edgeIds.add(step.edgeId());
            List<Long> bound = assetIdsByEdge.get(step.edgeId());
            if (bound != null && !bound.isEmpty()) {
                assetIds.addAll(bound);
                baseAssetEdges.add(step.edgeId());
            }
        }

        boolean hasAlt = false;
        if (baseAssetEdges.isEmpty()) {
            Set<Long> midDisable = Set.of(edgeIds.get(edgeIds.size() / 2));
            PathFinder.Result alt = PathFinder.solve(graph.adjacency(), originNodeId, destNodeId, midDisable);
            hasAlt = alt.reachable() && alt.lengthM() <= REDUNDANCY_FACTOR * base.lengthM();
        } else {
            PathFinder.Result alt = PathFinder.solve(graph.adjacency(), originNodeId, destNodeId, baseAssetEdges);
            hasAlt = alt.reachable() && alt.lengthM() <= REDUNDANCY_FACTOR * base.lengthM();
        }

        return new OdSpec(id, name, originName, destName, originRegion, destRegion,
                originNodeId, destNodeId, demandVehH, base.lengthM(),
                List.copyOf(edgeIds), Set.copyOf(assetIds), hasAlt);
    }

    private static long expandOutward(RoadGraphService.Graph graph, long startNode, long forbiddenEdgeId, int maxHops) {
        long current = startNode;
        Set<Long> visited = new HashSet<>();
        visited.add(current);
        for (int hop = 0; hop < maxHops; hop++) {
            List<PathFinder.Step> steps = graph.adjacency().getOrDefault(current, List.of());
            long nextNode = current;
            for (PathFinder.Step step : steps) {
                if (step.edgeId() == forbiddenEdgeId) continue;
                if (visited.add(step.to())) {
                    nextNode = step.to();
                    break;
                }
            }
            if (nextNode == current) break;
            current = nextNode;
        }
        return current;
    }

    // ------------------------------------------------------------------ N-D-T + F 实时计算

    private Snapshot evaluateSnapshot(Map<Long, Integer> dsMap, NetworkCache net) {
        Set<Long> disabledEdges = new HashSet<>();
        Map<Long, Double> edgeMultipliers = new HashMap<>();
        for (BoundEdge edge : net.boundEdgeById().values()) {
            int worstDs = 0;
            for (Long aid : edge.boundAssetIds()) {
                worstDs = Math.max(worstDs, dsMap.getOrDefault(aid, 0));
            }
            DsSpec spec = DS_SPECS[worstDs];
            if (spec.blocked()) {
                disabledEdges.add(edge.roadEdgeId());
            } else if (spec.multiplier() > 1.0) {
                edgeMultipliers.put(edge.roadEdgeId(), spec.multiplier());
            }
        }

        // 若全网无任何阻断或降效，基准态四项全部归一化为 1.0
        if (disabledEdges.isEmpty() && edgeMultipliers.isEmpty()) {
            List<OdRuntime> perfectOds = new ArrayList<>(net.odCorridors().size());
            for (OdSpec od : net.odCorridors()) {
                perfectOds.add(new OdRuntime(od, true, od.baselineTime(), 1.0, 1.0,
                        od.hasBaselineAlt(), od.baselineEdgeIds()));
            }
            return new Snapshot(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0,
                    net.baselineAltCount(), perfectOds, Set.of(), Set.of(), Set.of());
        }

        // 1. 计算 N(t)：最大连通分量 C(t)/C0 + 代表点距离效率 E(t)/E0
        boolean[] lcc = computeLargestComponent(net.compact(), disabledEdges);
        int lccSize = 0;
        for (boolean in : lcc) if (in) lccSize++;
        double lccRatio = Math.min(1.0, (double) lccSize / net.lcc0Size());

        Set<Long> isolatedEdges = new LinkedHashSet<>(disabledEdges);
        CompactGraph cg = net.compact();
        for (int e = 0; e < cg.edgeIds().length; e++) {
            if (disabledEdges.contains(cg.edgeIds()[e])) continue;
            if (!lcc[cg.edgeFromIdx()[e]] || !lcc[cg.edgeToIdx()[e]]) {
                isolatedEdges.add(cg.edgeIds()[e]);
            }
        }

        double eCur = computeHubInverseDistanceSum(cg, net.hubNodeIndices(), disabledEdges, edgeMultipliers);
        double distEffRatio = Math.min(1.0, eCur / net.e0Sum());
        double nScore = 0.5 * lccRatio + 0.5 * distEffRatio;

        // 2. 计算 D(t) 与 T(t)：遍历代表性 OD 走廊
        List<OdRuntime> runtimes = new ArrayList<>(net.odCorridors().size());
        double reachDemand = 0;
        double weightedEffSum = 0;
        int curAltCount = 0;
        Set<Long> detourEdges = new LinkedHashSet<>();
        Set<Long> blockedOdEdges = new LinkedHashSet<>();

        for (OdSpec od : net.odCorridors()) {
            PathFinder.Result route = PathFinder.solve(net.graph().adjacency(),
                    od.originNodeId(), od.destNodeId(), disabledEdges, edgeMultipliers);
            boolean reachable = route.reachable();
            double curTime = reachable ? route.lengthM() : Double.POSITIVE_INFINITY;
            double detour = reachable ? curTime / od.baselineTime() : 0.0;
            double eff = reachable ? Math.min(1.0, od.baselineTime() / Math.max(1e-6, curTime)) : 0.0;
            List<Long> stepEdgeIds = reachable ? route.steps().stream().map(PathFinder.Step::edgeId).toList() : List.of();

            boolean hasAlt = false;
            if (reachable) {
                reachDemand += od.demandVehH();
                weightedEffSum += od.demandVehH() * eff;

                if (detour > 1.005) {
                    detourEdges.addAll(stepEdgeIds);
                }

                Set<Long> curAssetEdges = new HashSet<>();
                for (PathFinder.Step s : route.steps()) {
                    if (net.assetIdsByEdge().containsKey(s.edgeId())) {
                        curAssetEdges.add(s.edgeId());
                    }
                }
                if (curAssetEdges.isEmpty() && !route.steps().isEmpty()) {
                    curAssetEdges.add(route.steps().get(route.steps().size() / 2).edgeId());
                }
                Set<Long> altDisabled = new HashSet<>(disabledEdges);
                altDisabled.addAll(curAssetEdges);
                PathFinder.Result alt = PathFinder.solve(net.graph().adjacency(),
                        od.originNodeId(), od.destNodeId(), altDisabled, edgeMultipliers);
                hasAlt = alt.reachable() && alt.lengthM() <= REDUNDANCY_FACTOR * od.baselineTime();
                if (hasAlt) curAltCount++;
            } else {
                for (Long eid : od.baselineEdgeIds()) {
                    if (net.assetIdsByEdge().containsKey(eid) || disabledEdges.contains(eid)) {
                        blockedOdEdges.add(eid);
                    }
                }
            }
            runtimes.add(new OdRuntime(od, reachable, curTime, detour, eff, hasAlt, stepEdgeIds));
        }

        double pCab = net.totalDemand() > 0 ? reachDemand / net.totalDemand() : 1.0;
        double phi = reachDemand > 0 ? weightedEffSum / reachDemand : 0.0;
        double tScore = pCab * phi;

        double baseAltRatio = net.odCorridors().isEmpty() ? 1.0
                : (double) net.baselineAltCount() / net.odCorridors().size();
        double curAltRatio = net.odCorridors().isEmpty() ? 1.0
                : (double) curAltCount / net.odCorridors().size();
        double dScore = baseAltRatio > 0 ? Math.min(1.0, curAltRatio / baseAltRatio) : pCab;

        double fScore = (nScore + dScore + tScore) / 3.0;
        return new Snapshot(nScore, dScore, tScore, fScore, lccRatio, distEffRatio,
                pCab, phi, curAltCount, runtimes, isolatedEdges, detourEdges, blockedOdEdges);
    }

    private static boolean[] computeLargestComponent(CompactGraph cg, Set<Long> disabledEdges) {
        int n = cg.nodeCount();
        boolean[] visited = new boolean[n];
        boolean[] bestMask = new boolean[n];
        if (n == 0) return bestMask;

        int[] queue = new int[n];
        int[] compNodes = new int[n];
        int bestSize = 0;

        for (int start = 0; start < n; start++) {
            if (visited[start]) continue;
            int head = 0, tail = 0, compCount = 0;
            visited[start] = true;
            queue[tail++] = start;
            compNodes[compCount++] = start;

            while (head < tail) {
                int u = queue[head++];
                int[] edges = cg.adjEdgeIdx()[u];
                int[] nbrs = cg.adjNeighborIdx()[u];
                for (int k = 0; k < edges.length; k++) {
                    if (!disabledEdges.isEmpty() && disabledEdges.contains(cg.edgeIds()[edges[k]])) continue;
                    int v = nbrs[k];
                    if (!visited[v]) {
                        visited[v] = true;
                        queue[tail++] = v;
                        compNodes[compCount++] = v;
                    }
                }
            }
            if (compCount > bestSize) {
                bestSize = compCount;
                Arrays.fill(bestMask, false);
                for (int i = 0; i < compCount; i++) bestMask[compNodes[i]] = true;
            }
        }
        return bestMask;
    }

    private static double computeHubInverseDistanceSum(CompactGraph cg, int[] hubs,
                                                       Set<Long> disabledEdges,
                                                       Map<Long, Double> edgeMultipliers) {
        if (hubs.length < 2) return 1.0;
        int n = cg.nodeCount();
        double[] dist = new double[n];
        boolean[] settled = new boolean[n];
        double totalInv = 0.0;

        record NodeDist(int node, double d) {}

        for (int i = 0; i < hubs.length - 1; i++) {
            int src = hubs[i];
            Arrays.fill(dist, Double.POSITIVE_INFINITY);
            Arrays.fill(settled, false);
            PriorityQueue<NodeDist> pq = new PriorityQueue<>(Comparator.comparingDouble(NodeDist::d));
            dist[src] = 0.0;
            pq.add(new NodeDist(src, 0.0));

            while (!pq.isEmpty()) {
                NodeDist cur = pq.poll();
                int u = cur.node();
                if (settled[u]) continue;
                settled[u] = true;
                int[] edges = cg.adjEdgeIdx()[u];
                int[] nbrs = cg.adjNeighborIdx()[u];
                for (int k = 0; k < edges.length; k++) {
                    int eIdx = edges[k];
                    long eid = cg.edgeIds()[eIdx];
                    if (!disabledEdges.isEmpty() && disabledEdges.contains(eid)) continue;
                    double mult = edgeMultipliers.isEmpty() ? 1.0 : edgeMultipliers.getOrDefault(eid, 1.0);
                    if (!Double.isFinite(mult) || mult <= 0) continue;
                    double nd = dist[u] + cg.edgeLenM()[eIdx] * mult;
                    int v = nbrs[k];
                    if (nd < dist[v]) {
                        dist[v] = nd;
                        pq.add(new NodeDist(v, nd));
                    }
                }
            }

            for (int j = i + 1; j < hubs.length; j++) {
                double d = dist[hubs[j]];
                if (Double.isFinite(d) && d > 0) {
                    totalInv += 1.0 / d;
                }
            }
        }
        return totalInv;
    }

    // ------------------------------------------------------------------ 应急可达两阶段排程

    private List<ScheduledTask> scheduleRepairs(NetworkCache net,
                                                Map<Long, Integer> postDsMap,
                                                int crews, int startDay, int horizonDay,
                                                String priority) {
        record PendingAsset(AssetInfo asset, int dsIndex, int emergencyDays, int durationDay,
                            int affectedOdCount, double impactDropPct) {}

        List<PendingAsset> pending = new ArrayList<>();
        for (AssetInfo asset : net.assets()) {
            int ds = postDsMap.getOrDefault(asset.assetId(), 0);
            if (ds <= 0) continue;
            DsSpec spec = DS_SPECS[ds];
            Map<String, Object> crit = net.criticalByAssetId().get(asset.assetId());
            int affOd = crit == null ? 0 : toInt(crit.get("affectedOdCount"), 0);
            double fDrop = crit == null ? 0 : toDouble(crit.get("fDropPct"), 0);
            pending.add(new PendingAsset(asset, ds, spec.emergencyDays(asset.assetType()),
                    spec.durationDays(asset.assetType()), affOd, fDrop));
        }
        if (pending.isEmpty()) return List.of();

        Comparator<PendingAsset> comparator = switch (priority) {
            case "duration_asc" -> Comparator
                    .comparingInt(PendingAsset::durationDay)
                    .thenComparing(Comparator.comparingDouble(PendingAsset::impactDropPct).reversed())
                    .thenComparingLong(p -> p.asset().assetId());
            case "severity_desc" -> Comparator
                    .comparingInt(PendingAsset::dsIndex).reversed()
                    .thenComparing(Comparator.comparingDouble(PendingAsset::impactDropPct).reversed())
                    .thenComparingInt(PendingAsset::durationDay).reversed()
                    .thenComparingLong(p -> p.asset().assetId());
            default -> Comparator // criticality_first
                    .comparingDouble(PendingAsset::impactDropPct).reversed()
                    .thenComparing(Comparator.comparingInt(PendingAsset::dsIndex).reversed())
                    .thenComparingLong(p -> p.asset().assetId());
        };

        // 实时跟踪每个资产在排程推进中的阶段状态（初始为 postDsMap）
        Map<Long, Integer> simDsMap = new LinkedHashMap<>(postDsMap);

        // 先测算 t = startDay 初始状态下，从应急点 BFS 可直接到达哪些受损资产
        Set<Long> initiallyReachable = computeEmergencyReachableAssets(net, simDsMap, pending.stream().map(PendingAsset::asset).toList());

        PriorityQueue<Integer> idleCrews = new PriorityQueue<>();
        for (int c = 1; c <= crews; c++) idleCrews.add(c);

        class ActiveJob {
            final PendingAsset item;
            final int rank;
            final int crewId;
            final int sDay;
            final Integer eOpenDay;
            final int fDay;
            final boolean unlockedAfterEmergency;
            boolean passedEmergency;

            ActiveJob(PendingAsset item, int rank, int crewId, int sDay, Integer eOpenDay,
                      int fDay, boolean unlockedAfterEmergency) {
                this.item = item;
                this.rank = rank;
                this.crewId = crewId;
                this.sDay = sDay;
                this.eOpenDay = eOpenDay;
                this.fDay = fDay;
                this.unlockedAfterEmergency = unlockedAfterEmergency;
                this.passedEmergency = eOpenDay == null;
            }
        }

        List<PendingAsset> remaining = new ArrayList<>(pending);
        List<ActiveJob> activeJobs = new ArrayList<>();
        List<ScheduledTask> scheduled = new ArrayList<>(pending.size());
        int currentDay = startDay;
        int nextRank = 1;
        boolean emergencyWaveOccurred = false;

        while (!remaining.isEmpty() || !activeJobs.isEmpty()) {
            // 1. 当前时刻若还有未开工设施与空闲施工队：从应急救援点做 BFS 扫描可达设施
            if (!remaining.isEmpty() && !idleCrews.isEmpty()) {
                Set<Long> reachableNow = computeEmergencyReachableAssets(net, simDsMap,
                        remaining.stream().map(PendingAsset::asset).toList());
                List<PendingAsset> candidates = remaining.stream()
                        .filter(p -> reachableNow.contains(p.asset().assetId()))
                        .sorted(comparator)
                        .toList();

                // 若当前无任何在修施工队（孤岛拓扑兜底，避免永久死锁）
                if (candidates.isEmpty() && activeJobs.isEmpty()) {
                    candidates = remaining.stream().sorted(comparator).toList();
                }

                for (PendingAsset pick : candidates) {
                    if (idleCrews.isEmpty()) break;
                    int crewId = idleCrews.poll();
                    remaining.remove(pick);
                    Integer eDay = pick.emergencyDays() > 0 ? currentDay + pick.emergencyDays() : null;
                    int fDay = currentDay + pick.durationDay();
                    boolean unlocked = emergencyWaveOccurred && !initiallyReachable.contains(pick.asset().assetId());
                    ActiveJob job = new ActiveJob(pick, nextRank++, crewId, currentDay, eDay, fDay, unlocked);
                    activeJobs.add(job);
                    scheduled.add(new ScheduledTask(
                            job.rank, pick.asset(), pick.dsIndex(), crewId, currentDay, eDay, fDay,
                            pick.emergencyDays(), pick.durationDay(), unlocked,
                            pick.affectedOdCount(), pick.impactDropPct(),
                            fDay <= horizonDay ? "completed" : currentDay <= horizonDay ? "in_progress" : "waiting"
                    ));
                }
            }

            if (activeJobs.isEmpty()) break;

            // 2. 推进至最近一个抢通日或完工日事件
            int nextDay = Integer.MAX_VALUE;
            for (ActiveJob job : activeJobs) {
                if (!job.passedEmergency && job.eOpenDay != null) {
                    nextDay = Math.min(nextDay, job.eOpenDay);
                }
                nextDay = Math.min(nextDay, job.fDay);
            }
            if (nextDay == Integer.MAX_VALUE) break;
            currentDay = nextDay;

            // 3. 结算到达事件点的设施状态（抢通红→黄打开通道 / 完工黄→绿释放施工队）
            Iterator<ActiveJob> it = activeJobs.iterator();
            while (it.hasNext()) {
                ActiveJob job = it.next();
                long aid = job.item.asset().assetId();
                if (!job.passedEmergency && job.eOpenDay != null && job.eOpenDay <= currentDay) {
                    job.passedEmergency = true;
                    // 红灯阻断转为黄灯限行开放，立刻可解锁后方孤立桥隧
                    simDsMap.put(aid, 2);
                    emergencyWaveOccurred = true;
                }
                if (job.fDay <= currentDay) {
                    simDsMap.put(aid, 0);
                    idleCrews.add(job.crewId);
                    it.remove();
                }
            }
        }

        scheduled.sort(Comparator.comparingInt(ScheduledTask::rank));
        return scheduled;
    }

    private Set<Long> computeEmergencyReachableAssets(NetworkCache net,
                                                        Map<Long, Integer> simDsMap,
                                                        List<AssetInfo> targets) {
        if (net.emergencyStations().isEmpty() || net.compact().nodeCount() == 0) {
            Set<Long> all = new HashSet<>();
            for (AssetInfo a : targets) all.add(a.assetId());
            return all;
        }
        Set<Long> blockedEdges = new HashSet<>();
        for (BoundEdge edge : net.boundEdgeById().values()) {
            int worstDs = 0;
            for (Long aid : edge.boundAssetIds()) {
                worstDs = Math.max(worstDs, simDsMap.getOrDefault(aid, 0));
            }
            if (DS_SPECS[worstDs].blocked()) {
                blockedEdges.add(edge.roadEdgeId());
            }
        }

        CompactGraph cg = net.compact();
        boolean[] visited = new boolean[cg.nodeCount()];
        int[] queue = new int[cg.nodeCount()];
        int head = 0, tail = 0;

        for (EmergencyStation s : net.emergencyStations()) {
            Integer idx = cg.nodeToIdx().get(s.nodeId());
            if (idx != null && !visited[idx]) {
                visited[idx] = true;
                queue[tail++] = idx;
            }
        }
        while (head < tail) {
            int u = queue[head++];
            int[] edges = cg.adjEdgeIdx()[u];
            int[] nbrs = cg.adjNeighborIdx()[u];
            for (int k = 0; k < edges.length; k++) {
                if (blockedEdges.contains(cg.edgeIds()[edges[k]])) continue;
                int v = nbrs[k];
                if (!visited[v]) {
                    visited[v] = true;
                    queue[tail++] = v;
                }
            }
        }

        Set<Long> reachableAssetIds = new HashSet<>();
        for (AssetInfo asset : targets) {
            for (Long nodeId : asset.accessNodeIds()) {
                Integer idx = cg.nodeToIdx().get(nodeId);
                if (idx != null && visited[idx]) {
                    reachableAssetIds.add(asset.assetId());
                    break;
                }
            }
        }
        return reachableAssetIds;
    }

    private static List<Map<String, Object>> buildSingleAssetCurve(ScheduledTask task, int horizonDay) {
        int ds = task.dsIndex();
        double initVal = ds >= 3 ? 0.0 : ds == 2 ? 0.80 : 0.95;
        List<Map<String, Object>> curve = new ArrayList<>();
        curve.add(Map.of("day", 0, "value", round2(initVal), "stage", "灾后初始"));
        if (task.startDay() > 0) {
            curve.add(Map.of("day", task.startDay(), "value", round2(initVal), "stage", "进场开工"));
        }
        if (task.emergencyOpenDay() != null) {
            curve.add(Map.of("day", task.emergencyOpenDay(), "value", 0.80, "stage", "应急抢通"));
        }
        curve.add(Map.of("day", task.finishDay(), "value", 1.00, "stage", "永久完工"));
        if (task.finishDay() < horizonDay) {
            curve.add(Map.of("day", horizonDay, "value", 1.00, "stage", "窗口终点"));
        }
        return curve;
    }

    private static double integrateMetric(List<Map<String, Object>> timeline, String key, int horizonDay) {
        if (timeline.size() < 2 || horizonDay <= 0) {
            return timeline.isEmpty() ? 1.0 : toDouble(timeline.get(0).get(key), 1.0);
        }
        double area = 0;
        for (int i = 0; i < timeline.size() - 1; i++) {
            int tA = toInt(timeline.get(i).get("day"), 0);
            int tB = toInt(timeline.get(i + 1).get("day"), horizonDay);
            if (tA >= horizonDay) break;
            int clampedEnd = Math.min(tB, horizonDay);
            int dt = Math.max(0, clampedEnd - tA);
            area += toDouble(timeline.get(i).get(key), 0) * dt;
        }
        return area / horizonDay;
    }

    private static Integer findFirstThresholdDay(List<Map<String, Object>> timeline, double threshold) {
        for (Map<String, Object> point : timeline) {
            if (toDouble(point.get("f"), 0) >= threshold - 1e-6) {
                return toInt(point.get("day"), 0);
            }
        }
        return null;
    }

    private static String classifyResilienceLevel(double score) {
        if (score >= 85.0) return "高韧性";
        if (score >= 70.0) return "中高韧性";
        if (score >= 55.0) return "中等韧性";
        return "低韧性";
    }

    // ------------------------------------------------------------------ 批量边几何查询（用于地图多视角高亮）

    private Map<String, List<List<Double>>> loadEdgeGeometries(Set<Long> edgeIds, NetworkCache net) {
        Map<String, List<List<Double>>> geometries = new LinkedHashMap<>();
        List<Long> missing = new ArrayList<>();

        for (Long edgeId : edgeIds) {
            if (edgeId == null || edgeId <= 0) continue;
            BoundEdge bound = net.boundEdgeById().get(edgeId);
            if (bound != null && bound.points().size() >= 2) {
                geometries.put(String.valueOf(edgeId), bound.points());
            } else {
                missing.add(edgeId);
            }
        }

        if (!missing.isEmpty()) {
            try {
                String placeholders = String.join(",", Collections.nCopies(missing.size(), "?"));
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT id edgeId, ST_AsGeoJSON(geom) geojson FROM road_edge WHERE id IN (" + placeholders + ")",
                        missing.toArray()
                );
                for (Map<String, Object> row : rows) {
                    long eid = toLong(row.get("edgeId"), 0L);
                    List<List<Double>> pts = parseGeoJsonPoints(text(row.get("geojson"), null));
                    if (eid > 0 && pts.size() >= 2) {
                        geometries.put(String.valueOf(eid), pts);
                    }
                }
            } catch (RuntimeException ignored) {
                // 单测无 geometry 表时回退到节点连线兜底
            }

            // 仍缺失时用节点坐标起终点连线兜底，确保所有边在单测或离线态均可绘制
            for (Long eid : missing) {
                String key = String.valueOf(eid);
                if (geometries.containsKey(key)) continue;
                List<Long> pair = net.allEdgeNodesByEdgeId().get(eid);
                if (pair != null && pair.size() == 2) {
                    RoadGraphService.Node fn = net.graph().nodes().get(pair.get(0));
                    RoadGraphService.Node tn = net.graph().nodes().get(pair.get(1));
                    if (fn != null && tn != null) {
                        geometries.put(key, List.of(
                                List.of(fn.latitude(), fn.longitude()),
                                List.of(tn.latitude(), tn.longitude())
                        ));
                    }
                }
            }
        }
        return geometries;
    }

    // ------------------------------------------------------------------ 真实区县汇总（反哺首页雷达与着色）

    private List<Map<String, Object>> computeRegionMetrics(NetworkCache net,
                                                           Map<Long, Integer> postDsMap,
                                                           Map<Long, ScheduledTask> taskByAssetId,
                                                           Snapshot postSnapshot,
                                                           Snapshot horizonSnapshot,
                                                           double cityResilienceScore,
                                                           int horizonDay) {
        List<Map<String, Object>> regionRows;
        try {
            regionRows = jdbc.queryForList("SELECT region_code regionCode, region_name regionName FROM region ORDER BY region_code");
        } catch (RuntimeException ignored) {
            regionRows = List.of();
        }

        Map<String, List<AssetInfo>> assetsByRegion = new LinkedHashMap<>();
        for (AssetInfo asset : net.assets()) {
            assetsByRegion.computeIfAbsent(asset.regionCode(), k -> new ArrayList<>()).add(asset);
        }

        Map<String, List<OdRuntime>> odByRegion = new LinkedHashMap<>();
        for (OdRuntime rt : postSnapshot.odRuntimes()) {
            if (!rt.spec().originRegionCode().isBlank()) {
                odByRegion.computeIfAbsent(rt.spec().originRegionCode(), k -> new ArrayList<>()).add(rt);
            }
            if (!rt.spec().destRegionCode().isBlank() && !rt.spec().destRegionCode().equals(rt.spec().originRegionCode())) {
                odByRegion.computeIfAbsent(rt.spec().destRegionCode(), k -> new ArrayList<>()).add(rt);
            }
        }

        double globalConnectivity = round1(postSnapshot.accessibilityRate() * 100.0);
        double globalRecovery = round1(horizonSnapshot.f() * 100.0);

        List<Map<String, Object>> metrics = new ArrayList<>();
        for (Map<String, Object> region : regionRows) {
            String code = text(region.get("regionCode"), null);
            if (code == null) continue;
            String name = text(region.get("regionName"), code);

            List<AssetInfo> localAssets = assetsByRegion.getOrDefault(code, List.of());
            List<OdRuntime> localOds = odByRegion.getOrDefault(code, List.of());

            double resilienceIndex;
            double connectivityScore;
            double recoveryCapacity;

            if (!localAssets.isEmpty()) {
                double dynamicEtaAvg = 0;
                double horizonEtaAvg = 0;
                for (AssetInfo a : localAssets) {
                    int ds = postDsMap.getOrDefault(a.assetId(), 0);
                    double eta0 = DS_SPECS[ds].eta();
                    ScheduledTask task = taskByAssetId.get(a.assetId());
                    if (ds == 0 || task == null) {
                        dynamicEtaAvg += 1.0;
                        horizonEtaAvg += 1.0;
                    } else if (task.emergencyOpenDay() != null && ds >= 3) {
                        int eDay = Math.min(task.emergencyOpenDay(), horizonDay);
                        int fDay = Math.min(task.finishDay(), horizonDay);
                        double area = eta0 * eDay + 0.80 * Math.max(0, fDay - eDay) + 1.0 * Math.max(0, horizonDay - fDay);
                        dynamicEtaAvg += area / horizonDay;
                        horizonEtaAvg += task.finishDay() <= horizonDay ? 1.0
                                : task.emergencyOpenDay() <= horizonDay ? 0.80 : eta0;
                    } else {
                        int activeEnd = Math.min(task.finishDay(), horizonDay);
                        double area = eta0 * activeEnd + 1.0 * Math.max(0, horizonDay - activeEnd);
                        dynamicEtaAvg += area / horizonDay;
                        horizonEtaAvg += (task.finishDay() <= horizonDay ? 1.0 : eta0);
                    }
                }
                dynamicEtaAvg /= localAssets.size();
                horizonEtaAvg /= localAssets.size();

                double odReach = localOds.isEmpty() ? postSnapshot.accessibilityRate() : computeOdReach(localOds);
                double odEff = localOds.isEmpty() ? postSnapshot.efficiency() : computeOdEff(localOds);

                resilienceIndex = round1(clamp100((0.45 * dynamicEtaAvg + 0.30 * odReach + 0.25 * (cityResilienceScore / 100.0)) * 100.0));
                connectivityScore = round1(clamp100((0.60 * odReach + 0.40 * odEff) * 100.0));
                recoveryCapacity = round1(clamp100((0.55 * horizonEtaAvg + 0.45 * horizonSnapshot.f()) * 100.0));
            } else if (!localOds.isEmpty()) {
                double odReach = computeOdReach(localOds);
                double odEff = computeOdEff(localOds);
                resilienceIndex = round1(clamp100(0.55 * cityResilienceScore + 0.45 * odReach * 100.0));
                connectivityScore = round1(clamp100((0.65 * odReach + 0.35 * odEff) * 100.0));
                recoveryCapacity = round1(clamp100(0.5 * globalRecovery + 0.5 * odReach * 100.0));
            } else {
                double base = Math.max(cityResilienceScore, 78.0);
                resilienceIndex = round1(clamp100(0.6 * base + 0.4 * globalRecovery));
                connectivityScore = round1(clamp100(0.5 * globalConnectivity + 0.5 * 96.0));
                recoveryCapacity = round1(clamp100(0.5 * globalRecovery + 0.5 * 94.0));
            }

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("regionCode", code);
            m.put("regionName", name);
            m.put("resilienceIndex", resilienceIndex);
            m.put("connectivityScore", connectivityScore);
            m.put("recoveryCapacity", recoveryCapacity);
            metrics.add(m);
        }

        Map<String, Object> cityRow = new LinkedHashMap<>();
        cityRow.put("regionCode", "CHONGQING");
        cityRow.put("regionName", "重庆市总体");
        cityRow.put("resilienceIndex", round1(cityResilienceScore));
        cityRow.put("connectivityScore", globalConnectivity);
        cityRow.put("recoveryCapacity", globalRecovery);
        metrics.add(cityRow);
        return metrics;
    }

    private static double computeOdReach(List<OdRuntime> ods) {
        double tot = 0, ok = 0;
        for (OdRuntime rt : ods) {
            tot += rt.spec().demandVehH();
            if (rt.reachable()) ok += rt.spec().demandVehH();
        }
        return tot > 0 ? ok / tot : 1.0;
    }

    private static double computeOdEff(List<OdRuntime> ods) {
        double tot = 0, wSum = 0;
        for (OdRuntime rt : ods) {
            if (rt.reachable()) {
                tot += rt.spec().demandVehH();
                wSum += rt.spec().demandVehH() * rt.efficiency();
            }
        }
        return tot > 0 ? wSum / tot : 0.0;
    }

    // ------------------------------------------------------------------ 情景读取与工具方法

    private static Map<String, Object> baselineSummaryMap(NetworkCache net) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("odCount", net.odCorridors().size());
        map.put("assetCount", net.assets().size());
        map.put("hubCount", net.hubNodeIndices().length);
        map.put("emergencyStationCount", net.emergencyStations().size());
        map.put("n0", 1.0);
        map.put("d0", 1.0);
        map.put("t0", 1.0);
        map.put("f0", 1.0);
        return map;
    }

    private static List<Map<String, Object>> emergencyStationMaps(NetworkCache net) {
        List<Map<String, Object>> out = new ArrayList<>(net.emergencyStations().size());
        for (EmergencyStation s : net.emergencyStations()) {
            out.add(Map.of(
                    "stationId", s.stationId(),
                    "label", s.label(),
                    "nodeId", s.nodeId(),
                    "longitude", s.longitude(),
                    "latitude", s.latitude()
            ));
        }
        return out;
    }

    private Map<String, Object> buildDemoView(DemoPreset preset, NetworkCache net) {
        Map<Long, Integer> dsMap = mapPresetToInServiceAssets(preset, net);
        List<Map<String, Object>> assets = buildScenarioAssetList(dsMap, net);
        int damaged = (int) assets.stream().filter(a -> toInt(a.get("dsIndex"), 0) > 0).count();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("scenarioId", preset.scenarioId());
        row.put("name", preset.name());
        row.put("description", preset.description());
        row.put("damagedCount", damaged);
        row.put("assets", assets);
        return row;
    }

    private static DemoPreset findPreset(String id) {
        for (DemoPreset p : DEMO_PRESETS) {
            if (p.scenarioId().equals(id)) return p;
        }
        return DEMO_PRESETS.get(0);
    }

    private Map<Long, Integer> mapPresetToInServiceAssets(DemoPreset preset, NetworkCache net) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        for (AssetInfo asset : net.assets()) {
            Integer ds = preset.dsByAssetId().get(asset.assetId());
            out.put(asset.assetId(), ds == null ? 0 : ds);
        }
        return out;
    }

    private Map<Long, Integer> loadDisasterTaskDamageMap(long taskId) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT target_key targetKey, status_code statusCode, score
                    FROM analysis_result
                    WHERE task_id = ? AND result_scope = 'ASSET' AND target_type = 'DISASTER_DAMAGE'
                    ORDER BY id
                    """, taskId);
            for (Map<String, Object> row : rows) {
                long assetId = toLong(row.get("targetKey"), 0L);
                if (assetId <= 0) continue;
                String code = text(row.get("statusCode"), "PENDING_DATA");
                out.put(assetId, parseDsIndex(code, toDouble(row.get("score"), -1)));
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    private String resolveDisasterTaskName(long taskId) {
        try {
            List<String> names = jdbc.queryForList("SELECT task_name FROM analysis_task WHERE id = ?", String.class, taskId);
            if (!names.isEmpty() && names.get(0) != null && !names.get(0).isBlank()) {
                return "灾害任务：" + names.get(0);
            }
        } catch (RuntimeException ignored) {
        }
        return "灾害任务 #" + taskId;
    }

    private List<Map<String, Object>> buildScenarioAssetList(Map<Long, Integer> dsMap, NetworkCache net) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (AssetInfo asset : net.assets()) {
            int ds = Math.max(0, Math.min(4, dsMap.getOrDefault(asset.assetId(), 0)));
            Map<String, Object> item = assetBaseMap(asset);
            item.put("dsIndex", ds);
            item.put("damageState", "DS" + ds);
            list.add(item);
        }
        list.sort(Comparator.comparingInt((Map<String, Object> m) -> toInt(m.get("dsIndex"), 0)).reversed()
                .thenComparingLong(m -> toLong(m.get("assetId"), 0)));
        return list;
    }

    private static Map<String, Object> assetBaseMap(AssetInfo asset) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("assetId", asset.assetId());
        item.put("assetCode", asset.assetCode());
        item.put("assetName", asset.assetName());
        item.put("assetType", asset.assetType());
        item.put("regionCode", asset.regionCode());
        item.put("longitude", asset.longitude());
        item.put("latitude", asset.latitude());
        return item;
    }

    private static List<List<Double>> parseGeoJsonPoints(String geojson) {
        if (geojson == null || geojson.isBlank()) return List.of();
        try {
            JsonNode root = JSON.readTree(geojson);
            String type = root.path("type").asText("");
            JsonNode coords = root.path("coordinates");
            if (!coords.isArray()) return List.of();
            List<List<Double>> pts = new ArrayList<>();
            if ("LineString".equalsIgnoreCase(type)) {
                collectLinePoints(coords, pts);
            } else if ("MultiLineString".equalsIgnoreCase(type) && !coords.isEmpty()) {
                for (JsonNode line : coords) {
                    collectLinePoints(line, pts);
                }
            }
            return pts;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static void collectLinePoints(JsonNode lineNode, List<List<Double>> out) {
        if (!lineNode.isArray()) return;
        for (JsonNode p : lineNode) {
            if (p.isArray() && p.size() >= 2) {
                double lon = p.get(0).asDouble();
                double lat = p.get(1).asDouble();
                out.add(List.of(lat, lon));
            }
        }
    }

    private static int parseDsIndex(String code, double scoreFallback) {
        if (code != null) {
            switch (code.trim().toUpperCase(Locale.ROOT)) {
                case "DS1" -> { return 1; }
                case "DS2" -> { return 2; }
                case "DS3" -> { return 3; }
                case "DS4" -> { return 4; }
                case "DS0", "PENDING_DATA" -> { return 0; }
                default -> { }
            }
        }
        if (scoreFallback >= 0) {
            if (scoreFallback < 20) return 0;
            if (scoreFallback < 40) return 1;
            if (scoreFallback < 60) return 2;
            if (scoreFallback < 80) return 3;
            return 4;
        }
        return 0;
    }

    private static String normalizePriority(String raw) {
        return switch (raw) {
            case "duration_asc", "severity_desc", "criticality_first" -> raw;
            default -> "criticality_first";
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> source) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : source.entrySet()) {
            if (e.getKey() != null) out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    private static String text(Object v, String fallback) {
        if (v == null) return fallback;
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? fallback : s;
    }

    private static int toInt(Object v, int fallback) {
        if (v instanceof Number n) return n.intValue();
        try { return v == null ? fallback : (int) Math.round(Double.parseDouble(String.valueOf(v))); }
        catch (Exception e) { return fallback; }
    }

    private static long toLong(Object v, long fallback) {
        if (v instanceof Number n) return n.longValue();
        try { return v == null ? fallback : Long.parseLong(String.valueOf(v)); }
        catch (Exception e) { return fallback; }
    }

    private static double toDouble(Object v, double fallback) {
        if (v instanceof Number n) return n.doubleValue();
        try { return v == null ? fallback : Double.parseDouble(String.valueOf(v)); }
        catch (Exception e) { return fallback; }
    }

    private static double clamp100(double v) { return Math.max(0.0, Math.min(100.0, v)); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
}
