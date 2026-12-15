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

const bootstrap = reactive({
    demoScenarios: [],
    disasterTasks: [],
    assets: [],
    recentTasks: [],
    priorities: [
        { value: 'criticality_first', label: '关键通道影响优先' },
        { value: 'duration_asc', label: '短工期优先' },
        { value: 'severity_desc', label: '重损优先' }
    ],
    network: {}
});

const form = reactive({
    scenarioKey: 'demo:demo-central-quake',
    crews: 3,
    startDay: 1,
    horizonDay: 180,
    priority: 'criticality_first'
});

const result = ref(null);
const previousRun = ref(null);
const loading = ref(false);
const networkState = ref('normal'); // 'normal' | 'post' | 'recovery'
const bottomTab = ref('curve');     // 'curve' | 'od' | 'gantt' | 'logs'
const playbackDay = ref(0);
const playing = ref(false);
const onlyUnreachableOd = ref(false);
const base = ref('electronic');
const selectedAssetId = ref(null);
const cardAssetId = ref(null);
const selectedHistoryId = ref('');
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

function togglePlayback() {
    if (!result.value) return;
    if (playing.value) {
        stopPlayback();
        return;
    }
    const maxDay = Number(result.value?.params?.horizonDay || form.horizonDay || 180);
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
            description: task
                ? `联动已保存灾害任务（${task.moduleType || 'DISASTER'} · ${task.riskLevel || '--'}），受损桥隧 ${task.damagedCount ?? 0} 座`
                : '已选择历史灾害任务',
            assets: task?.assets || []
        };
    }
    const demo = bootstrap.demoScenarios.find((d) => d.scenarioId === scenarioId) || bootstrap.demoScenarios[0];
    return demo
        ? { name: demo.name, description: demo.description, assets: demo.assets || [] }
        : { name: '等待情景加载', description: '正在连接后台数据…', assets: [] };
});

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

