<script setup>
defineOptions({ name: 'ResilienceView' });
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue';
import { storeToRefs } from 'pinia';
import ScreenShell from '../components/command/ScreenShell.vue';
import CommandHeader from '../components/command/CommandHeader.vue';
import MapTools from '../components/command/MapTools.vue';
import TransportMap from '../components/TransportMap.vue';
import MapAssetCard from '../components/MapAssetCard.vue';
import ResilienceCurveChart from '../components/resilience/ResilienceCurveChart.vue';
import { api } from '../services/api.js';
import { usePlatformStore, useUiStore } from '../stores/platform.js';

const platform = usePlatformStore();
const ui = useUiStore();
const { mapData } = storeToRefs(platform);

const DEFAULT_HORIZON_DAY = 180;

const NDTF_INTRO = [
    { key: 'N', title: '路网结构', desc: '连通占比 + 距离效率', colorClass: 'badge-n' },
    { key: 'D', title: '路网冗余', desc: '1.5× 备选绕行保持', colorClass: 'badge-d' },
    { key: 'T', title: '交通服务', desc: '加权可达 × 通行效率', colorClass: 'badge-t' },
    { key: 'F', title: '综合功能', desc: 'N / D / T 三维均值', colorClass: 'badge-f' }
];

const bootstrap = reactive({
    demoScenarios: [],
    disasterTasks: [],
    assets: [],
    recentTasks: [],
    emergencyStations: [],
    criticalAssets: [],
    baseline: {},
    priorities: [
        { value: 'criticality_first', label: '关键影响优先' },
        { value: 'duration_asc', label: '短工期优先' },
        { value: 'severity_desc', label: '重损优先' }
    ],
    network: {}
});

const form = reactive({
    scenarioKey: 'demo:demo-central-quake',
    crews: 3,
    startDay: 1,
    horizonDay: DEFAULT_HORIZON_DAY,
    priority: 'criticality_first'
});

const assetOverrides = reactive({});
const result = ref(null);
const previousRun = ref(null);
const loading = ref(false);
const networkState = ref('normal'); // 'normal' | 'post' | 'recovery'
const roadViewMode = ref('status'); // 'status' | 'corridors'
const bottomTab = ref('curve');     // 'curve' | 'od' | 'gantt' | 'logs'
const curveMode = ref('network');   // 'network' | 'asset'
const curveAssetId = ref(null);
const playbackDay = ref(0);
const playing = ref(false);
const onlyUnreachableOd = ref(false);
const base = ref('electronic');
const selectedAssetId = ref(null);
const cardAssetId = ref(null);
const mapRef = ref();
const logs = ref([]);

const saveDialog = reactive({ open: false, name: '', saving: false });

let playTimer = null;

function stopPlayback() {
    playing.value = false;
    if (playTimer != null) {
        clearInterval(playTimer);
        playTimer = null;
    }
}

const playbackMaxDay = computed(() => {
    const full = Number(result.value?.fullCompletionDay || 0);
    return Math.max(DEFAULT_HORIZON_DAY, full);
});

function togglePlayback() {
    if (!result.value) return;
    if (playing.value) {
        stopPlayback();
        return;
    }
    const maxDay = playbackMaxDay.value;
    if (playbackDay.value >= maxDay) playbackDay.value = 0;
    playing.value = true;
    playTimer = setInterval(() => {
        const step = Math.max(1, Math.round(maxDay / 60));
        if (playbackDay.value + step >= maxDay) {
            playbackDay.value = maxDay;
            stopPlayback();
        } else {
            playbackDay.value += step;
        }
    }, 180);
}

function setBase(value) {
    base.value = value;
    mapRef.value?.setBase(value);
}

function addLog(text) {
    logs.value.unshift({
        time: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
        text
    });
}

function parseScenarioKey(key) {
    const raw = String(key || '');
    if (raw.startsWith('disaster:')) {
        return { disasterTaskId: Number(raw.slice('disaster:'.length)), scenarioId: null };
    }
    if (raw.startsWith('demo:')) {
        return { disasterTaskId: null, scenarioId: raw.slice('demo:'.length) };
    }
    return { disasterTaskId: null, scenarioId: 'demo-central-quake' };
}

const activeScenarioMeta = computed(() => {
    const { disasterTaskId, scenarioId } = parseScenarioKey(form.scenarioKey);
    if (disasterTaskId) {
        const task = bootstrap.disasterTasks.find((t) => Number(t.id) === disasterTaskId);
        return {
            name: task ? task.taskName : `灾害任务 #${disasterTaskId}`,
            assets: task?.assets || []
        };
    }
    const demo = bootstrap.demoScenarios.find((d) => d.scenarioId === scenarioId) || bootstrap.demoScenarios[0];
    return demo
        ? { name: demo.name, assets: demo.assets || [] }
        : { name: '等待情景加载', assets: [] };
});

function effectivePreviewDs(asset) {
    const ov = assetOverrides[String(asset.assetId)];
    return ov || asset.damageState || 'DS0';
}

function updateAssetOverride(asset, value) {
    const idKey = String(asset.assetId);
    if (value === asset.damageState) delete assetOverrides[idKey];
    else assetOverrides[idKey] = value;
}

const activeDay = computed(() => {
    if (!result.value) return 0;
    if (networkState.value === 'normal') return null;
    if (networkState.value === 'recovery') return Number(playbackDay.value || 0);
    return 0;
});

const activeChartDay = computed(() => {
    if (!result.value || networkState.value === 'normal') return null;
    return Number(activeDay.value || 0);
});

const chartTimeline = computed(() => result.value?.fullTimeline || result.value?.timeline || []);

