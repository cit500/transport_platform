package com.plantplatform.service;

import com.plantplatform.config.HeavyBaselineProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 首页业务数据发布：灾害/韧性读取最新落库结果，重车按服务端基准重车实时规则计算。 */
@Service
public class DashboardDataService {
    private final JdbcTemplate jdbc;
    private final HeavyRuleEvaluator evaluator;
    private final HeavyBaselineProperties baseline;

    public DashboardDataService(JdbcTemplate jdbc) {
        this(jdbc, new HeavyRuleEvaluator(), new HeavyBaselineProperties());
    }

    @Autowired
    public DashboardDataService(@Qualifier("platformJdbcTemplate") JdbcTemplate jdbc,
                                HeavyRuleEvaluator evaluator,
                                HeavyBaselineProperties baseline) {
        this.jdbc = jdbc;
        this.evaluator = evaluator;
        this.baseline = baseline;
    }

    public Map<String,Object> bootstrap(){
        Map<String,Object> response=new LinkedHashMap<>();
        List<Map<String,Object>> heavy=heavyResults();
        List<Map<String,Object>> damage=damageResults();
        response.put("overview",overview());
        response.put("defaultVehicle",latestHeavyVehicle());
        response.put("passSummary",passSummary(heavy));
        response.put("heavyResults",heavy);
        response.put("regions",regions());
        response.put("resilienceOverall",resilienceOverall());
        response.put("damageDistribution",damageDistribution(damage));
        response.put("damageResults",damage);
        response.put("hazardNotices",hazardNotices());
        String weightText = baseline.getGrossWeightTon() == Math.rint(baseline.getGrossWeightTon())
                ? String.valueOf((long) baseline.getGrossWeightTon())
                : String.valueOf(baseline.getGrossWeightTon());
        response.put("assistantQuestions",List.of(
            Map.of("questionCode","platform","answerText","平台统一管理路网、桥隧，以及重车通行、灾害影响和区域韧性分析结果。"),
            Map.of("questionCode","map","answerText","地图可切换韧性指数、路网连通度和灾害恢复能力，颜色由红到黄再到绿表示数值由低到高。"),
            Map.of("questionCode","heavy","answerText",String.format("左侧按平台预设基准重车（%st/%d轴），依据各在役桥隧的限载与净空参数实时判定可通行/条件通行/禁止通行/待核查。", weightText, baseline.getAxleCount()))
        ));
        return response;
    }

    public Map<String,Object> latestHeavyVehicle(){
        return baseline.toMap();
    }

    public Map<String,Object> overview(){
        return jdbc.queryForMap("""
            SELECT (SELECT COUNT(*) FROM region) regionCount,
                   (SELECT COUNT(*) FROM road_edge) roadCount,
                   (SELECT ROUND(COALESCE(SUM(length_m),0)/1000,2) FROM road_edge) roadLengthKm,
                   (SELECT COUNT(*) FROM transport_asset WHERE asset_type='BRIDGE' AND service_status<>'CLOSED') bridgeCount,
                   (SELECT COUNT(*) FROM transport_asset WHERE asset_type='TUNNEL' AND service_status<>'CLOSED') tunnelCount
            """);
    }

