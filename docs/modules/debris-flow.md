# 泥石流专业模型集成方案（DebrisFlow_Platform_Handoff_V1 → 平台）

> 2026-11-20 调研确认，六项决策已由用户拍板。本方案为实施依据，按阶段推进。

## 0. 决策记录（用户已确认）

| # | 问题 | 决策 |
|---|---|---|
| 1 | 台账桥隧 ↔ 7 模型映射 | **人工下拉选择**（默认基准模型 pier_h12_d1p65 / tunnel baseline），中期补台账字段后再谈自动匹配 |
| 2 | predict 缺口参数 | **加入输入框，默认专业值，支持 LLM 估算覆盖**（LLM 估算值即默认值）；平台现有 LLM 参数中交接包正规流程不需要的一律删去 |
| 3 | 曲线存储 | **CSV 文件随 Python 服务部署**，数据库只记指针（模型编号/版本指纹/适用范围），不改 fragility_model 表结构 |
| 4 | 发生概率 | **替换为 I-D 阈值模块**（rainfall_threshold.py，R≥1 判定，非概率）；同步调整 LLM 提示词对齐其输入与范围 |
| 5 | Python 服务形态 | **算法服务，systemd 常驻**（app.py + assessment.py + frozen/ 是算法本体）；包内 web/ 演示页不需要；交接包定位=更新主平台，平台完善后不再依赖 |
| 6 | bounded 区间呈现 | **ECharts 阴影带**（上下界半透明色带），不隐藏不确定性 |

## 1. 交接包关键事实（已验证）

- 位置：`模块开发/DebrisFlow_Platform_Handoff_V1`，25MB，133 文件，自包含
- 服务：Python 3.12 + NumPy 2.5.3，`app.py --port 8790`，监听 127.0.0.1
- 本机验证通过（conda LYC 环境 python 3.12.12 直接可跑，2026-11-20）：
  - `GET /api/models` → bridge 3 型 + tunnel 4 型
  - `POST /api/assess` manual.json → 桥/隧 status ok
  - `POST /api/assess` predict_matched.json → 完整链路（参数→管线→条件概率 [0.582,0.418,0,0,0]）
- 接口契约详见包内 `docs/API_INTEGRATION.md`；曲线索引 `curves/index.json`
- 查询不需要 OpenSees/Abaqus；版本指纹（SHA256）随模型 version 字段返回，落结果 JSON

## 2. 计算链与参数对齐（决策 2/4 的落点）

### 2.1 LLM 环境参数提示词重写（DebrisFlowService.SYSTEM_PROMPT）

**保留/改造**（对齐 predict 管线与 I-D 阈值输入）：

| 管线/I-D 输入 | 单位 | LLM 来源 | 说明 |
|---|---|---|---|
| rain_1h_mm | mm | LLM 新增 | 最近 1 小时雨量 |
| rain_6h_mm | mm | 现有 last6hMm | 改名对齐 |
| A | km² | 现有 catchmentAreaKm2 | 流域面积 |
| H | km | 现有 reliefM/1000 | 流域相对高差 |
| L | km | 现有 channelLengthKm | 沟道长度 |
| slope | 无量纲 | 现有 averageSlopeDegree→tan | 坡度 |
| **B / channel_width_m** | m | LLM 新增 | 平均沟道宽度（predict 与 I-D 都需要） |
| **D** | h | LLM 新增 | 场次降雨历时（I-D 判据；宽缓型 4<D<40，窄陡型 6<D<35） |
| **P_real** | mm | LLM 新增 | 场次累计降雨量（I-D 判据） |
| **P_prev1 / P_prev2** | mm | 替换现有 antecedentMm | 前一天/前两天雨量（I-D 有效雨量 0.85P1+0.85²P2） |

**新增输入框（默认专业值，LLM 估算可覆盖）**：

| 参数 | 默认值（专业值） | 说明 |
|---|---|---|
| fang_model | non_dam_break | Fang2019 模型类别（非溃坝） |
| region | jiangjiagou（蒋家沟） | 密度分区，查 dynamics_v1/density_regions_v1.json |
| W / Vd | 输入框留空→管线自算 | 泥石流体积（10000m³），Fang 成功输出为准 |
| density_kg_m3 | 随 region 查表默认（蒋家沟 2058.5） | 容重 |

**删去**（推理公式专用枚举，交接包正规流程不需要）：
`intensityMmH`（短历时雨强）、`last24hMm`、`antecedentMm`（由 P_prev1/P_prev2 替代）、
`looseMaterialLevel`、`soilMoistureLevel`、`channelCondition`。

### 2.2 平台侧 v/h 计算的处置