function snapDayKey(day, maxClampToWindow = false) {
    const rows = result.value?.timeline || [];
    if (!rows.length) return '0';
    let best = Number(rows[0].day || 0);
    for (const row of rows) {
        const d = Number(row.day || 0);
        if (d <= day) best = d;
        else break;
    }
    if (maxClampToWindow) return String(best);
    return String(best);
}

const timelineStepAtDay = computed(() => {
    const rows = chartTimeline.value;
    if (!rows.length) return null;
    if (networkState.value === 'normal') {
        return { day: 0, n: 1, d: 1, t: 1, f: 1, completedCount: result.value?.tasks?.length || 0, remainingCount: 0 };
    }
    const day = Number(activeDay.value || 0);
    let current = rows[0];
    for (const row of rows) {
        if (Number(row.day || 0) <= day) current = row;
        else break;
    }
    return current;
});

const emergencyStations = computed(() => result.value?.emergencyStations || bootstrap.emergencyStations || []);
const criticalRanking = computed(() => result.value?.criticalAssets || bootstrap.criticalAssets || []);
const baselineSummary = computed(() => result.value?.baseline || bootstrap.baseline || {});

const PASS_TEXT = {
    PASS: '可通行',
    CONDITIONAL: '抢通限行',
    BLOCKED: '禁止通行'
};

const networkRoadStyle = computed(() => ({
    color: base.value === 'satellite' ? '#22c55e' : '#15803d',
    weight: base.value === 'satellite' ? 2.4 : 2.6,
    opacity: roadViewMode.value === 'corridors' ? 0.52 : 0.88
}));

const currentAssets = computed(() => {
    if (!result.value) {
        return (bootstrap.assets || []).map((a) => ({
            ...a,
            id: a.assetId,
            status: 'PENDING_DATA'
        }));
    }
    const assets = result.value.assets || [];
    if (networkState.value === 'normal') {
        return assets.map((a) => ({
            ...a,
            id: a.assetId,
            status: 'PASS',
            statusLabel: PASS_TEXT.PASS,
            currentDsIndex: 0,
            stageLabel: '正常基准'
        }));
    }
    const day = Number(activeDay.value || 0);
    return assets.map((a) => {
        const ds = Number(a.dsIndex || 0);
        const eOpen = a.emergencyOpenDay == null ? null : Number(a.emergencyOpenDay);
        const finishDay = Number(a.finishDay || 0);

        let effectiveDs = ds;
        let stageLabel = '未受损';
        if (ds > 0) {
            if (finishDay > 0 && day >= finishDay) {
                effectiveDs = 0;
                stageLabel = '永久完工（正常）';
            } else if (ds >= 3 && eOpen != null && day >= eOpen) {
                effectiveDs = 2;
                stageLabel = '应急抢通限行';
            } else if (ds === 2) {
                effectiveDs = 2;
                stageLabel = '降效限行';
            } else if (ds === 1) {
                effectiveDs = 1;
                stageLabel = '轻损开放';
            } else {
                effectiveDs = ds;
                stageLabel = '阻断封闭';
            }
        }
        const status = effectiveDs >= 3 ? 'BLOCKED' : effectiveDs === 2 ? 'CONDITIONAL' : 'PASS';
        const statusLabel = status === 'CONDITIONAL' && ds < 3 ? '降效限行' : PASS_TEXT[status];
        return {
            ...a,
            id: a.assetId,
            status,
            statusLabel,
            repaired: ds > 0 && effectiveDs === 0,
            emergencyOpened: ds >= 3 && effectiveDs === 2,
            currentDsIndex: effectiveDs,
            stageLabel
        };
    });
});

const currentRoadStateById = computed(() => {
    const out = new Map();
    if (!result.value) return out;
    const assetDsMap = new Map(currentAssets.value.map((a) => [Number(a.assetId), Number(a.currentDsIndex || 0)]));
    for (const road of result.value.roads || []) {
        let worstDs = 0;
        if (networkState.value !== 'normal') {
            for (const aid of road.boundAssetIds || []) {
                worstDs = Math.max(worstDs, assetDsMap.get(Number(aid)) || 0);
            }
        }
        const status = worstDs >= 3 ? 'BLOCKED' : worstDs === 2 ? 'CONDITIONAL' : 'PASS';
        out.set(Number(road.roadEdgeId), { ...road, dsIndex: worstDs, status, passabilityStatus: status });
    }
    return out;
});

const currentRoadResults = computed(() => Array.from(currentRoadStateById.value.values()));

const mapRoadOverlays = computed(() => {
    if (!result.value) return [];
    const geometries = result.value.edgeGeometries || {};

    const styleMap = {
        PASS: { color: '#16a34a', weight: 4.5, opacity: 0.92 },
        CONDITIONAL: { color: '#ef4444', weight: 5.0, opacity: 0.96, dashArray: '8 6' },
        BLOCKED: { color: '#dc2626', weight: 5.8, opacity: 0.98 }
    };
    const statusOverlays = Array.from(currentRoadStateById.value.values())
        .filter((r) => Array.isArray(r.points) && r.points.length >= 2)
        .map((r) => ({
            status: r.status,
            points: r.points,
            style: styleMap[r.status] || styleMap.PASS
        }));

    // 通行状态视角：仅展示桥隧关联路段的红/虚红/实绿通行状态（叠加在全量绿色高速快速路网之上）
    if (networkState.value === 'normal' || roadViewMode.value !== 'corridors') {
        return statusOverlays;
    }

    // 绕行路线视角：在原通行状态之上叠加高对比度绿色虚线绕行路线，同时保留受损/中断桥隧线段在最顶层可见
    const dayKey = snapDayKey(Number(activeDay.value || 0), true);
    const snap = result.value.corridorOverlaysByDay?.[dayKey] || {};
    const overlays = statusOverlays.filter((o) => o.status === 'PASS');

    for (const eid of snap.detourEdgeIds || []) {
        const pts = geometries[String(eid)];
        if (Array.isArray(pts) && pts.length >= 2) {
            overlays.push({ points: pts, style: { color: '#031522', weight: 7.2, opacity: 0.84 } });
            overlays.push({ points: pts, style: { color: '#22c55e', weight: 4.4, opacity: 0.98, dashArray: '9 6' } });
        }
    }
    for (const eid of snap.blockedEdgeIds || []) {
        const pts = geometries[String(eid)];
        if (Array.isArray(pts) && pts.length >= 2) {
            overlays.push({ points: pts, style: styleMap.BLOCKED });
        }
    }
    for (const o of statusOverlays) {
        if (o.status !== 'PASS') overlays.push(o);
    }
    return overlays;
});

