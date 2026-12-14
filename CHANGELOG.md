# 变更记录

按阶段记录平台的里程碑。提交号可用 `git show <hash>` 查看；阶段详情见 [docs/history/](docs/history/)。

## 进行中

- **泥石流专业模型集成**：方案与六项决策见 [debris-flow.md](docs/modules/debris-flow.md)；本机 Python 服务已跑通，尚未接入平台。
- **路网韧性**：演示实现，见 [resilience.md](docs/modules/resilience.md)。
- **合同待办**：异步任务调度、成果标准化导出、Python 协同服务（登录鉴权初版已于 2026-12-14 接入）。

## 2026-12-14 · 登录页面与前后端鉴权接入

- **登录界面与组件复用**：将重庆日夜双模登录组件接入 `src/components/login/` 与 `LoginView.vue`，保留重庆实景背景、日夜切换、三项业务气泡弹窗、记住账号、密码显隐与动态波浪；支持初版空账密/任意账密一键直登首页。
- **后端会话鉴权**：新增 `AuthProperties`、`AuthService`、`AuthInterceptor`、`WebMvcConfig` 与 `AuthController`（`POST /api/auth/login`、`GET /api/auth/me`、`POST /api/auth/logout`），基于 `HttpOnly` Cookie（兼容 Bearer Token）保护全量 `/api/**` 业务与管理接口，全员统一 `ADMIN` 角色并支持空闲/绝对过期失效。
- **前端路由守卫与退出联动**：新增 `useAuthStore`、`/login` 公开路由与 `router.beforeEach` 全局守卫，未登录自动重定向登录页，登录成功后统一跳转平台首页，刷新自动恢复会话，401 会话过期统一清理缓存跳转登录；`PlatformHeader.vue` 展示当前用户名并新增「退出登录」。

## 2026-12-14 · 灾害交互新版、重车保通绕行与首页补参图例

- **首页补参 & 状态图例**：执行 `20261214_fill_missing_asset_params.sql` 补齐 `id=10/11/12`（鹅公岩大桥、双碑隧道、万开隧道）建成年份与限载/净空参数，10 座在役桥隧均具完整判定依据；卫星/电子地图叠加桥隧图层新增四色状态图例。
- **灾害风险评估新版交互**：地图全显全库在役桥隧；左侧桥梁/隧道清单按距灾害源球面距离（Haversine）由近到远实时排序；新增单设施统一灾害评估弹窗 `DisasterEvaluateModal.vue` 与面板顶部「批量评估」；结果按设施累积合并存储，灾害参数或模型开关变更自动清草稿；`DisasterService` 补充 `assetCode` 与 `distanceKm`。
- **重车批量评估 & 保通绕行**：新增 `POST /api/heavy/assets/batch-assess` 与页面「一键批量评估」；`RoadPlanService.plan()` 支持 `disabledAssetIds` 映射禁用边重算绕行路线；前端打通「执行保通路径规划」，地图对比绘制原最短路径（橙色虚线）与保通绕行路径（绿色实线）并展示里程增量与避开清单。

## 2026-12-07 · 设施字段精简、交互/弹窗统一、重车规则判定与首页实时计算

- **数据清洗与字段精简**：执行 `20261207_asset_schema_cleanup.sql`（合并重复桥梁 `id=1`→`id=9`，修正菜园坝大桥建成年份为 2007）；移除 `design_grade`/`design_speed_kmh` 等冗余列（改为从绑定 `road_edge` 派生）；`service_status` 收窄为 `IN_SERVICE` / `CLOSED` 两态并统一过滤停用设施；清理 `SYSTEM_SEED` 预置重车任务。
- **前端字典与交互统一**：新增 `assetDictionary.js`、`MapAssetCard.vue` 与统一 `AssetDetailModal.vue`（合并原灾害两套弹窗，二级参数默认折叠），统一重车页/灾害页单击浮卡与状态枚举（`PASS`/`CONDITIONAL`/`BLOCKED`/`PENDING_DATA`）；首页卫星/电子地图叠加桥隧按基准重车结果着色并支持点击弹出只读摘要浮卡。
- **重车确定性规则与首页实时判定**：新增 `HeavyRuleEvaluator`（`RULE_CHECK_V1`，桥梁限载 ≥85% / 宽 ≥90%、隧道净空 >90% 触发条件通行预警）替换随机模拟；基准重车与重车工作台默认车辆同步设为 40t/6轴（`app.heavy.baseline-vehicle`），首页重车概况切换为实时判定并去除 `DENY`。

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