    public List<Map<String,Object>> heavyResults(){
        Map<String, Object> vehicle = baseline.toMap();
        String now = Instant.now().toString();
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
        for (Map<String,Object> asset : assets) {
            HeavyRuleEvaluator.RuleOutcome outcome = evaluator.evaluate(asset, vehicle);
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("assetId", asset.get("assetId"));
            row.put("assetName", asset.get("assetName"));
            row.put("assetType", asset.get("assetType"));
            row.put("passabilityStatus", outcome.status());
            row.put("restrictionReason", outcome.reason());
            row.put("recommendedAction", outcome.action());
            row.put("score", outcome.score());
            row.put("method", HeavyRuleEvaluator.METHOD);
            row.put("evaluatedAt", now);
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String,Object>> passSummary(List<Map<String,Object>> heavy){
        Map<String,int[]> counts=new LinkedHashMap<>();
        for(Map<String,Object> row:heavy){
            int[] values=counts.computeIfAbsent(String.valueOf(row.get("assetType")),key->new int[6]);
            values[0]++;
            String status=(String)row.get("passabilityStatus");
            if(status==null || "PENDING_DATA".equals(status)){
                values[5]++;
                continue;
            }
            values[1]++;
            switch(status){case "PASS" -> values[2]++;case "CONDITIONAL" -> values[3]++;case "BLOCKED" -> values[4]++;default -> {}}
        }
        List<Map<String,Object>> summary=new ArrayList<>();
        for(Map.Entry<String,int[]> entry:counts.entrySet()){
            int[] c=entry.getValue();Map<String,Object> row=new LinkedHashMap<>();
            row.put("assetType",entry.getKey());row.put("totalCount",c[0]);row.put("assessedCount",c[1]);
            row.put("passCount",c[2]);row.put("conditionalCount",c[3]);row.put("blockedCount",c[4]);row.put("pendingCount",c[5]);
            row.put("strictPassRate",c[1]==0?null:BigDecimal.valueOf(100L*c[2]).divide(BigDecimal.valueOf(c[1]),1,java.math.RoundingMode.HALF_UP));
            summary.add(row);
        }
        return summary;
    }

    private List<Map<String,Object>> damageDistribution(List<Map<String,Object>> damage){
        List<Map<String,Object>> distribution=new ArrayList<>();
        for(int i=0;i<5;i++){
            String level="DS"+i;
            long count=damage.stream().filter(row->level.equals(row.get("damageLevel"))).count();
            distribution.add(Map.of("name",level,"value",count));
        }
        return distribution;
    }

    public List<Map<String,Object>> damageResults(){
        return jdbc.queryForList("""
            WITH ranked AS (
              SELECT ar.target_key,ar.score,t.id task_id,COALESCE(t.completed_at,t.created_at) evaluated_at,
                     ROW_NUMBER() OVER (PARTITION BY ar.target_key
                       ORDER BY COALESCE(t.completed_at,t.created_at) DESC,t.id DESC,ar.id DESC) rn
              FROM analysis_result ar JOIN analysis_task t ON t.id=ar.task_id
              WHERE ar.result_scope='ASSET' AND ar.target_type='DISASTER_DAMAGE'
                AND t.task_type='DISASTER' AND t.status='SUCCESS'
            )
            SELECT a.id assetId,a.asset_name assetName,a.asset_type assetType,
                   ar.score damageProbability,
                   CASE WHEN ar.score IS NULL THEN NULL WHEN ar.score<20 THEN 'DS0'
                        WHEN ar.score<40 THEN 'DS1' WHEN ar.score<60 THEN 'DS2'
                        WHEN ar.score<80 THEN 'DS3' ELSE 'DS4' END damageLevel,
                   ar.task_id taskId,ar.evaluated_at evaluatedAt
            FROM transport_asset a
            LEFT JOIN ranked ar ON ar.rn=1 AND ar.target_key=CAST(a.id AS CHAR) COLLATE utf8mb4_unicode_ci
            WHERE a.service_status<>'CLOSED'
            ORDER BY a.asset_type,a.asset_code
            """);
    }

    public List<Map<String,Object>> regions(){
        return jdbc.queryForList("""
            WITH ranked AS (
              SELECT ar.target_key,ar.score,ar.result_json,
                     ROW_NUMBER() OVER (PARTITION BY ar.target_key
                       ORDER BY COALESCE(t.completed_at,t.created_at) DESC,t.id DESC,ar.id DESC) rn
              FROM analysis_result ar JOIN analysis_task t ON t.id=ar.task_id
              WHERE ar.result_scope='REGION' AND ar.target_type='RESILIENCE'
                AND ar.target_key<>'CHONGQING' AND t.task_type='RESILIENCE' AND t.status='SUCCESS'
            )
            SELECT r.region_code regionCode,r.region_name regionName,
                   rr.score resilienceIndex,
                   CAST(JSON_UNQUOTE(JSON_EXTRACT(rr.result_json,'$.connectivityScore')) AS DECIMAL(10,1)) connectivityScore,
                   CAST(JSON_UNQUOTE(JSON_EXTRACT(rr.result_json,'$.recoveryCapacity')) AS DECIMAL(10,1)) recoveryCapacity
            FROM region r
            LEFT JOIN ranked rr ON rr.rn=1 AND rr.target_key COLLATE utf8mb4_unicode_ci=r.region_code
            ORDER BY r.region_code
            """);
    }

    public Map<String,Object> resilienceOverall(){
        List<Map<String,Object>> rows=jdbc.queryForList("""
            SELECT 'CHONGQING' regionCode,'重庆市总体' regionName,ar.score resilienceIndex,
                   CAST(JSON_UNQUOTE(JSON_EXTRACT(ar.result_json,'$.connectivityScore')) AS DECIMAL(10,1)) connectivityScore,
                   CAST(JSON_UNQUOTE(JSON_EXTRACT(ar.result_json,'$.recoveryCapacity')) AS DECIMAL(10,1)) recoveryCapacity
            FROM analysis_result ar JOIN analysis_task t ON t.id=ar.task_id
            WHERE ar.result_scope='REGION' AND ar.target_type='RESILIENCE' AND ar.target_key='CHONGQING' AND t.status='SUCCESS'
            ORDER BY COALESCE(t.completed_at,t.created_at) DESC,t.id DESC LIMIT 1
            """);
        if(!rows.isEmpty())return new LinkedHashMap<>(rows.get(0));
        List<Map<String,Object>> regions=regions();
        Map<String,Object> fallback=new LinkedHashMap<>();fallback.put("regionCode","CHONGQING");fallback.put("regionName","重庆市总体");
        fallback.put("resilienceIndex",average(regions,"resilienceIndex"));fallback.put("connectivityScore",average(regions,"connectivityScore"));fallback.put("recoveryCapacity",average(regions,"recoveryCapacity"));return fallback;
    }

    public List<Map<String,Object>> hazardNotices(){
        List<Map<String,Object>> source=jdbc.queryForList("""
            SELECT id,COALESCE(JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.eventType')),
                               JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.hazardType'))) eventType,
                   JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.occurredAt')) occurredAt,
                   JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.regionName')) regionName,
                   JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.magnitude')) magnitude,
                   JSON_UNQUOTE(JSON_EXTRACT(input_json,'$.probability')) probability
            FROM analysis_task WHERE task_type='DISASTER' AND status='SUCCESS'
              AND COALESCE(JSON_EXTRACT(input_json,'$.eventType'),JSON_EXTRACT(input_json,'$.hazardType')) IS NOT NULL
            ORDER BY COALESCE(completed_at,created_at) DESC,id DESC LIMIT 5
            """);
        List<Map<String,Object>> notices=new ArrayList<>();
        for(Map<String,Object> row:source){
            String type=String.valueOf(row.get("eventType"));String occurred=String.valueOf(row.get("occurredAt"));
            String detail="EARTHQUAKE".equals(type)?row.get("magnitude")+" 级地震":"泥石流发生概率 "+row.get("probability")+"%";
            Map<String,Object> notice=new LinkedHashMap<>();notice.put("id",row.get("id"));notice.put("regionName",row.get("regionName"));notice.put("eventType",type);notice.put("occurredAt",occurred);notice.put("content",occurred+" · "+detail);notices.add(notice);
        }
        return notices;
    }

    private static BigDecimal average(List<Map<String,Object>> rows,String key){
        BigDecimal total=BigDecimal.ZERO;int count=0;
        for(Map<String,Object> row:rows){Object value=row.get(key);if(value instanceof Number number){total=total.add(new BigDecimal(number.toString()));count++;}}
        return count==0?BigDecimal.ZERO:total.divide(BigDecimal.valueOf(count),1,java.math.RoundingMode.HALF_UP);
    }
}