const cardAsset = computed(() => {
    if (cardAssetId.value == null) return null;
    return currentAssets.value.find((a) => Number(a.assetId) === Number(cardAssetId.value)) || null;
});

const cardSubtitle = computed(() => {
    const a = cardAsset.value;
    if (!a) return '';
    if (!result.value) return '未开始韧性评估';
    if (Number(a.dsIndex || 0) === 0) return '初始损伤 DS0 · 未受损';
    const ePart = a.emergencyOpenDay ? `抢通 第${a.emergencyOpenDay}天 · ` : '';
    return `初始 DS${a.dsIndex} · ${a.stageLabel || ''}（${ePart}完工 第${a.finishDay}天）`;
});

const cardFacts = computed(() => {
    const a = cardAsset.value;
    if (!a || !result.value) return [];
    return [
        { label: '当前阶段', value: a.stageLabel || '--' },
        { label: '施工队', value: a.crewId ? `#${a.crewId} 队` : '无需抢修' },
        { label: '应急抢通 / 永久完工', value: a.emergencyOpenDay ? `第${a.emergencyOpenDay}d / 第${a.finishDay}d` : a.finishDay ? `— / 第${a.finishDay}d` : '无需' },
        { label: '关联走廊', value: `${a.affectedOdCount ?? 0} 条` }
    ];
});

const damagedAssetCurveOptions = computed(() =>
    (result.value?.assets || []).filter((a) => Number(a.dsIndex || 0) > 0)
);

const selectedAssetCurve = computed(() => {
    const curves = result.value?.assetCurves || {};
    if (curveAssetId.value != null && curves[String(curveAssetId.value)]) {
        return curves[String(curveAssetId.value)];
    }
    const firstDamaged = damagedAssetCurveOptions.value[0];
    return firstDamaged ? curves[String(firstDamaged.assetId)] || null : null;
});

const activeOdList = computed(() => {
    const baseOds = result.value?.odResults || [];
    if (!baseOds.length) return [];
    if (networkState.value === 'normal') {
        return baseOds.map((o) => ({
            ...o,
            displayReachable: true,
            displayTime: o.baselineTime,
            displayDetour: 1.0
        }));
    }
    const snapKey = snapDayKey(Number(activeDay.value || 0), true);
    const snapList = result.value?.odSnapshotsByDay?.[snapKey] || [];
    const snapById = new Map(snapList.map((s) => [Number(s.odDemandId), s]));
    return baseOds.map((o) => {
        const snap = snapById.get(Number(o.odDemandId));
        if (!snap) {
            return { ...o, displayReachable: o.reachable, displayTime: o.postTime, displayDetour: o.detourRatio };
        }
        return { ...o, displayReachable: snap.reachable, displayTime: snap.travelTime, displayDetour: snap.detourRatio };
    });
});

const filteredOdList = computed(() =>
    onlyUnreachableOd.value ? activeOdList.value.filter((o) => !o.displayReachable) : activeOdList.value
);

const ganttMaxDay = computed(() => {
    const h = Number(result.value?.params?.horizonDay || DEFAULT_HORIZON_DAY);
    const full = Number(result.value?.fullCompletionDay || 0);
    return Math.max(h, full, 30);
});

const comparisonDiff = computed(() => {
    if (!result.value || !previousRun.value) return null;
    const prev = previousRun.value;
    const cur = result.value;
    const scoreDiff = Number(cur.resilienceScore || 0) - Number(prev.resilienceScore || 0);
    let t90Text = '';
    if (cur.t90Day != null && prev.t90Day != null) {
        const d = cur.t90Day - prev.t90Day;
        t90Text = d < 0 ? `T90 缩短 ${Math.abs(d)} 天` : d > 0 ? `T90 延长 ${d} 天` : 'T90 不变';
    } else if (cur.t90Day != null && prev.t90Day == null) {
        t90Text = `达标（${cur.t90Day}天）`;
    } else if (cur.t90Day == null && prev.t90Day != null) {
        t90Text = '未达标';
    }
    const notes = [];
    if (cur.params?.crews !== prev.params?.crews) notes.push(`${prev.params?.crews}→${cur.params?.crews} 队`);
    if (cur.params?.priority !== prev.params?.priority) notes.push('切换策略');
    if (cur.scenarioId !== prev.scenarioId) notes.push('切换情景');
    return {
        label: notes.length ? `较上次试算（${notes.join(' · ')}）` : '较上次试算',
        scoreDiff: Math.round(scoreDiff * 10) / 10,
        t90Text
    };
});

function pct(v) {
    return `${(Number(v || 0) * 100).toFixed(1)}%`;
}

function levelClass(level) {
    if (level === '高韧性') return 'is-high';
    if (level === '中等韧性') return 'is-mid';
    if (level === '低韧性') return 'is-low';
    return '';
}

