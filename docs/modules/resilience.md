# 路网韧性评估模块 · 现状说明

> 状态：**演示实现**，未接入研究方法（方法线 B）。界面与落库链路可用，**计算结果不可作为结论引用**。

## 1. 现状

`backend/.../service/ResilienceService.java`（约 45 行）的 `evaluate()` 不读取灾害结果、不做图计算，输出全部为固定值或确定性伪随机：

| 输出 | 来源 |
|---|---|
| `accessibilityRate=0.91` / `functionRetentionRate=0.78` / `efficiencyRate=0.82` / `resilienceScore=83` | 硬编码常量 |
| `baselineTotalTravelTime=125000` / `postTotalTravelTime=158000` / `recoveryTimeH=72` / `isolatedNodeCount=3` | 硬编码常量 |
| `roads`（前 60 条 `road_edge`） | 按序号取模：`i%11==0` → BLOCKED，`i%4==0` → CONDITIONAL(0.5)，其余 PASS |
| `odResults` | 两条写死的 OD |
| `timeline` | 由 retention 线性插值到 72 h |
| 各区县 `resilienceIndex / connectivityScore / recoveryCapacity` | `regionCode.hashCode()` 取模加偏移 |

注意：**首页大屏的区县韧性着色与雷达图读取的就是上表最后一行**，因此首页韧性指标同样是演示值。

## 2. 落库

走 `AnalysisStore`：`analysis_task.module_type = RESILIENCE`，汇总写 `result_json`，各区县与全市写 `analysis_result`（`target_type=REGION`）。

## 3. 正式方法与集成难点

- 权威来源：`模块开发/路网韧性_程序网页工具代码_20261021`（周星羽，不入库）。
- 已知结构性差异：图模型（研究工具自有图 vs 平台 `road_node/road_edge`）、参数体系、计算调度（耗时计算需异步任务，平台尚无）。三者需先对齐再改 `ResilienceService`。
- 接口：`GET /api/resilience/bootstrap`、`POST /api/resilience/evaluate`、`GET /api/resilience/tasks/{id}`，字段见 [api.md](../api.md)。替换算法时尽量保持返回字段不变，前端无需改动。
