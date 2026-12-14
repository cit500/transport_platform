# 开发约定

> 改代码前必读。现状以 [README](../README.md) 的模块状态表为准，变更历史见 [CHANGELOG](../CHANGELOG.md)。

## 1. 总原则

1. **算法口径以 `模块开发/` 外部方法包为准，数据与界面展示以本平台为准**（2026-10-28 确立）。方法包体积大、不入库，需向方法线负责人索要。
2. 新模块输入输出未定型时，统一放 `analysis_task.input_json` / `analysis_result.result_json`，**不提前拆专业表**；口径稳定后再规范化。
3. 演示/简化实现必须在代码与文档中显式标注（如 `RANDOM_SIMULATION_V1`），不得作为方法基准或写成“已完成”。
4. 密钥与生产配置不入库：`.env`、`.env.*`（除 `.env.example`）、`DEPLOYMENT.private.local.md` 已被 Git 忽略；真实环境变量优先于 `.env.llm.local`。`dist/` 会内联地图 token，不作为交付源码。

## 2. 目录职责

```
src/
  views/                  页面：LoginView / HomeView / DisasterView / HeavyView / ResilienceView / DataManagementView
  components/             TransportMap（全站唯一地图组件）、PlatformHeader、EChart、login/（登录面板及资源）、disaster/（灾害子面板）
  services/api.js         统一 fetch 封装（携带同源 Cookie 与 401 全局过期处理）
  stores/                 Pinia 状态（platform 平台数据缓存、auth 登录会话）
  config/map.js           地图配置（VITE_BIGEMAP_* 环境变量）
backend/src/main/java/com/plantplatform/
  controller/             只解析入参、调服务、返回 JSON，不含业务逻辑
  service/                业务与算法（DisasterService / DebrisFlowService / FragilityMath /
                          HeavyService / ResilienceService / LlmClient / AnalysisStore …）
  config/                 CORS、DataSource、EnvFileLoader（启动时读取 .env.llm.local）
backend/src/main/resources/
  application.yml         环境变量占位，无真实密钥
  kb/assistant-kb.md      数字人知识库（启动时加载，改后需重启/重新打包）
database/
  schema.sql              标准建表
  maintenance/            演进脚本（字段变更、互斥绑定、口径规范化、种子数据）
  validation/             数据完整性自检
tools/data-export/        路网离线导出（Python）
```

## 3. 接一个新模块的三个落点

1. **建表/改表**：SQL 一律写成文件放进 `database/`（参考 `maintenance/` 命名），不要只改数据库。
2. **业务代码**：controller 只做入参解析与返回，算法写在 `service/`，落库走 `AnalysisStore`（`start` → `addResult` → `complete`）。
3. **前端**：页面放 `src/views/`，复用 `TransportMap`，指标着色通过 `roadResults` 传入，不改组件内部。

## 4. 地图组件约定（`src/components/TransportMap.vue`）

- **底图** `defaultBase`：`satellite` / `electronic` / `administrative`（无瓦片）。
- **叠加层**：`regions`（区县 GeoJSON）、`roads`（路网 GeoJSON）、`assets`（桥隧标记）、`epicenter`（灾害源与影响圈）。
- **结果着色** `roadResults`：按 `roadEdgeId` 匹配，`BLOCKED #ff5669` / `CONDITIONAL #efd253` / `REDUCED #ff9748` / `PASS #35da87`；无结果的路为中性蓝灰 `#8fb4cf`（“存在但无信息”）。
- **参照层** `outlineRegions`：区县只画灰白虚线轮廓（`#9aa8b6`，dash `5 4`），无填充。
- **交互**：`interactiveRegions=false` 时区县不拦截点击（灾害页拾取震源依赖此项）；`pickMode` 控制点选态。
- **暴露方法**：`zoomIn / zoomOut / reset / focus / setBase / toggleLayer / drawRoutes / selectRegion`。
- **图层语义**：底图（中性）< 参照层（去彩色虚线）< 数据层（唯一允许彩色编码）< 突发层（高饱和橙红）。新增指标着色沿用此顺序并配图例。

## 5. 已知简化（不要当作方法基准）

| 模块 | 简化点 |
|---|---|
| 重车通行 | 路径规划为真实 Dijkstra，但统一双向、按距离最短、不启用车辆约束；单设施通行已切换为确定性限载限界规则（`RULE_CHECK_V1`，桥梁校核总重与桥面宽，隧道校核竖/横向净空，缺参标 `PENDING_DATA`），首页由服务端基准重车实时判定；路网数据更新后需重启后端刷新建图缓存 |
| 路网韧性 | 全部为硬编码/伪随机，首页区县韧性指标同源，见 [modules/resilience.md](modules/resilience.md) |
| 泥石流 | 参数化简化模型（推理公式 + 曼宁公式 + 加权强度指标），θ/β 标注“待标定”；专业模型集成中，`threshold_reached` 是判定不是概率，前端不得渲染百分比 |
| 地震 | 易损性曲线为冻结研究库参数，未按桥型/年代/场地细分；隧道 IM 语义待明确 |
| 大模型取数 | 自评置信度普遍偏低，仅供参考，不可当实测值；模型 ID 会随服务商下线，切换前需实测 |
| 平台能力 | 异步任务调度、成果导出、Python 协同服务尚待接入（合同待办）；登录鉴权已实现初版（全员管理员、默认免校验直登，`PLANT_AUTH_ALLOW_ANY=false` 可切换密码校验） |

## 6. Git 与发布

- 仓库：GitHub `cit500/transport_platform`，remote `origin`，主分支 `main`。较大改动走特性分支，合并前确认构建通过。
- Commit message 采用 `type(scope): 描述`（`feat` / `fix` / `perf` / `style` / `docs` / `chore`）。
- 发布：先在服务器 `/opt/backup/` 备份再覆盖，步骤见 [DEPLOYMENT.md §9](../DEPLOYMENT.md)。服务器登录方式等私有信息见本地 `DEPLOYMENT.private.local.md`（不入库）。
- 大模型切换：同时改 systemd 的 `PLANT_LLM_*`、`application.yml` 主备注释块、`DEPLOYMENT.md §4.3/§4.5`，并验证公网 model 名可用。
