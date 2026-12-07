# 变更记录

按阶段记录平台的里程碑。提交号可用 `git show <hash>` 查看；阶段详情见 [docs/history/](docs/history/)。

## 进行中

- **泥石流专业模型集成**：方案与六项决策见 [debris-flow.md](docs/modules/debris-flow.md)；本机 Python 服务已跑通，尚未接入平台。
- **重车保通路径重算**：单设施已切换 `RULE_CHECK_V1` 确定性规则，按通行结论联动重算保通路径待接入，相关草案见 [2026-11-12_重车界面与判定设计](docs/history/2026-11-12_重车界面与判定设计.md)。
- **路网韧性**：演示实现，见 [resilience.md](docs/modules/resilience.md)。
- **合同待办**：登录鉴权、异步任务调度、成果标准化导出、Python 协同服务。

## 2026-12-07 · 设施字段精简、交互/弹窗统一、重车规则判定与首页实时计算

- **数据清洗与字段精简**：执行 `20261207_asset_schema_cleanup.sql`（合并重复桥梁 `id=1`→`id=9`，修正菜园坝大桥建成年份为 2007）；移除 `design_grade`/`design_speed_kmh` 等冗余列（改为从绑定 `road_edge` 派生）；`service_status` 收窄为 `IN_SERVICE` / `CLOSED` 两态并统一过滤停用设施；清理 `SYSTEM_SEED` 预置重车任务。
- **前端字典与交互统一**：新增 `assetDictionary.js`、`MapAssetCard.vue` 与统一 `AssetDetailModal.vue`（合并原灾害两套弹窗，二级参数默认折叠），统一重车页/灾害页单击浮卡与状态枚举（`PASS`/`CONDITIONAL`/`BLOCKED`/`PENDING_DATA`）。
- **重车确定性规则与首页实时判定**：新增 `HeavyRuleEvaluator`（`RULE_CHECK_V1`）替换随机模拟；首页重车概况切换为服务端基准重车（`app.heavy.baseline-vehicle`，默认 100t/6轴）实时判定，去除 `DENY`。

## 2026-12-06 · 项目文档整理

- 文档重组为 `docs/modules/`（模块现状）与 `docs/history/`（阶段快照）；新增 `docs/development.md`、本文件、`docs/modules/resilience.md`。
- 删除论文选题、汇报材料、会话引导等非平台文档。回滚标签 `pre-reorg-20261206`。

## 2026-11-20 · LLM 切换智谱 + 灾害页交互

- `482c3f6` 大模型由 Kimi（欠费停服）切换为智谱 `glm-4-flash-250414`；泥石流环境取数提示词瘦身（11 s → 6.5 s）。前后端已部署。
- `1fb99c8` 泥石流专业模型集成方案。
- `ed5b34e` 灾害页：数据库添加弹窗、模式按钮放大、设施信息弹窗。仅前端部署（回滚点 `/opt/backup/plant-20261120-1919`）。

## 2026-11-12 · 重车页改为真实路径规划

- `32377b0` 重车页改造为路径规划工作台：`POST /api/heavy/plan`，基于 `road_node/road_edge` 的 Dijkstra 最短路、沿线桥隧清单、单设施通行模拟与人工改判。前后端已部署（后端回滚点 `backend-20261112-1440.jar`）。详见 [heavy-route.md](docs/modules/heavy-route.md)。
- `e813f41`（11-11）修复易损性曲线“当前 IM”竖线定位。

## 2026-11-05 · 地图视觉编码 + 对外交接包

- `a7b1f95` 灾害页地图图层切换、区县标签、聚焦灾害源。
- `28620f9` 等：确立图层语义（底图 < 参照层灰白虚线 < 数据层 < 突发层）。
- `6ad0763` 对外交接说明，现冻结为 [2026-11-05_交接包说明](docs/history/2026-11-05_交接包说明.md)。

## 2026-11-02 / 11-03 · 进度梳理 + 泥石流取数修复

- 对照合同梳理进度，确认 4 处不达标，见 [2026-11-02_项目进度梳理](docs/history/2026-11-02_项目进度梳理.md)。
- `c2f5fd9` 结构化取数关闭 Kimi 思考模式，修复泥石流取数偶发空正文。

## 2026-10-28 / 10-29 · 灾害模块专业化重构并上线

- `3f927d3` 灾害风险评估接入易损性模型（`fragility_model` 表、对数正态曲线、DS0–DS4），界面重构。实现基线见 [disaster.md](docs/modules/disaster.md)。
- 10-29 云端部署更新、数据库整体替换、Bigemap 授权与反代修正（`bbdb987`…`54f1aa5`）。

## 2026-10-14 / 10-16 · 数字人助手 + 首次云端部署

- `c074278` 接入大模型数字人助手。
- `d43dbed` 阿里云 ECS 单机部署（Nginx + systemd + Docker Bigemap），见 [2026-10-16_云端部署阶段](docs/history/2026-10-16_云端部署阶段.md)。

## 2026-09 · 数据体系与首页大屏

- `7e153d7`…`39c4cc5` 合并为 Vue 3 应用，规范路网与区县数据，完成桥隧数据管理，首页分析面板主要版本。
- `fa7b47d` 首页地图模式与区县地形重设计。

## 2026-08 · 初版

- `969ecdf` 1.0、`d79b49d` 2.0。