- **正式链**：predict 模式——平台把上述参数组装成 `parameters` 调交接包 `/api/assess`，由 Fang2019 管线算 v/h（保留 `parameter_sources` 来源追溯）
- 平台自研推理公式（Qb/Qc/曼宁迭代，DebrisFlowService.intensity）退役；强度指标 I 指数体系退役
- DS 概率、条件概率全部来自交接包返回；平台只做组装、落库与展示

### 2.3 I-D 阈值（决策 4）

- 输入：地形 A/L/H/B → J/F/M 因子 → 沟谷分类（M≤0.51 宽缓型，否则窄陡型）
- 判据：`I_cr = k·D^exp`（宽缓 20·D^-0.88，窄陡 7.7·D^-0.38），`R = I_real/I_cr`，R≥1 即达到阈值
- 输出 `threshold_reached` 是判定不是概率——前端展示"达到/未达阈值（R=0.83）"，**不得渲染成百分比概率**
- 附加：前期有效雨量 + 临界雨量参考（1h/1d 窗口，经验公式，非正时按包约定不外推）
- 请求方式：`/api/assess` 的 `rainfall_threshold_input`（结构参照 `frozen/data/xinqiao_sample.json`，带 value/unit/source）

## 3. 分阶段任务

### Phase 1 集成层（Java → Python 服务）
- [ ] `DebrisFlowRemoteService`：Java HttpClient 调 `http://127.0.0.1:8790`（超时/重试/错误映射），base-url 进配置
- [ ] `DisasterController` 泥石流评估链改造：LLM 参数（新提示词）+ 输入框参数 → 组装 assess 请求 → 结果透传
- [ ] I-D 阈值附加请求与结果透传
- [ ] LLM 取数失败回退策略：FALLBACK 默认值同步改为新字段集，source 标注不变

### Phase 2 数据与结果
- [ ] 结果入 `analysis_task/analysis_result` JSON 快照；模型 version SHA 指纹随结果保存
- [ ] `fragility_model` 不改表；泥石流默认曲线行（id 7/8）标记退役并在代码中停止引用
- [ ] bounded/超界/流深不匹配等 `structures.*.status` 透传前端

### Phase 3 前端（DisasterView 泥石流模式）
- [ ] 模型选择下拉（桥墩 3 型 / 明洞 4 型，默认基准；来自 /api/models 动态或写死索引）
- [ ] 参数面板改造：新增 fang_model/region/W/B/D/P_real/P_prev1/P_prev2 等输入框（默认专业值，LLM 覆盖开关）
- [ ] `FragilityCurveChart` 重写：lognormal 连续曲线 → CSV 离散曲线（桥墩固定流深下 v 扫描 / 明洞固定流深 v 扫描）；DS0–DS4 五态；互斥+超越两组；bounded 阴影带
- [ ] 结果卡：DS 概率条、status 提示（超界/流深不匹配）、"未工程验证"标注、I-D 阈值判定与发生倾向分离展示
- [ ] 删除推理公式产物展示（峰值流量/流深等由管线结果替代，字段名对齐）

### Phase 4 部署
- [ ] ECS 部署交接包 + `debris-flow-model.service`（systemd 常驻，127.0.0.1:8790，Linux Python3.12+NumPy）
- [ ] jar / 前端按老流程部署；冒烟：公网泥石流评估 → DS 概率返回
- [ ] DEPLOYMENT.md 增补 Python 服务章节；README 状态表、docs/development.md §5、CHANGELOG 同步

### Phase 5 收尾
- [ ] 文档：docs/api.md 接口更新；灾害模块指南补泥石流新链
- [ ] 处理包内遗留标注：全部模型 engineering_validated=false → 界面统一"科研模型，未工程验证"角标

## 4. 风险与注意

1. **Linux 运行**：包按 Windows 写的，`app.py` 用 `py -3.12` 启动方式需在 ECS 上以 `python3.12 -B -X utf8` 验证；NumPy 2.5.3 需 pip 源可用
2. **LLM 估算与专业默认值冲突**：输入框允许 LLM 覆盖但须展示"估算值"角标，与 parameter_sources 一致
3. **明洞流深固定**：用户给的流深与模型固定流深不符时走 `tunnel_fixed_depth_reference: true` 显式参考，前端要有提示
4. **桥墩演示墩仅 3.6/5.0m 两档**：下拉选择演示墩时流深输入锁定两档
5. **occurrence logistic**：本轮决策未采用（I-D 替换），包内该模型不上线
6. 密钥/端口：Python 服务只绑 127.0.0.1，不对外暴露，无鉴权需求