const timelineStepAtDay = computed(() => {
    const rows = result.value?.timeline || [];
    if (!rows.length) return null;
    if (networkState.value === 'normal') {
        return { day: 0, fs: 1, fd: 1, ft: 1, fr: 1, completedCount: result.value?.tasks?.length || 0, remainingCount: 0 };
    }
    const day = Number(activeDay.value || 0);
    let current = rows[0];
    for (const row of rows) {
        if (Number(row.day || 0) <= day) current = row;
        else break;
    }
    return current;
});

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
            currentDsIndex: 0
        }));
    }
    const day = Number(activeDay.value || 0);
    return assets.map((a) => {
        const ds = Number(a.dsIndex || 0);
        const finishDay = Number(a.finishDay || 0);
        const repaired = ds > 0 && finishDay > 0 && finishDay <= day;
        const effectiveDs = repaired ? 0 : ds;
        const status = effectiveDs >= 3 ? 'BLOCKED' : effectiveDs === 2 ? 'CONDITIONAL' : 'PASS';
        return {
            ...a,
            id: a.assetId,
            status,
            repaired,
            currentDsIndex: effectiveDs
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
    const colorMap = { BLOCKED: '#ff5669', CONDITIONAL: '#efd253', PASS: '#35da87' };
    return Array.from(currentRoadStateById.value.values())
        .filter((r) => Array.isArray(r.points) && r.points.length >= 2)
        .map((r) => ({
            points: r.points,
            style: {
                color: colorMap[r.status] || '#35da87',
                weight: r.status === 'PASS' ? 4.2 : 5.5,
                opacity: 0.94
            }
        }));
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
    const crewText = a.crewId ? `#${a.crewId}队（第${a.startDay}→${a.finishDay}天）` : '';
    return a.repaired
        ? `初始 DS${a.dsIndex} · 已完工恢复（第${a.finishDay}天）`
        : `受损 DS${a.dsIndex} · ${crewText}`;
});

const cardFacts = computed(() => {
    const a = cardAsset.value;
    if (!a || !result.value) return [];
    const etaNow = a.currentDsIndex === 0 ? '100%' : `${Math.round(Number(a.initialEta || 0) * 100)}%`;
    return [
        { label: '当前功能保持 η', value: etaNow },
        { label: '工期 / 完工', value: a.durationDay ? `${a.durationDay}天（第${a.finishDay}天）` : '无需抢修' },
        { label: '关联走廊', value: `${a.affectedOdCount ?? 0} 条` }
    ];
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
    const day = Number(activeDay.value || 0);
    const snapMap = result.value?.odSnapshotsByDay || {};
    const keys = Object.keys(snapMap).map(Number).filter((k) => Number.isFinite(k)).sort((a, b) => a - b);
    let snapKey = keys[0] ?? 0;
    for (const k of keys) {
        if (k <= day) snapKey = k;
        else break;
    }
    const snapById = new Map((snapMap[String(snapKey)] || []).map((s) => [Number(s.odDemandId), s]));
    return baseOds.map((o) => {
        const snap = snapById.get(Number(o.odDemandId));
        if (!snap) {
            return {
                ...o,
                displayReachable: o.reachable,
                displayTime: o.postTime,
                displayDetour: o.detourRatio
            };
        }
        return {
            ...o,
            displayReachable: snap.reachable,
            displayTime: snap.travelTime,
            displayDetour: snap.detourRatio
        };
    });
});

const filteredOdList = computed(() =>
    onlyUnreachableOd.value ? activeOdList.value.filter((o) => !o.displayReachable) : activeOdList.value
);

const ganttMaxDay = computed(() => {
    const h = Number(result.value?.params?.horizonDay || form.horizonDay || 180);
    const full = Number(result.value?.fullCompletionDay || 0);
    return Math.max(h, full, 30);
});

const comparisonDiff = computed(() => {
    if (!result.value || !previousRun.value) return null;
    const prev = previousRun.value;
    const cur = result.value;
    const scoreDiff = Number(cur.resilienceScore || 0) - Number(prev.resilienceScore || 0);
    const postFrDiff = (Number(cur.postFr || 0) - Number(prev.postFr || 0)) * 100;
    let t90Text = '';
    if (cur.t90Day != null && prev.t90Day != null) {
        const d = cur.t90Day - prev.t90Day;
        t90Text = d < 0 ? `T90 缩短 ${Math.abs(d)} 天` : d > 0 ? `T90 延长 ${d} 天` : 'T90 不变';
    } else if (cur.t90Day != null && prev.t90Day == null) {
        t90Text = `窗口内达标（${cur.t90Day}天）`;
    } else if (cur.t90Day == null && prev.t90Day != null) {
        t90Text = '窗口内未达标';
    }
    const notes = [];
    if (cur.params?.crews !== prev.params?.crews) {
        notes.push(`${prev.params?.crews}→${cur.params?.crews} 队`);
    }
    if (cur.params?.priority !== prev.params?.priority) {
        notes.push('切换策略');
    }
    if (cur.params?.horizonDay !== prev.params?.horizonDay) {
        notes.push(`窗口 ${prev.params?.horizonDay}→${cur.params?.horizonDay} 天`);
    }
    if (cur.scenarioId !== prev.scenarioId) {
        notes.push('切换情景');
    }
    return {
        label: notes.length ? `较上次试算（${notes.join(' · ')}）` : '较上次试算',
        scoreDiff: Math.round(scoreDiff * 10) / 10,
        postFrDiff: Math.round(postFrDiff * 10) / 10,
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

function ganttStyle(task) {
    const max = ganttMaxDay.value;
    const left = Math.min(100, Math.max(0, (Number(task.startDay || 0) / max) * 100));
    const right = Math.min(100, Math.max(left + 1.5, (Number(task.finishDay || 0) / max) * 100));
    return {
        left: `${left.toFixed(2)}%`,
        width: `${(right - left).toFixed(2)}%`
    };
}

function focusAsset(asset) {
    const id = asset?.assetId ?? asset?.id;
    if (id == null) return;
    selectedAssetId.value = Number(id);
    cardAssetId.value = Number(id);
    const full = currentAssets.value.find((a) => Number(a.assetId) === Number(id)) || asset;
    if (full?.latitude != null && full?.longitude != null) {
        mapRef.value?.focusGently(full.latitude, full.longitude);
    }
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
        horizonDay: Number(form.horizonDay || 180),
        priority: form.priority
    };
    addLog(`开始韧性试算：${activeScenarioMeta.value.name} · ${payload.crews} 支施工队 · 窗口 ${payload.horizonDay} 天。`);
    try {
        const next = await api('/resilience/evaluate', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
        if (result.value) {
            previousRun.value = result.value;
        }
        result.value = next;
        networkState.value = 'post';
        playbackDay.value = 0;
        const t90Desc = next.t90Reached ? `T90 = ${next.t90Day} 天` : '窗口内未达 90%';
        addLog(`试算完成（${next.computeMs ?? '--'} ms）：动态韧性分 ${Number(next.resilienceScore || 0).toFixed(1)}，初始 FR=${pct(next.postFr)}，${t90Desc}。`);
        ui.toast('路网韧性试算完成', 'success');
    } catch (e) {
        addLog(`试算失败：${e.message}`);
        ui.toast(e.message);
    } finally {
        loading.value = false;
    }
}

function reset() {
    stopPlayback();
    result.value = null;
    previousRun.value = null;
    networkState.value = 'normal';
    playbackDay.value = 0;
    selectedAssetId.value = null;
    cardAssetId.value = null;
    selectedHistoryId.value = '';
    mapRef.value?.reset();
    addLog('已重置本次路网韧性评估。');
}

async function restore(id) {
    if (!id) return;
    stopPlayback();
    try {
        const loaded = await api(`/resilience/tasks/${id}`);
        if (result.value) previousRun.value = result.value;
        result.value = loaded;
        if (loaded.disasterTaskId) {
            form.scenarioKey = `disaster:${loaded.disasterTaskId}`;
        } else if (loaded.scenarioId) {
            form.scenarioKey = `demo:${loaded.scenarioId}`;
        }
        if (loaded.params) {
            form.crews = loaded.params.crews ?? 3;
            form.horizonDay = loaded.params.horizonDay ?? 180;
            form.priority = loaded.params.priority ?? 'criticality_first';
        }
        networkState.value = 'post';
        playbackDay.value = 0;
        addLog(`已恢复历史任务：${loaded.taskName || loaded.taskCode}（韧性分 ${Number(loaded.resilienceScore || 0).toFixed(1)}）。`);
        ui.toast('历史韧性任务已恢复', 'success');
    } catch (e) {
        ui.toast(e.message);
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
                    horizonDay: Number(form.horizonDay || 180),
                    priority: form.priority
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
        const refreshed = await api('/resilience/bootstrap');
        bootstrap.recentTasks = refreshed.recentTasks || [];
        await platform.loadDashboard(true);
        addLog(`任务已落库：${saved.taskName}（${saved.taskCode}），首页大屏韧性指标已同步更新。`);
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
    if (state === 'recovery' && playbackDay.value === 0) {
        playbackDay.value = 0;
    }
}

watch(() => form.scenarioKey, () => {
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
            form.horizonDay = data.defaults.horizonDay ?? 180;
            form.priority = data.defaults.priority ?? 'criticality_first';
            if (data.defaults.scenarioId) {
                form.scenarioKey = `demo:${data.defaults.scenarioId}`;
            }
        }
        await platform.loadMap('regions');
        addLog(`引擎就绪：${bootstrap.network?.assetCount ?? 0} 座在役桥隧 · ${bootstrap.network?.odCount ?? 0} 条跨区代表性 OD 走廊。`);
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
            <!-- 左栏：3 个暗玻面板 -->
            <aside class="heavy-column heavy-left-column">
                <section class="tech-panel resilience-scenario-panel">
                    <h2 class="tech-panel-title">灾后路网情景</h2>
                    <label class="field-label">情景来源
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
                    <div class="scenario-brief">
                        <strong>{{ activeScenarioMeta.name }}</strong>
                        <span>{{ activeScenarioMeta.description }}</span>
                    </div>
                    <div class="scenario-asset-preview scroll-region">
                        <div v-for="a in activeScenarioMeta.assets" :key="a.assetId"
                             class="scenario-asset-chip" @click="focusAsset(a)">
                            <span class="scenario-asset-name">{{ a.assetName }}</span>
                            <span class="ds-pill" :class="`ds-${a.damageState}`">{{ a.damageState }}</span>
                        </div>
                    </div>
                </section>

                <section class="tech-panel resilience-control-panel">
                    <h2 class="tech-panel-title">抢修方案与控制</h2>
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
                    <div class="resilience-param-row">
                        <label class="field-label">抢修策略
                            <select v-model="form.priority">
                                <option v-for="p in bootstrap.priorities" :key="p.value" :value="p.value">
                                    {{ p.label }}
                                </option>
                            </select>
                        </label>
                        <label class="field-label">评价窗口（天）
                            <input v-model.number="form.horizonDay" type="number" min="30" max="720" step="10" />
                        </label>
                    </div>
                    <div class="run-actions">
                        <button type="button" class="primary-run-button" :disabled="loading" @click="run">
                            {{ loading ? '计算中…' : '开始韧性评估' }}
                        </button>
                        <button type="button" class="secondary-run-button" @click="reset">重置</button>
                    </div>
                    <div class="history-restore-row">
                        <select v-model="selectedHistoryId" @change="restore($event.target.value)">
                            <option value="">选择历史任务恢复…</option>
                            <option v-for="t in bootstrap.recentTasks" :key="t.id" :value="t.id">
                                {{ t.taskName }}（{{ t.taskCode }}）
                            </option>
                        </select>
                    </div>
                </section>

                <section class="tech-panel resilience-queue-panel">
                    <h2 class="tech-panel-title">抢修排程队列</h2>
                    <div v-if="result?.tasks?.length" class="repair-queue-list scroll-region">
                        <article v-for="task in result.tasks" :key="task.assetId"
                                 class="repair-queue-item"
                                 :class="[`ds-${task.damageState}`, { 'is-selected': Number(selectedAssetId) === Number(task.assetId) }]"
                                 @click="focusAsset(task)">
                            <div class="repair-queue-top">
                                <strong>{{ task.rank }}. {{ task.assetName }}</strong>
                                <span class="ds-pill" :class="`ds-${task.damageState}`">{{ task.damageState }}</span>
                            </div>
                            <div class="repair-queue-meta">
                                <span class="crew-badge">#{{ task.crewId }} 施工队</span>
                                <span>第 {{ task.startDay }} → {{ task.finishDay }} 天（{{ task.durationDay }}d）</span>
                            </div>
                            <span v-if="task.statusAtHorizon !== 'completed'" class="after-horizon-tag">
                                {{ task.statusAtHorizon === 'in_progress' ? '窗口内施工中（跨越评价窗口）' : '窗口后排队待修' }}
                            </span>
                        </article>
                    </div>
                    <p v-else class="empty-tip">点击「开始韧性评估」后生成分队抢修时序。</p>
                </section>
            </aside>

            <!-- 中栏：地图 + 恢复回放 + 4 页签底栏 -->
            <section class="heavy-column heavy-center-column">
                <section class="heavy-map-panel resilience-map-panel">
                    <TransportMap ref="mapRef"
                                  :regions="mapData.regions"
                                  :roads="mapData.roads"
                                  :road-results="currentRoadResults"
                                  :routes="mapRoadOverlays"
                                  :auto-fit-routes="false"
                                  :assets="currentAssets"
                                  :selected-asset-id="selectedAssetId"
                                  :default-base="base"
                                  :default-layer-visibility="{ regions: false, roads: false, assets: true }"
                                  :center="[29.56, 106.56]"
                                  :zoom="10"
                                  @asset-click="focusAsset($event)"
                                  @map-click="cardAssetId = null" />

                    <div class="cm-map-top">
                        <div class="cm-map-top-center">
                            <div class="resilience-state-switch" role="tablist" aria-label="路网阶段切换">
                                <button type="button" :class="{ 'is-active': networkState === 'normal' }"
                                        @click="switchState('normal')">正常状态</button>
                                <button type="button" :disabled="!result" :class="{ 'is-active': networkState === 'post' }"
                                        @click="switchState('post')">灾后初始</button>
                                <button type="button" :disabled="!result" :class="{ 'is-active': networkState === 'recovery' }"
                                        @click="switchState('recovery')">恢复过程</button>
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
                            <span><i class="l-normal"></i>正常 / 已修复</span>
                            <span><i class="l-reduced"></i>降效通行</span>
                            <span><i class="l-blocked"></i>阻断封闭</span>
                        </div>
                    </div>

                    <div class="recovery-time-control" :class="{ 'is-open': networkState === 'recovery' && result }">
                        <button type="button" class="play-toggle-btn" :title="playing ? '暂停回放' : '播放恢复过程'" @click="togglePlayback">
                            {{ playing ? '⏸' : '▶' }}
                        </button>
                        <input v-model.number="playbackDay" type="range" min="0"
                               :max="Number(result?.params?.horizonDay || form.horizonDay || 180)" />
                        <div class="recovery-readout">
                            <strong>第 {{ playbackDay }} / {{ result?.params?.horizonDay || form.horizonDay }} 天</strong>
                            <em>FR(t) {{ pct(timelineStepAtDay?.fr) }}</em>
                            <span>已修 {{ timelineStepAtDay?.completedCount ?? 0 }}/{{ result?.tasks?.length ?? 0 }} 座</span>
                        </div>
                    </div>

                    <div class="cm-map-bottom-right">
                        <MapTools @zoom-in="mapRef?.zoomIn()" @zoom-out="mapRef?.zoomOut()" @reset="mapRef?.reset()" />
                    </div>

                    <MapAssetCard :asset="cardAsset"
                                  :status="cardAsset?.status || 'PENDING_DATA'"
                                  :subtitle="cardSubtitle"
                                  :basic-facts="cardFacts"
                                  :readonly="true"
                                  @close="cardAssetId = null" />
                </section>

                <section class="heavy-bottom-panel resilience-bottom-panel">
                    <div class="bottom-tabs">
                        <button v-for="t in [['curve', '动态恢复曲线'], ['od', 'OD 走廊影响'], ['gantt', '抢修甘特清单'], ['logs', '任务日志']]"
                                :key="t[0]" type="button" :class="{ 'is-active': bottomTab === t[0] }"
                                @click="bottomTab = t[0]">{{ t[1] }}</button>
                    </div>

                    <div class="resilience-bottom-body scroll-region">
                        <template v-if="bottomTab === 'curve'">
                            <ResilienceCurveChart v-if="result?.timeline?.length"
                                                  :timeline="result.timeline"
                                                  :horizon-day="Number(result.params?.horizonDay || form.horizonDay)"
                                                  :t90-day="result.t90Day"
                                                  :current-day="activeChartDay" />
                            <p v-else class="empty-tip">完成韧性评估后，绘制全网 FR / FS / FD / FT 动态恢复阶梯曲线与 T90 标记。</p>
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

                        <div v-else-if="bottomTab === 'gantt'" class="gantt-list">
                            <template v-if="result?.tasks?.length">
                                <div v-for="task in result.tasks" :key="task.assetId" class="gantt-row" @click="focusAsset(task)">
                                    <div class="gantt-asset">
                                        <span>{{ task.assetName }}</span>
                                        <span class="ds-pill" :class="`ds-${task.damageState}`">{{ task.damageState }}</span>
                                    </div>
                                    <span class="gantt-crew">#{{ task.crewId }} 队</span>
                                    <div class="gantt-track" :title="`第 ${task.startDay} 至 ${task.finishDay} 天（共 ${task.durationDay} 天）`">
                                        <span class="gantt-horizon-line"
                                              :style="{ left: `${Math.min(100, (Number(result.params?.horizonDay || 180) / ganttMaxDay) * 100)}%` }"></span>
                                        <span v-if="activeChartDay != null" class="gantt-cursor-line"
                                              :style="{ left: `${Math.min(100, (activeChartDay / ganttMaxDay) * 100)}%` }"></span>
                                        <div class="gantt-bar" :class="`ds-${task.damageState}`" :style="ganttStyle(task)"></div>
                                    </div>
                                    <span class="gantt-days">{{ task.startDay }}–{{ task.finishDay }} d</span>
                                </div>
                            </template>
                            <p v-else class="empty-tip">完成韧性评估后展示施工队甘特排程。</p>
                        </div>

                        <div v-else class="task-log-list">
                            <div v-for="l in logs" :key="l.time + l.text" class="task-log">
                                <time>{{ l.time }}</time><i></i><span>{{ l.text }}</span>
                            </div>
                        </div>
                    </div>
                </section>
            </section>

            <!-- 右栏：综合总评、方案对比差值、瓶颈与建议 -->
            <aside class="heavy-column heavy-right-column">
                <section class="tech-panel resilience-summary-panel">
                    <h2 class="tech-panel-title">综合韧性总评</h2>
                    <div class="resilience-score-hero">
                        <div class="resilience-score-main">
                            <span>动态韧性指数（{{ result?.params?.horizonDay || form.horizonDay }}天均值）</span>
                            <strong>{{ result ? Number(result.resilienceScore || 0).toFixed(1) + ' 分' : '--' }}</strong>
                        </div>
                        <div class="resilience-score-meta">
                            <span class="resilience-level-badge" :class="levelClass(result?.resilienceLevel)">
                                {{ result?.resilienceLevel || '待评估' }}
                            </span>
                            <span class="t90-readout">
                                T90：<b>{{ !result ? '--' : result.t90Reached ? `第 ${result.t90Day} 天` : '窗口内未达标' }}</b>
                            </span>
                        </div>
                    </div>

                    <div class="resilience-kpi-grid">
                        <div><span>灾后初始 FR(0)</span><strong>{{ result ? pct(result.postFr) : '--' }}</strong></div>
                        <div><span>交通可达率</span><strong>{{ result ? pct(result.postAccessibilityRate) : '--' }}</strong></div>
                        <div><span>受损桥隧</span><strong>{{ result ? `${result.damagedAssetCount} / ${result.totalAssetCount} 座` : '--' }}</strong></div>
                        <div><span>阻断 / 降效路</span><strong>{{ result ? `${result.blockedRoadCount} / ${result.reducedRoadCount} 条` : '--' }}</strong></div>
                    </div>

                    <div v-if="comparisonDiff" class="comparison-diff-banner">
                        <strong>{{ comparisonDiff.label }}</strong>
                        <span>
                            韧性分
                            <em :class="comparisonDiff.scoreDiff >= 0 ? 'diff-pos' : 'diff-neg'">
                                {{ comparisonDiff.scoreDiff >= 0 ? '+' : '' }}{{ comparisonDiff.scoreDiff }} 分
                            </em>
                            · 初始 FR
                            <em :class="comparisonDiff.postFrDiff >= 0 ? 'diff-pos' : 'diff-neg'">
                                {{ comparisonDiff.postFrDiff >= 0 ? '+' : '' }}{{ comparisonDiff.postFrDiff }}%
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
                    <h2 class="tech-panel-title">关键瓶颈与抢修建议</h2>
                    <div v-if="result?.bottlenecks?.length" class="bottleneck-list scroll-region">
                        <article v-for="item in result.bottlenecks" :key="item.assetId"
                                 class="bottleneck-item"
                                 :class="[`ds-${item.damageState}`, { 'is-selected': Number(selectedAssetId) === Number(item.assetId) }]"
                                 @click="focusAsset(item)">
                            <div class="bottleneck-head">
                                <strong>{{ item.assetName }}</strong>
                                <span class="bottleneck-impact">
                                    {{ item.restoredOdCount > 0 ? `恢复 ${item.restoredOdCount} 组 OD` : `FR +${Number(item.frGainPct || 0).toFixed(1)}%` }}
                                </span>
                            </div>
                            <p class="bottleneck-advice">{{ item.damageState }} · {{ item.advice }}</p>
                        </article>
                    </div>
                    <p v-else class="empty-tip">完成评估后输出单设施抢修收益排序与关键瓶颈建议。</p>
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
                    <p class="panel-hint">保存后将写入分析任务库并同步更新全平台区县与市级韧性指标；试算草稿不会自动覆盖首页数据。</p>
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