function segmentStyle(start, end) {
    const max = ganttMaxDay.value;
    const left = Math.min(100, Math.max(0, (Number(start || 0) / max) * 100));
    const right = Math.min(100, Math.max(left + 1.2, (Number(end || 0) / max) * 100));
    return {
        left: `${left.toFixed(2)}%`,
        width: `${(right - left).toFixed(2)}%`
    };
}

function focusAsset(asset, openSingleCurve = false) {
    const id = asset?.assetId ?? asset?.id;
    if (id == null) return;
    selectedAssetId.value = Number(id);
    cardAssetId.value = Number(id);
    const full = currentAssets.value.find((a) => Number(a.assetId) === Number(id)) || asset;
    if (full?.latitude != null && full?.longitude != null) {
        mapRef.value?.focusGently(full.latitude, full.longitude);
    }
    if (openSingleCurve && result.value?.assetCurves?.[String(id)]) {
        curveAssetId.value = Number(id);
        curveMode.value = 'asset';
        bottomTab.value = 'curve';
    }
}

function openAssetCurve(asset) {
    if (!asset?.assetId) return;
    curveAssetId.value = Number(asset.assetId);
    curveMode.value = 'asset';
    bottomTab.value = 'curve';
}

async function run() {
    stopPlayback();
    loading.value = true;
    const { disasterTaskId, scenarioId } = parseScenarioKey(form.scenarioKey);
    const payload = {
        disasterTaskId,
        scenarioId,
        crews: Number(form.crews || 3),
        startDay: Number(form.startDay || 1),
        horizonDay: DEFAULT_HORIZON_DAY,
        priority: form.priority,
        assetOverrides: { ...assetOverrides }
    };
    addLog(`开始 N-D-T 评估：${activeScenarioMeta.value.name} · ${payload.crews} 队。`);
    try {
        const next = await api('/resilience/evaluate', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
        if (result.value) previousRun.value = result.value;
        result.value = next;
        networkState.value = 'post';
        playbackDay.value = 0;
        const firstTask = next.tasks?.[0];
        if (firstTask && !next.assetCurves?.[String(curveAssetId.value)]) {
            curveAssetId.value = Number(firstTask.assetId);
        }
        const t90Desc = next.t90Reached ? `T90 = ${next.t90Day} 天` : '180天内未达 90%';
        addLog(`试算完成（${next.computeMs ?? '--'} ms）：韧性分 ${Number(next.resilienceScore || 0).toFixed(1)}，初值 N=${pct(next.postN)} D=${pct(next.postD)} T=${pct(next.postT)} F=${pct(next.postF)}，${t90Desc}。`);
        ui.toast('路网韧性试算完成', 'success');
    } catch (e) {
        addLog(`试算失败：${e.message}`);
        ui.toast(e.message);
    } finally {
        loading.value = false;
    }
}

function openSave() {
    if (!result.value) return;
    const baseName = result.value.scenarioName || '路网韧性评估';
    saveDialog.name = `${baseName}-${form.crews}队韧性评估`;
    saveDialog.open = true;
}

async function confirmSave() {
    if (!saveDialog.name?.trim() || !result.value) return;
    saveDialog.saving = true;
    const { disasterTaskId, scenarioId } = parseScenarioKey(form.scenarioKey);
    try {
        const saved = await api('/resilience/save', {
            method: 'POST',
            body: JSON.stringify({
                taskName: saveDialog.name.trim(),
                input: {
                    disasterTaskId,
                    scenarioId,
                    crews: Number(form.crews || 3),
                    startDay: Number(form.startDay || 1),
                    horizonDay: DEFAULT_HORIZON_DAY,
                    priority: form.priority,
                    assetOverrides: { ...assetOverrides }
                }
            })
        });
        result.value = saved;
        platform.rememberTask('resilience', {
            id: saved.id,
            taskCode: saved.taskCode,
            taskName: saved.taskName,
            status: 'SUCCESS'
        });
        bootstrap.recentTasks = [
            { id: saved.id, taskCode: saved.taskCode, taskName: saved.taskName, status: 'SUCCESS' },
            ...(bootstrap.recentTasks || []).filter((t) => Number(t.id) !== Number(saved.id))
        ];
        await platform.loadDashboard(true);
        addLog(`任务已落库：${saved.taskName}（${saved.taskCode}），首页大屏已同步更新。`);
        ui.toast('韧性评估任务已保存，首页大屏已同步', 'success');
        saveDialog.open = false;
    } catch (e) {
        ui.toast(e.message);
    } finally {
        saveDialog.saving = false;
    }
}

function switchState(state) {
    if (state !== 'normal' && !result.value) {
        ui.toast('请先执行韧性评估试算');
        return;
    }
    if (state !== 'recovery') stopPlayback();
    networkState.value = state;
}

function switchRoadView(mode) {
    if (mode !== 'status' && !result.value) {
        ui.toast('请先执行韧性评估试算');
        return;
    }
    roadViewMode.value = mode;
}

watch(() => form.scenarioKey, () => {
    for (const k of Object.keys(assetOverrides)) delete assetOverrides[k];
    addLog(`切换情景：${activeScenarioMeta.value.name}`);
});

function onShellResize() {
    mapRef.value?.resize();
}

onMounted(async () => {
    try {
        const data = await api('/resilience/bootstrap');
        Object.assign(bootstrap, data);
        if (data.defaults) {
            form.crews = data.defaults.crews ?? 3;
            form.startDay = data.defaults.startDay ?? 1;
            form.priority = data.defaults.priority ?? 'criticality_first';
            if (data.defaults.scenarioId) form.scenarioKey = `demo:${data.defaults.scenarioId}`;
        }
        await Promise.all([platform.loadMap('regions'), platform.loadMap('roads')]);
        addLog(`基准就绪：${bootstrap.network?.odCount ?? 0} 组 OD · ${bootstrap.network?.assetCount ?? 0} 座桥隧 · ${bootstrap.network?.emergencyStationCount ?? 0} 处应急接入点。`);
    } catch (e) {
        ui.toast('路网韧性评估后台尚未连接');
        addLog(e.message);
    }
});

onActivated(() => mapRef.value?.resize());
onDeactivated(() => stopPlayback());
onBeforeUnmount(() => stopPlayback());
</script>

<template>
<ScreenShell @resized="onShellResize">
    <div class="resilience-workbench">
        <CommandHeader />
        <main class="heavy-main resilience-main">
            <!-- 左栏：2 个面板（灾害场景 + 应急抢险方案） -->
            <aside class="heavy-column heavy-left-column">
                <section class="tech-panel resilience-scenario-panel">
                    <h2 class="tech-panel-title">灾害场景</h2>
                    <!-- 上半部分：核心 N / D / T / F 四项指标直观说明 -->
                    <div class="ndtf-intro-grid">
                        <div v-for="item in NDTF_INTRO" :key="item.key" class="ndtf-intro-card">
                            <span class="ndtf-letter" :class="item.colorClass">{{ item.key }}</span>
                            <div class="ndtf-intro-text">
                                <strong>{{ item.title }}</strong>
                                <small>{{ item.desc }}</small>
                            </div>
                        </div>
                    </div>
                    <div class="baseline-mini-meta">
                        <span>监测 OD <b>{{ baselineSummary.odCount ?? 0 }}</b> 组</span>
                        <span>桥隧 <b>{{ baselineSummary.assetCount ?? 0 }}</b> 座</span>
                        <span>应急点 <b>{{ baselineSummary.emergencyStationCount ?? 0 }}</b> 处</span>
                        <em>基准 100%</em>
                    </div>
                    <!-- 下半部分：灾害场景选择与桥隧受损结果 -->
                    <label class="field-label scenario-select-label">情景来源
                        <select v-model="form.scenarioKey">
                            <optgroup label="内置典型演示情景">
                                <option v-for="d in bootstrap.demoScenarios" :key="d.scenarioId" :value="`demo:${d.scenarioId}`">
                                    [演示] {{ d.name }}（受损 {{ d.damagedCount }} 座）
                                </option>
                            </optgroup>
                            <optgroup v-if="bootstrap.disasterTasks.length" label="已保存灾害评估任务">
                                <option v-for="t in bootstrap.disasterTasks" :key="t.id" :value="`disaster:${t.id}`">
                                    [灾害] {{ t.taskName }} · {{ t.riskLevel || '已评估' }}
                                </option>
                            </optgroup>
                        </select>
                    </label>
                    <div class="scenario-asset-preview scroll-region">
                        <div v-for="a in activeScenarioMeta.assets" :key="a.assetId"
                             class="scenario-asset-chip" @click="focusAsset(a)">
                            <span class="scenario-asset-name">{{ a.assetName }}</span>
                            <select class="ds-inline-select"
                                    :class="`ds-${effectivePreviewDs(a)}`"
                                    :value="effectivePreviewDs(a)"
                                    @click.stop
                                    @change="updateAssetOverride(a, $event.target.value)">
                                <option v-for="ds in ['DS0', 'DS1', 'DS2', 'DS3', 'DS4']" :key="ds" :value="ds">{{ ds }}</option>
                            </select>
                        </div>
                    </div>
                </section>

                <section class="tech-panel resilience-plan-panel">
                    <h2 class="tech-panel-title">应急抢险方案</h2>
                    <div class="crew-selector-group">
                        <div class="crew-selector-label">
                            <span>施工队数量</span>
                            <strong>{{ form.crews }} 支</strong>
                        </div>
                        <div class="crew-pills" role="group" aria-label="施工队数量">
                            <button v-for="n in 5" :key="n" type="button"
                                    :class="{ 'is-active': form.crews === n }"
                                    @click="form.crews = n">{{ n }} 队</button>
                        </div>
                    </div>
                    <div class="strategy-run-row">
                        <select v-model="form.priority" aria-label="抢修策略">
                            <option v-for="p in bootstrap.priorities" :key="p.value" :value="p.value">
                                {{ p.label }}
                            </option>
                        </select>
                        <button type="button" class="primary-run-button" :disabled="loading" @click="run">
                            {{ loading ? '计算中…' : '开始韧性评估' }}
                        </button>
                    </div>

                    <div v-if="result?.tasks?.length" class="repair-queue-list scroll-region">
                        <article v-for="task in result.tasks" :key="task.assetId"
                                 class="repair-queue-row"
                                 :class="[`ds-${task.damageState}`, { 'is-selected': Number(selectedAssetId) === Number(task.assetId) }]"
                                 @click="focusAsset(task, true)">
                            <span class="rq-name" :title="task.assetName">{{ task.rank }}. {{ task.assetName }}</span>
                            <span class="ds-pill" :class="`ds-${task.damageState}`">{{ task.damageState }}</span>
                            <span class="rq-crew">#{{ task.crewId }}队</span>
                            <span class="rq-days">
                                {{ task.emergencyOpenDay
                                    ? `${task.startDay}→通${task.emergencyOpenDay}→完${task.finishDay}d`
                                    : `${task.startDay}→完${task.finishDay}d` }}
                            </span>
                        </article>
                    </div>
                    <p v-else class="empty-tip">点击「开始韧性评估」后生成单行抢修时序。</p>
                </section>
            </aside>

            <!-- 中栏：地图 + 双排切换 + 回放条 + 4 页签底栏 -->
            <section class="heavy-column heavy-center-column">
                <section class="heavy-map-panel resilience-map-panel" :class="{ 'is-electronic-base': base === 'electronic' }">
                    <TransportMap ref="mapRef"
                                  :regions="mapData.regions"
                                  :roads="mapData.roads"
                                  :default-road-style="networkRoadStyle"
                                  :routes="mapRoadOverlays"
                                  :auto-fit-routes="false"
                                  :assets="currentAssets"
                                  :emergency-points="emergencyStations"
                                  :selected-asset-id="selectedAssetId"
                                  :default-base="base"
                                  :default-layer-visibility="{ regions: false, roads: true, assets: true }"
                                  :center="[29.65, 106.85]"
                                  :zoom="9"
                                  @asset-click="focusAsset($event, curveMode === 'asset')"
                                  @map-click="cardAssetId = null" />

                    <div class="cm-map-top">
                        <div class="cm-map-top-center">
                            <div class="resilience-top-hud">
                                <div class="resilience-state-switch" role="tablist" aria-label="路网阶段切换">
                                    <button type="button" :class="{ 'is-active': networkState === 'normal' }"
                                            @click="switchState('normal')">正常基准</button>
                                    <button type="button" :disabled="!result" :class="{ 'is-active': networkState === 'post' }"
                                            @click="switchState('post')">灾后初始</button>
                                    <button type="button" :disabled="!result" :class="{ 'is-active': networkState === 'recovery' }"
                                            @click="switchState('recovery')">恢复过程</button>
                                </div>
                                <div class="resilience-roadview-switch" role="tablist" aria-label="路网视角切换">
                                    <button type="button" :class="{ 'is-active': roadViewMode === 'status' }"
                                            @click="switchRoadView('status')">通行状态</button>
                                    <button type="button" :disabled="!result" :class="{ 'is-active': roadViewMode === 'corridors' }"
                                            @click="switchRoadView('corridors')">绕行路线</button>
                                </div>
                            </div>
                        </div>
                    </div>

                    <div class="cm-map-bottom-left">
                        <div class="cm-switcher-bar">
                            <div class="cm-pill-group" role="radiogroup" aria-label="底图切换">
                                <button v-for="mode in [['electronic', '电子地图'], ['satellite', '卫星地图']]"
                                        :key="mode[0]" type="button" role="radio" class="cm-pill-btn"
                                        :class="{ 'is-active': base === mode[0] }"
                                        :aria-checked="base === mode[0]"
                                        @click="setBase(mode[0])">{{ mode[1] }}</button>
                            </div>
                        </div>
                    </div>

                    <div class="cm-map-bottom-center">
                        <div class="resilience-legend-inline">
                            <span><i class="l-normal-green"></i>正常</span>
                            <span><i class="l-emerg-red"></i>抢通(虚红)</span>
                            <span><i class="l-blocked-red"></i>阻断(实红)</span>
                            <span v-if="roadViewMode === 'corridors'"><i class="l-detour-green"></i>绕行路线</span>
                            <span><i class="l-station">援</i>应急点</span>
                        </div>
                    </div>

                    <div class="recovery-time-control" :class="{ 'is-open': networkState === 'recovery' && result }">
                        <button type="button" class="play-toggle-btn" :title="playing ? '暂停回放' : '播放恢复过程'" @click="togglePlayback">
                            {{ playing ? '⏸' : '▶' }}
                        </button>
                        <input v-model.number="playbackDay" type="range" min="0" :max="playbackMaxDay" />
                        <div class="recovery-readout">
                            <strong>第 {{ playbackDay }} / {{ playbackMaxDay }} 天</strong>
                            <em>F {{ pct(timelineStepAtDay?.f) }}</em>
                            <span>N {{ pct(timelineStepAtDay?.n) }}</span>
                            <span>D {{ pct(timelineStepAtDay?.d) }}</span>
                            <span>T {{ pct(timelineStepAtDay?.t) }}</span>
                        </div>
                    </div>

                    <div class="cm-map-bottom-right">
                        <MapTools @zoom-in="mapRef?.zoomIn()" @zoom-out="mapRef?.zoomOut()" @reset="mapRef?.reset()" />
                    </div>

                    <MapAssetCard :asset="cardAsset"
                                  :status="cardAsset?.status || 'PENDING_DATA'"
                                  :subtitle="cardSubtitle"
                                  :basic-facts="cardFacts"
                                  :show-detail-action="false"
                                  :readonly="!result || Number(cardAsset?.dsIndex || 0) === 0"
                                  evaluate-label="查看恢复曲线"
                                  @evaluate="openAssetCurve(cardAsset)"
                                  @close="cardAssetId = null" />
                </section>

                <section class="heavy-bottom-panel resilience-bottom-panel">
                    <div class="resilience-bottom-bar">
                        <div class="bottom-tabs">
                            <button v-for="t in [['curve', '恢复曲线'], ['od', 'OD 走廊影响'], ['gantt', '抢修进度条'], ['logs', '任务日志']]"
                                    :key="t[0]" type="button" :class="{ 'is-active': bottomTab === t[0] }"
                                    @click="bottomTab = t[0]">{{ t[1] }}</button>
                        </div>
                        <div v-if="bottomTab === 'curve' && result" class="curve-mode-switch">
                            <button type="button" :class="{ 'is-active': curveMode === 'network' }"
                                    @click="curveMode = 'network'">全网曲线</button>
                            <button type="button" :class="{ 'is-active': curveMode === 'asset' }"
                                    :disabled="!damagedAssetCurveOptions.length"
                                    @click="curveMode = 'asset'">单座桥隧恢复曲线</button>
                            <select v-if="curveMode === 'asset' && damagedAssetCurveOptions.length"
                                    v-model.number="curveAssetId">
                                <option v-for="a in damagedAssetCurveOptions" :key="a.assetId" :value="Number(a.assetId)">
                                    {{ a.assetName }}（{{ a.damageState }}）
                                </option>
                            </select>
                        </div>
                    </div>

                    <div class="resilience-bottom-body scroll-region">
                        <template v-if="bottomTab === 'curve'">
                            <ResilienceCurveChart v-if="chartTimeline.length"
                                                  :mode="curveMode"
                                                  :timeline="chartTimeline"
                                                  :asset-curve="selectedAssetCurve"
                                                  :horizon-day="DEFAULT_HORIZON_DAY"
                                                  :t90-day="result.t90Day"
                                                  :current-day="activeChartDay" />
                            <p v-else class="empty-tip">完成评估后绘制全网 F / N / D / T 阶梯恢复曲线与单座桥隧两阶段恢复曲线。</p>
                        </template>

                        <div v-else-if="bottomTab === 'od'" class="od-tab-wrap">
                            <div v-if="activeOdList.length" class="od-tab-toolbar">
                                <span>
                                    代表性走廊共 {{ activeOdList.length }} 条 ·
                                    当前可达 {{ activeOdList.filter((o) => o.displayReachable).length }} 条 ·
                                    中断 {{ activeOdList.filter((o) => !o.displayReachable).length }} 条
                                </span>
                                <button type="button" class="od-filter-pill"
                                        :class="{ 'is-active': onlyUnreachableOd }"
                                        @click="onlyUnreachableOd = !onlyUnreachableOd">
                                    仅看中断 OD（{{ activeOdList.filter((o) => !o.displayReachable).length }}）
                                </button>
                            </div>
                            <div v-if="filteredOdList.length" class="od-corridor-grid">
                                <article v-for="o in filteredOdList" :key="o.odDemandId"
                                         class="od-corridor-card"
                                         :class="{
                                             'is-unreachable': !o.displayReachable,
                                             'is-detour': o.displayReachable && Number(o.displayDetour || 1) > 1.02
                                         }">
                                    <div class="od-corridor-main">
                                        <strong>{{ o.originNode }} → {{ o.destinationNode }}</strong>
                                        <small>
                                            正常 {{ (Number(o.baselineTime || 0) / 1000).toFixed(1) }} km ·
                                            当前 {{ o.displayReachable ? (Number(o.displayTime || 0) / 1000).toFixed(1) + ' km' : '阻断' }}
                                        </small>
                                    </div>
                                    <span class="od-status-tag">
                                        {{ o.displayReachable ? `${Number(o.displayDetour || 1).toFixed(2)}×` : '中断' }}
                                    </span>
                                </article>
                            </div>
                            <p v-else class="empty-tip">{{ result ? '当前筛选条件下无中断 OD 走廊。' : '完成韧性评估后展示跨区代表性 OD 走廊影响明细。' }}</p>
                        </div>

                        <div v-else-if="bottomTab === 'gantt'">
                            <template v-if="result?.tasks?.length">
                                <div class="gantt-legend">
                                    <span><i class="g-emerg"></i>应急抢通段（红实→红虚限行开放）</span>
                                    <span><i class="g-perm"></i>永久修复段（完全恢复绿线）</span>
                                </div>
                                <div class="gantt-list">
                                    <div v-for="task in result.tasks" :key="task.assetId" class="gantt-row"
                                         @click="focusAsset(task, true)">
                                        <div class="gantt-asset">
                                            <span>{{ task.assetName }}</span>
                                            <span class="ds-pill" :class="`ds-${task.damageState}`">{{ task.damageState }}</span>
                                        </div>
                                        <span class="gantt-crew">#{{ task.crewId }} 队</span>
                                        <div class="gantt-track"
                                             :title="task.emergencyOpenDay
                                                 ? `第 ${task.startDay} 天开工 → 第 ${task.emergencyOpenDay} 天抢通 → 第 ${task.finishDay} 天完工`
                                                 : `第 ${task.startDay} 天开工 → 第 ${task.finishDay} 天永久完工`">
                                            <span class="gantt-horizon-line"
                                                  :style="{ left: `${Math.min(100, (DEFAULT_HORIZON_DAY / ganttMaxDay) * 100)}%` }"></span>
                                            <span v-if="activeChartDay != null" class="gantt-cursor-line"
                                                  :style="{ left: `${Math.min(100, (activeChartDay / ganttMaxDay) * 100)}%` }"></span>
                                            <div v-if="task.emergencyOpenDay" class="gantt-bar-emerg"
                                                 :style="segmentStyle(task.startDay, task.emergencyOpenDay)"></div>
                                            <div class="gantt-bar-perm"
                                                 :class="{ 'has-emerg': Boolean(task.emergencyOpenDay) }"
                                                 :style="segmentStyle(task.emergencyOpenDay || task.startDay, task.finishDay)"></div>
                                        </div>
                                        <span class="gantt-days">
                                            {{ task.emergencyOpenDay ? `${task.startDay}→${task.emergencyOpenDay}→${task.finishDay}d` : `${task.startDay}→${task.finishDay}d` }}
                                        </span>
                                    </div>
                                </div>
                            </template>
                            <p v-else class="empty-tip">完成韧性评估后展示两阶段施工队甘特进度条。</p>
                        </div>

                        <div v-else class="task-log-list">
                            <div v-for="l in logs" :key="l.time + l.text" class="task-log">
                                <time>{{ l.time }}</time><i></i><span>{{ l.text }}</span>
                            </div>
                        </div>
                    </div>
                </section>
            </section>

            <!-- 右栏：突出综合韧性总评 + 紧凑关键桥隧识别 -->
            <aside class="heavy-column heavy-right-column">
                <section class="tech-panel resilience-summary-panel">
                    <h2 class="tech-panel-title">综合韧性总评</h2>
                    <div class="resilience-score-hero">
                        <div class="resilience-score-main">
                            <span>综合韧性指数（180天均值）</span>
                            <strong>{{ result ? Number(result.resilienceScore || 0).toFixed(1) + ' 分' : '--' }}</strong>
                        </div>
                        <div class="resilience-score-meta">
                            <span class="resilience-level-badge" :class="levelClass(result?.resilienceLevel)">
                                {{ result?.resilienceLevel || '待评估' }}
                            </span>
                            <span class="t90-readout">
                                T90：<b>{{ !result ? '--' : result.t90Reached ? `第 ${result.t90Day} 天` : '未达 90%' }}</b>
                            </span>
                        </div>
                    </div>

                    <div class="ndtf-mini-grid is-prominent">
                        <div class="ndtf-mini-card">
                            <div class="ndtf-mini-head"><i class="ndtf-letter badge-n">N</i><span>路网结构</span></div>
                            <strong>{{ result ? `${pct(result.postN)} → ${pct(result.nAvg)}` : '--' }}</strong>
                            <small>灾后初值 → 过程均值</small>
                        </div>
                        <div class="ndtf-mini-card">
                            <div class="ndtf-mini-head"><i class="ndtf-letter badge-d">D</i><span>路网冗余</span></div>
                            <strong>{{ result ? `${pct(result.postD)} → ${pct(result.dAvg)}` : '--' }}</strong>
                            <small>灾后初值 → 过程均值</small>
                        </div>
                        <div class="ndtf-mini-card">
                            <div class="ndtf-mini-head"><i class="ndtf-letter badge-t">T</i><span>交通服务</span></div>
                            <strong>{{ result ? `${pct(result.postT)} → ${pct(result.tAvg)}` : '--' }}</strong>
                            <small>灾后初值 → 过程均值</small>
                        </div>
                        <div class="ndtf-mini-card">
                            <div class="ndtf-mini-head"><i class="ndtf-letter badge-f">F</i><span>综合功能</span></div>
                            <strong>{{ result ? `${pct(result.postF)} → ${pct(result.fAvg)}` : '--' }}</strong>
                            <small>灾后初值 → 过程均值</small>
                        </div>
                    </div>

                    <div class="resilience-kpi-compact">
                        <span>受损桥隧 <b>{{ result ? `${result.damagedAssetCount}/${result.totalAssetCount}` : '--' }}</b></span>
                        <span>阻断/限行 <b>{{ result ? `${result.blockedRoadCount}/${result.reducedRoadCount}` : '--' }}</b></span>
                        <span>中断 OD <b>{{ result ? `${result.unreachableOdCount}/${result.totalOdCount}` : '--' }}</b></span>
                    </div>

                    <div v-if="comparisonDiff" class="comparison-diff-banner">
                        <strong>{{ comparisonDiff.label }}</strong>
                        <span>
                            韧性分
                            <em :class="comparisonDiff.scoreDiff >= 0 ? 'diff-pos' : 'diff-neg'">
                                {{ comparisonDiff.scoreDiff >= 0 ? '+' : '' }}{{ comparisonDiff.scoreDiff }} 分
                            </em>
                            <template v-if="comparisonDiff.t90Text"> · {{ comparisonDiff.t90Text }}</template>
                        </span>
                    </div>

                    <button type="button" class="primary-run-button resilience-save-btn"
                            :disabled="!result || saveDialog.saving" @click="openSave">
                        保存任务
                    </button>
                </section>

                <section class="tech-panel resilience-bottleneck-panel">
                    <h2 class="tech-panel-title">关键桥隧识别（N-1 测算）</h2>
                    <div v-if="criticalRanking.length" class="bottleneck-list scroll-region">
                        <article v-for="item in criticalRanking" :key="item.assetId"
                                 class="bottleneck-item"
                                 :class="{
                                     'is-critical': Number(item.fDropPct) >= 5 || Number(item.interruptedOdCount) > 0,
                                     'is-warn': Number(item.fDropPct) >= 2 && Number(item.fDropPct) < 5 && Number(item.interruptedOdCount) === 0,
                                     'is-selected': Number(selectedAssetId) === Number(item.assetId)
                                 }"
                                 @click="focusAsset(item)">
                            <div class="bottleneck-head">
                                <strong>#{{ item.rank }} {{ item.assetName }}</strong>
                                <span class="bottleneck-impact">F -{{ Number(item.fDropPct || 0).toFixed(1) }}%</span>
                            </div>
                            <p class="bottleneck-advice">{{ item.advice }}</p>
                        </article>
                    </div>
                    <p v-else class="empty-tip">正在计算全网 N-1 关键桥隧排序…</p>
                </section>
            </aside>
        </main>

        <Teleport to="body">
            <div v-if="saveDialog.open" class="save-task-overlay" @click.self="saveDialog.open = false">
                <div class="save-task-modal">
                    <h3>保存路网韧性评估任务</h3>
                    <label class="field-label">任务名称
                        <input v-model="saveDialog.name" placeholder="例如：主城跨江强震情景-3队韧性评估" @keyup.enter="confirmSave" />
                    </label>
                    <p class="panel-hint">保存后将写入分析任务库并同步更新首页大屏区县与市级韧性雷达图；试算草稿不会覆盖首页数据。</p>
                    <div class="save-task-actions">
                        <button type="button" class="secondary-run-button" :disabled="saveDialog.saving" @click="saveDialog.open = false">取消</button>
                        <button type="button" class="primary-run-button" :disabled="saveDialog.saving || !saveDialog.name?.trim()" @click="confirmSave">
                            {{ saveDialog.saving ? '保存中…' : '确认保存' }}
                        </button>
                    </div>
                </div>
            </div>
        </Teleport>
    </div>
</ScreenShell>
</template>
