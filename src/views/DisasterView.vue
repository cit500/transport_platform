<script setup>
import MapTools from '../components/command/MapTools.vue';
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { storeToRefs } from 'pinia';
import ScreenShell from '../components/command/ScreenShell.vue';
import CommandHeader from '../components/command/CommandHeader.vue';
import TransportMap from '../components/TransportMap.vue';
import { useMapPanelResize } from '../composables/useMapPanelResize.js';
import HazardSourcePanel from '../components/disaster/HazardSourcePanel.vue';
import AssetEvaluatePanel from '../components/disaster/AssetEvaluatePanel.vue';
import RiskDetailPanel from '../components/disaster/RiskDetailPanel.vue';
import AssetDetailModal from '../components/AssetDetailModal.vue';
import DisasterEvaluateModal from '../components/disaster/DisasterEvaluateModal.vue';
import MapAssetCard from '../components/MapAssetCard.vue';
import FragilityCurveChart from '../components/disaster/FragilityCurveChart.vue';
import { adminApi, api } from '../services/api.js';
import { passabilityLabel } from '../constants/assetDictionary.js';
import { buildAssetFacts } from '../utils/assetFacts.js';
import { usePlatformStore, useUiStore } from '../stores/platform.js';

const platform = usePlatformStore();
const ui = useUiStore();
const route = useRoute();
const router = useRouter();
const { mapData } = storeToRefs(platform);

const mode = ref(route.query.type === 'debris' ? 'DEBRIS_FLOW' : 'EARTHQUAKE');
const bootstrap = reactive({ regions: [], assets: [], assetCount: 0, models: { EARTHQUAKE: [], DEBRIS_FLOW: [] } });

const form = reactive({ longitude: 106.55, latitude: 29.56, pgaG: 0.20 });
const parsedRecord = ref(null);
const debrisContext = reactive({});
const pickMode = ref('');

const allowResearch = reactive({ BRIDGE: false, TUNNEL: true });
const bridgeResultsMap = ref({});
const tunnelResultsMap = ref({});
const bridgeMeta = ref(null);
const tunnelMeta = ref(null);
const bridgeLoading = ref(false);
const tunnelLoading = ref(false);
const evalModalAssetId = ref(null);
const evalModalError = ref('');

const selectedAssetId = ref(null);
const modalAssetId = ref(null);
const cardAssetId = ref(null);
const assetDetailCache = reactive({});
const curves = ref([]);
const curveModel = ref(null);
const bottom = ref('result');
const logs = ref([]);
const mapRef = ref();
const saveDialog = reactive({ open: false, name: '', saving: false });

// ------------------------------------------------------------------ 地图图层
const baseType = ref('satellite');            // 卫星 / 电子，不提供无底图模式
const regionLabels = ref(false);              // 区县名称标签（默认关闭，保持原视图）
const overlays = reactive({ regions: true, roads: true, assets: true });

function setBaseLayer(name) {
    if (!['satellite', 'electronic'].includes(name)) return;
    baseType.value = name;
    mapRef.value?.setBase(name);
}
function setOverlay(name, checked) {
    if (name === 'labels') { regionLabels.value = checked; return; }
    overlays[name] = checked;
    mapRef.value?.toggleLayer(name, checked);
}
// 复位 = 聚焦当前灾害源（震中/泥石流源），比回到固定初始视图更符合本页语义
function focusHazard() {
    if (form.latitude == null || form.longitude == null) return;
    mapRef.value?.focus(form.latitude, form.longitude, 9);
}

// 地图区与底部指标栏之间的可拖拽分隔
const centerCol = ref();
const { bottomHeight, maxHeight, startResize, resizeBottom } = useMapPanelResize(centerCol, mapRef, 176);

const hazardLabel = computed(() => (mode.value === 'EARTHQUAKE' ? '地震' : '泥石流'));
const DS_TEXT = ['基本完好', '轻微损伤', '中等损伤', '严重损伤', '毁坏'];
const DS_COLORS = ['#829BAA', '#668AA0', '#52768F', '#405D79', '#314760'];

function haversineKm(lat1, lon1, lat2, lon2) {
    if ([lat1, lon1, lat2, lon2].some((v) => v == null || !Number.isFinite(Number(v)))) return null;
    const toRad = (deg) => (Number(deg) * Math.PI) / 180;
    const dLat = toRad(Number(lat2) - Number(lat1));
    const dLon = toRad(Number(lon2) - Number(lon1));
    const a = Math.sin(dLat / 2) ** 2
        + Math.cos(toRad(Number(lat1))) * Math.cos(toRad(Number(lat2))) * Math.sin(dLon / 2) ** 2;
    return Math.round(2 * 6371.0 * Math.asin(Math.min(1, Math.sqrt(a))) * 100) / 100;
}

const assetsWithDistance = computed(() =>
    (bootstrap.assets || []).map((a) => ({
        ...a,
        distanceKm: haversineKm(form.latitude, form.longitude, a.latitude, a.longitude)
    })).sort((a, b) => (a.distanceKm ?? 1e9) - (b.distanceKm ?? 1e9) || Number(a.assetId) - Number(b.assetId))
);
const bridgeItems = computed(() => assetsWithDistance.value.filter((a) => a.assetType === 'BRIDGE'));
const tunnelItems = computed(() => assetsWithDistance.value.filter((a) => a.assetType === 'TUNNEL'));

function buildGroupResult(meta, resultsObj) {
    const assets = Object.values(resultsObj || {});
    if (!assets.length) return null;
    let evaluated = 0, pending = 0, affectedBridge = 0, affectedTunnel = 0;
    let damageSum = 0, imSum = 0, imMax = 0;
    const dist = [0, 0, 0, 0, 0];
    for (const a of assets) {
        const im = Number(a.imValue || 0);
        imSum += im;
        imMax = Math.max(imMax, im);
        if (a.damageState === 'PENDING_DATA') { pending++; continue; }
        evaluated++;
        const ds = Number(String(a.damageState || 'DS0').replace('DS', '')) || 0;
        if (ds >= 0 && ds <= 4) dist[ds]++;
        damageSum += Number(a.damageProbability || 0) / 100;
        if (ds >= 1) { if (a.assetType === 'TUNNEL') affectedTunnel++; else affectedBridge++; }
    }
    const avg = evaluated ? damageSum / evaluated : 0;
    const ratio = assets.length ? (affectedBridge + affectedTunnel) / assets.length : 0;
    const riskScore = Math.round((0.5 * avg + 0.5 * ratio) * 10000) / 100;
    const damageDistribution = [0, 1, 2, 3, 4].map((i) => ({ name: `DS${i}`, value: dist[i] }));
    damageDistribution.push({ name: 'PENDING_DATA', value: pending });
    return {
        ...(meta || {}),
        assets,
        evaluatedCount: evaluated,
        pendingCount: pending,
        affectedBridgeCount: affectedBridge,
        affectedTunnelCount: affectedTunnel,
        maxIntensity: Math.round(imMax * 1e6) / 1e6,
        avgIntensity: Math.round((imSum / assets.length) * 1e6) / 1e6,
        riskScore,
        riskLevel: riskScore >= 60 ? '高风险' : riskScore >= 30 ? '中风险' : '低风险',
        damageDistribution
    };
}

const bridgeResult = computed(() => buildGroupResult(bridgeMeta.value, bridgeResultsMap.value));
const tunnelResult = computed(() => buildGroupResult(tunnelMeta.value, tunnelResultsMap.value));

const mergedAssets = computed(() => [
    ...(bridgeResult.value?.assets || []),
    ...(tunnelResult.value?.assets || [])
]);
const primaryResult = computed(() => {
    if (bridgeResult.value?.assets?.length) return bridgeResult.value;
    if (tunnelResult.value?.assets?.length) return tunnelResult.value;
    return bridgeResult.value || tunnelResult.value;
});
const selectedAsset = computed(() =>
    mergedAssets.value.find((a) => Number(a.assetId) === Number(selectedAssetId.value)) || null);
const currentIm = computed(() => selectedAsset.value?.imValue ?? null);

function modelHintFor(assetType) {
    const list = bootstrap.models?.[mode.value] || [];
    const hit = list.find((m) => m.asset_type === assetType) || list[0];
    if (!hit) return '';
    return `${hit.asset_name || hit.model_id}（${hit.model_id} · ${hit.model_version}，${
        hit.status === 'PLATFORM_DEFAULT' ? '平台预设待标定' : hit.status}）`;
}

// ------------------------------------------------------------------ 地图浮卡、详情与评估弹窗
const cardAsset = computed(() => {
    if (cardAssetId.value == null) return null;
    const base = assetsWithDistance.value.find((a) => Number(a.assetId) === Number(cardAssetId.value));
    const res = mergedAssets.value.find((a) => Number(a.assetId) === Number(cardAssetId.value));
    if (!base && !res) return null;
    return { ...(base || {}), ...(res || {}), id: Number(cardAssetId.value), assetId: Number(cardAssetId.value) };
});
const cardBasicFacts = computed(() => cardAsset.value
    ? buildAssetFacts(cardAsset.value, assetDetailCache[String(cardAsset.value.assetId)])
    : []);
const modalAssetBase = computed(() =>
    assetsWithDistance.value.find((a) => Number(a.assetId) === Number(modalAssetId.value)) || null);
const modalAssetResult = computed(() =>
    mergedAssets.value.find((a) => Number(a.assetId) === Number(modalAssetId.value)) || null);
const modalModelHint = computed(() =>
    modelHintFor(modalAssetResult.value?.assetType || modalAssetBase.value?.assetType));

const evalModalAsset = computed(() =>
    assetsWithDistance.value.find((a) => Number(a.assetId) === Number(evalModalAssetId.value)) || null);
const evalModalResult = computed(() =>
    mergedAssets.value.find((a) => Number(a.assetId) === Number(evalModalAssetId.value)) || null);
const evalModalModelHint = computed(() => modelHintFor(evalModalAsset.value?.assetType));
const evalModalParams = computed(() => ({
    longitude: form.longitude,
    latitude: form.latitude,
    pgaG: form.pgaG,
    groundMotionName: parsedRecord.value?.filename || '',
    debrisContext: { ...debrisContext },
    allowResearch: evalModalAsset.value ? allowResearch[evalModalAsset.value.assetType] : false
}));

function inspectAsset(target) {
    const id = typeof target === 'object' ? (target?.assetId ?? target?.id) : target;
    if (id == null) return;
    modalAssetId.value = Number(id);
}

function openEvalModal(target) {
    const id = typeof target === 'object' ? (target?.assetId ?? target?.id) : target;
    if (id == null) return;
    evalModalError.value = '';
    evalModalAssetId.value = Number(id);
    modalAssetId.value = null;
}

const mergedSummary = computed(() => {
    const assets = mergedAssets.value;
    if (!assets.length) return null;
    let evaluated = 0, pending = 0, affected = 0, damageSum = 0;
    for (const a of assets) {
        if (a.damageState === 'PENDING_DATA') { pending++; continue; }
        evaluated++;
        damageSum += Number(a.damageProbability || 0) / 100;
        if (a.damageState && a.damageState !== 'DS0') affected++;
    }
    const avg = evaluated ? damageSum / evaluated : 0;
    const ratio = assets.length ? affected / assets.length : 0;
    const score = Math.round((0.5 * avg + 0.5 * ratio) * 10000) / 100;
    const times = [bridgeResult.value?.evaluatedAt, tunnelResult.value?.evaluatedAt].filter(Boolean);
    return {
        evaluated,
        pending,
        bridgeCount: assets.filter((a) => a.assetType === 'BRIDGE').length,
        tunnelCount: assets.filter((a) => a.assetType === 'TUNNEL').length,
        score,
        level: score >= 60 ? '高风险' : score >= 30 ? '中风险' : '低风险',
        evaluatedAt: times.length ? times[times.length - 1] : null
    };
});

// 地图始终全显全库在役桥隧；未评估呈 PENDING_DATA 灰，已评估按通行状态着色
const mapAssets = computed(() => {
    const resultMap = new Map(mergedAssets.value.map((a) => [Number(a.assetId), a]));
    return assetsWithDistance.value.map((a) => {
        const result = resultMap.get(Number(a.assetId));
        return {
            id: a.assetId,
            assetId: a.assetId,
            assetCode: a.assetCode,
            assetName: a.assetName,
            assetType: a.assetType,
            longitude: a.longitude,
            latitude: a.latitude,
            distanceKm: a.distanceKm,
            status: result?.passabilityStatus || 'PENDING_DATA',
            damageState: result?.damageState
        };
    });
});

const epicenter = computed(() => {
    if (form.longitude == null || form.latitude == null) return null;
    const rings = mode.value === 'EARTHQUAKE'
        ? [10, 25, 50]
        : (primaryResult.value?.influenceRadiusKm ? [primaryResult.value.influenceRadiusKm] : [10]);
    return { longitude: form.longitude, latitude: form.latitude, ringsKm: rings, label: hazardLabel.value + '源' };
});

const dsRows = computed(() => {
    const states = selectedAsset.value?.stateProbabilities;
    if (!states) return [];
    return [0, 1, 2, 3, 4].map((i) => ({
        label: `DS${i}`, text: DS_TEXT[i], color: DS_COLORS[i],
        value: Number(states[`DS${i}`] ?? 0)
    }));
});
const exceedRows = computed(() => {
    const ex = selectedAsset.value?.exceedanceProbabilities;
    if (!ex) return [];
    return [1, 2, 3, 4].map((i) => ({ label: `P(≥DS${i})`, value: Number(ex[`DS${i}`] ?? 0) * 100 }));
});

const derivation = computed(() => {
    const primary = primaryResult.value;
    if (!primary) return [];
    const rows = [];
    if (mode.value === 'EARTHQUAKE') {
        rows.push(['强度来源', primary.imMode === 'GROUND_MOTION' ? '上传地震动记录解析 PGA' : '输入统一 PGA']);
        rows.push(['PGA', `${Number(primary.pgaG || 0).toFixed(4)} g`]);
        if (primary.groundMotion) {
            rows.push(['地震动记录', `${primary.groundMotion.filename} · ${primary.groundMotion.npts} 点 · 持时 ${Number(primary.groundMotion.durationS || 0).toFixed(1)} s`]);
        }
        rows.push(['震中坐标', `${primary.sourceLongitude}, ${primary.sourceLatitude}`]);
    } else {
        const s = primary.summaryJson || {};
        rows.push(['清水峰值流量', `${Number(s.clearWaterPeakFlowM3s || 0).toFixed(2)} m³/s`]);
        rows.push(['泥石流峰值流量', `${Number(s.debrisPeakFlowM3s || 0).toFixed(2)} m³/s`]);
        rows.push(['概化沟宽', `${Number(s.channelWidthM || 0).toFixed(2)} m`]);
        rows.push(['流速 / 流深', `${Number(s.flowVelocityMs || 0).toFixed(2)} m/s / ${Number(s.flowDepthM || 0).toFixed(2)} m`]);
        rows.push(['强度指标 I（桥梁）', Number(s.intensityBridge || 0).toFixed(3)]);
        rows.push(['强度指标 I（隧道）', Number(s.intensityTunnel || 0).toFixed(3)]);
        rows.push(['影响半径', `${primary.influenceRadiusKm} km（${primary.influenceRadiusAuto ? '自动推导' : '显式指定'}）`]);
        rows.push(['发生概率', `${(Number(primary.occurrenceProbability || 0) * 100).toFixed(1)} %`]);
    }
    const summary = mergedSummary.value;
    if (summary) {
        rows.push(['参与桥梁', `${summary.bridgeCount} 处`]);
        rows.push(['参与隧道', `${summary.tunnelCount} 处`]);
        rows.push(['待补数据', `${summary.pending} 处`]);
    }
    return rows;
});

function addLog(text) {
    logs.value.unshift({ time: new Date().toLocaleTimeString('zh-CN', { hour12: false }), text });
}

// ------------------------------------------------------------------ 地图交互

async function focusAndShowCard(target) {
    const id = typeof target === 'object' ? Number(target?.assetId ?? target?.id) : Number(target);
    if (!Number.isFinite(id)) return;
    cardAssetId.value = id;
    selectedAssetId.value = id;
    const base = assetsWithDistance.value.find((a) => Number(a.assetId) === id)
        || (typeof target === 'object' ? target : null);
    if (base?.latitude != null && base?.longitude != null) {
        mapRef.value?.focusGently(base.latitude, base.longitude);
    }
    if (!assetDetailCache[String(id)]) {
        try { assetDetailCache[String(id)] = await adminApi(`/assets/${id}`); } catch { /* 静默降级 */ }
    }
}

function onMapClick(point) {
    if (pickMode.value === 'epicenter') {
        form.longitude = Number(point.longitude.toFixed(4));
        form.latitude = Number(point.latitude.toFixed(4));
        pickMode.value = '';
        addLog(`已选取${hazardLabel.value}源：${form.longitude}, ${form.latitude}`);
        return;
    }
    if (!pickMode.value) cardAssetId.value = null;
}

function onAssetClick(asset) {
    focusAndShowCard(asset);
}

// ------------------------------------------------------------------ 评估（单设施 & 批量）

function buildPayload(type, assetIds) {
    const payload = {
        hazardType: mode.value,
        longitude: form.longitude,
        latitude: form.latitude,
        assetIds,
        allowResearch: allowResearch[type]
    };
    if (mode.value === 'EARTHQUAKE') {
        payload.pgaG = form.pgaG;
        if (parsedRecord.value) {
            payload.groundMotion = {
                filename: parsedRecord.value.filename,
                content: parsedRecord.value.__content,
                unit: parsedRecord.value.unit,
                dt: parsedRecord.value.dt
            };
        }
    } else if (Object.keys(debrisContext).length) {
        payload.debrisContext = { ...debrisContext };
    }
    return payload;
}

function extractMeta(result) {
    const meta = { ...result };
    delete meta.assets;
    delete meta.damageDistribution;
    return meta;
}

async function evaluateSingle(asset) {
    const id = Number(asset?.assetId ?? asset?.id);
    const type = asset?.assetType;
    if (!Number.isFinite(id) || !['BRIDGE', 'TUNNEL'].includes(type)) return;
    const loadingRef = type === 'BRIDGE' ? bridgeLoading : tunnelLoading;
    const mapRefObj = type === 'BRIDGE' ? bridgeResultsMap : tunnelResultsMap;
    const metaRefObj = type === 'BRIDGE' ? bridgeMeta : tunnelMeta;
    loadingRef.value = true;
    evalModalError.value = '';
    try {
        const result = await api('/disaster/evaluate', {
            method: 'POST',
            body: JSON.stringify(buildPayload(type, [id]))
        });
        const assessed = (result.assets || [])[0];
        if (assessed) {
            mapRefObj.value = { ...mapRefObj.value, [String(id)]: assessed };
            metaRefObj.value = extractMeta(result);
            selectedAssetId.value = id;
            addLog(`${assessed.assetName} ${hazardLabel.value}评估完成：${assessed.damageState} · ${passabilityLabel(assessed.passabilityStatus)}。`);
            ui.toast(`${assessed.assetName} 评估完成`, 'success');
        }
    } catch (e) {
        evalModalError.value = e.message;
        addLog(`单设施评估失败（${asset.assetName || id}）：${e.message}`);
        ui.toast(e.message);
    } finally {
        loadingRef.value = false;
    }
}

async function runBatchEvaluate(type) {
    const items = type === 'BRIDGE' ? bridgeItems.value : tunnelItems.value;
    const ids = items.map((a) => Number(a.assetId));
    if (!ids.length) return;
    const loadingRef = type === 'BRIDGE' ? bridgeLoading : tunnelLoading;
    const mapRefObj = type === 'BRIDGE' ? bridgeResultsMap : tunnelResultsMap;
    const metaRefObj = type === 'BRIDGE' ? bridgeMeta : tunnelMeta;
    loadingRef.value = true;
    addLog(`正在批量计算全部 ${ids.length} 处${type === 'BRIDGE' ? '桥梁' : '隧道'}的${hazardLabel.value}损伤概率。`);
    try {
        const result = await api('/disaster/evaluate', {
            method: 'POST',
            body: JSON.stringify(buildPayload(type, ids))
        });
        const nextMap = {};
        for (const item of result.assets || []) {
            nextMap[String(item.assetId)] = item;
        }
        mapRefObj.value = nextMap;
        metaRefObj.value = extractMeta(result);
        if (!selectedAsset.value) {
            const first = (result.assets || []).find((a) => a.damageState !== 'PENDING_DATA') || (result.assets || [])[0];
            if (first) selectedAssetId.value = Number(first.assetId);
        }
        addLog(`${type === 'BRIDGE' ? '桥梁' : '隧道'}批量评估完成（共 ${ids.length} 处）：风险 ${result.riskLevel}（${result.riskScore} 分），待补数据 ${result.pendingCount} 处。`);
        ui.toast(`${type === 'BRIDGE' ? '桥梁' : '隧道'}批量评估完成`, 'success');
    } catch (e) {
        addLog('批量评估失败：' + e.message);
        ui.toast(e.message);
    } finally {
        loadingRef.value = false;
    }
}

// ------------------------------------------------------------------ 曲线联动

async function loadCurves(modelId) {
    if (!modelId) { curves.value = []; curveModel.value = null; return; }
    try {
        const data = await api(`/disaster/models/${modelId}/curves?points=401`);
        curves.value = data.curves || [];
        curveModel.value = data.model || null;
    } catch (e) {
        curves.value = [];
        curveModel.value = null;
        addLog('曲线加载失败：' + e.message);
    }
}

watch(() => selectedAsset.value?.modelId, (id) => loadCurves(id));

// ------------------------------------------------------------------ 保存

function buildInputSnapshot() {
    const input = {
        hazardType: mode.value,
        longitude: form.longitude,
        latitude: form.latitude,
        allowResearchBridge: allowResearch.BRIDGE,
        allowResearchTunnel: allowResearch.TUNNEL
    };
    if (mode.value === 'EARTHQUAKE') {
        input.pgaG = form.pgaG;
        if (parsedRecord.value) {
            input.groundMotion = {
                filename: parsedRecord.value.filename, format: parsedRecord.value.format,
                npts: parsedRecord.value.npts, durationS: parsedRecord.value.durationS,
                pgaG: parsedRecord.value.pgaG, unit: parsedRecord.value.unit
            };
        }
    } else if (Object.keys(debrisContext).length) {
        input.debrisContext = { ...debrisContext };
    }
    return input;
}

function openSave() {
    const now = new Date();
    const stamp = `${String(now.getMonth() + 1).padStart(2, '0')}${String(now.getDate()).padStart(2, '0')}`;
    saveDialog.name = `${hazardLabel.value}风险评估任务-${stamp}`;
    saveDialog.open = true;
}

function closeSave() {
    if (!saveDialog.saving) saveDialog.open = false;
}

async function confirmSave() {
    if (!saveDialog.name?.trim() || !mergedAssets.value.length) return;
    saveDialog.saving = true;
    try {
        const saved = await api('/disaster/save', {
            method: 'POST',
            body: JSON.stringify({
                taskName: saveDialog.name.trim(),
                hazardType: mode.value,
                input: buildInputSnapshot(),
                bridgeResult: bridgeResult.value,
                tunnelResult: tunnelResult.value
            })
        });
        platform.rememberTask('disaster', {
            id: saved.id, taskCode: saved.taskCode, taskName: saved.taskName,
            moduleType: mode.value, status: 'SUCCESS'
        });
        await platform.loadDashboard(true);
        addLog(`任务已保存：${saved.taskName}（${saved.taskCode}）。`);
        ui.toast('评估任务已保存', 'success');
        saveDialog.open = false;
    } catch (e) {
        addLog('保存失败：' + e.message);
        ui.toast(e.message);
    } finally {
        saveDialog.saving = false;
    }
}

// ------------------------------------------------------------------ 模式切换、参数变更清草稿与初始化

let suppressParamClear = false;

function clearAllDrafts(reason) {
    bridgeResultsMap.value = {};
    tunnelResultsMap.value = {};
    bridgeMeta.value = null;
    tunnelMeta.value = null;
    selectedAssetId.value = null;
    curves.value = [];
    curveModel.value = null;
    evalModalError.value = '';
    if (reason) addLog(reason);
}

function clearGroupDraft(type, reason) {
    const mapRefObj = type === 'BRIDGE' ? bridgeResultsMap : tunnelResultsMap;
    const metaRefObj = type === 'BRIDGE' ? bridgeMeta : tunnelMeta;
    if (!Object.keys(mapRefObj.value).length) return;
    const currentId = selectedAssetId.value;
    if (currentId != null && mapRefObj.value[String(currentId)]) {
        selectedAssetId.value = null;
        curves.value = [];
        curveModel.value = null;
    }
    mapRefObj.value = {};
    metaRefObj.value = null;
    evalModalError.value = '';
    if (reason) addLog(reason);
}

function resetWorkspace() {
    clearAllDrafts();
    modalAssetId.value = null;
    cardAssetId.value = null;
    evalModalAssetId.value = null;
    pickMode.value = '';
    bottom.value = 'result';
}

watch(mode, (value) => {
    suppressParamClear = true;
    resetWorkspace();
    form.longitude = value === 'EARTHQUAKE' ? 106.55 : 107.76;
    form.latitude = value === 'EARTHQUAKE' ? 29.56 : 29.33;
    parsedRecord.value = null;
    router.replace({ name: 'disaster', query: { type: value === 'EARTHQUAKE' ? 'earthquake' : 'debris' } });
    suppressParamClear = false;
}, { flush: 'sync' });

watch(
    [() => form.longitude, () => form.latitude, () => form.pgaG, () => parsedRecord.value, () => JSON.stringify(debrisContext)],
    () => {
        if (!suppressParamClear && mergedAssets.value.length) {
            clearAllDrafts('灾害源或计算参数已变化，已清空旧评估草稿。');
        }
    }
);

watch(() => allowResearch.BRIDGE, () => {
    if (!suppressParamClear) clearGroupDraft('BRIDGE', '桥梁参考模型开关已变化，已清空桥梁旧评估草稿。');
});
watch(() => allowResearch.TUNNEL, () => {
    if (!suppressParamClear) clearGroupDraft('TUNNEL', '隧道参考模型开关已变化，已清空隧道旧评估草稿。');
});

onMounted(async () => {
    try {
        const data = await api('/disaster/bootstrap');
        Object.assign(bootstrap, data);
        await Promise.all([platform.loadMap('regions'), platform.loadMap('roads')]);
        addLog(`已加载 ${bootstrap.assetCount || 0} 处桥隧设施，按距灾害源距离由近到远排列。`);
    } catch (e) {
        ui.toast('灾害评估后台尚未连接');
        addLog(e.message);
    }
});
</script>

<template>
<ScreenShell @resized="mapRef?.resize()">
<div class="disaster-workbench">
    <CommandHeader />

    <main class="heavy-main disaster-main">
        <aside class="heavy-column heavy-left-column">
            <HazardSourcePanel :mode="mode" :longitude="form.longitude" :latitude="form.latitude"
                               :pga-g="form.pgaG" :parsed="parsedRecord" :context="debrisContext"
                               :picking="pickMode === 'epicenter'"
                               @update:mode="mode = $event" @update:longitude="form.longitude = $event"
                               @update:latitude="form.latitude = $event" @update:pga-g="form.pgaG = $event"
                               @parsed="parsedRecord = $event"
                               @update:context="Object.assign(debrisContext, $event)"
                               @pick="pickMode = pickMode === 'epicenter' ? '' : 'epicenter'" />

            <AssetEvaluatePanel asset-type="BRIDGE" :items="bridgeItems"
                                :results-map="bridgeResultsMap" :selected-asset-id="cardAssetId ?? selectedAssetId"
                                :allow-research="allowResearch.BRIDGE" :loading="bridgeLoading"
                                @update:allow-research="allowResearch.BRIDGE = $event"
                                @batch-run="runBatchEvaluate('BRIDGE')"
                                @select="focusAndShowCard"
                                @evaluate="openEvalModal" />

            <AssetEvaluatePanel asset-type="TUNNEL" :items="tunnelItems"
                                :results-map="tunnelResultsMap" :selected-asset-id="cardAssetId ?? selectedAssetId"
                                :allow-research="allowResearch.TUNNEL" :loading="tunnelLoading"
                                @update:allow-research="allowResearch.TUNNEL = $event"
                                @batch-run="runBatchEvaluate('TUNNEL')"
                                @select="focusAndShowCard"
                                @evaluate="openEvalModal" />
        </aside>

        <section ref="centerCol" class="heavy-center-column">
            <section class="heavy-map-panel disaster-map-panel">
                <TransportMap ref="mapRef" :regions="mapData.regions" :roads="mapData.roads"
                              :assets="mapAssets" :epicenter="epicenter"
                              :pick-mode="pickMode" :selected-asset-id="cardAssetId ?? selectedAssetId"
                              :interactive-regions="false" :outline-regions="true"
                              :region-indicator="''" :show-region-labels="regionLabels"
                              @map-click="onMapClick" @asset-click="onAssetClick" />
                <div class="map-grid-overlay"></div>
                <div v-if="pickMode" class="cm-map-top">
                    <div class="cm-map-top-center">
                        <div class="map-pick-banner">
                            {{ `在地图上点击选取${hazardLabel}源位置` }}
                            <button class="text-action" @click="pickMode = ''">取消</button>
                        </div>
                    </div>
                </div>
                <div class="cm-map-bottom-left">
                    <div class="cm-switcher-bar">
                        <div class="cm-pill-group" role="radiogroup" aria-label="底图切换">
                            <button v-for="modeItem in [['satellite', '卫星地图'], ['electronic', '电子地图']]"
                                    :key="modeItem[0]" type="button" role="radio" class="cm-pill-btn"
                                    :class="{ 'is-active': baseType === modeItem[0] }"
                                    :aria-checked="baseType === modeItem[0]"
                                    @click="setBaseLayer(modeItem[0])">{{ modeItem[1] }}</button>
                        </div>
                        <div class="cm-pill-group" aria-label="业务图层开关">
                            <button type="button" class="cm-pill-btn" :class="{ 'is-active': overlays.roads }"
                                    :aria-pressed="overlays.roads" @click="setOverlay('roads', !overlays.roads)">背景路网</button>
                            <button type="button" class="cm-pill-btn" :class="{ 'is-active': overlays.assets }"
                                    :aria-pressed="overlays.assets" @click="setOverlay('assets', !overlays.assets)">桥隧标记</button>
                            <button type="button" class="cm-pill-btn" :class="{ 'is-active': overlays.regions }"
                                    :aria-pressed="overlays.regions" @click="setOverlay('regions', !overlays.regions)">区县边界</button>
                            <button type="button" class="cm-pill-btn" :class="{ 'is-active': regionLabels }"
                                    :aria-pressed="regionLabels" @click="setOverlay('labels', !regionLabels)">区名</button>
                        </div>
                    </div>
                </div>
                <div class="cm-map-bottom-center">
                    <div class="cm-map-legend" aria-label="桥隧通行状态图例">
                        <span class="map-legend-item"><i class="legend-pass" style="background:#2dd496"></i>可通行</span>
                        <span class="map-legend-item"><i class="legend-conditional" style="background:#f59e42"></i>条件通行</span>
                        <span class="map-legend-item"><i class="legend-blocked" style="background:#f45d6d"></i>禁止通行</span>
                        <span class="map-legend-item"><i class="legend-pending" style="background:#7696b3"></i>待核查</span>
                    </div>
                </div>
                <div class="cm-map-bottom-right">
                    <MapTools @zoom-in="mapRef?.zoomIn()" @zoom-out="mapRef?.zoomOut()" @reset="focusHazard" hazard />
                </div>
                <MapAssetCard :asset="cardAsset"
                              :status="cardAsset?.passabilityStatus || 'PENDING_DATA'"
                              :subtitle="`距灾害源 ${cardAsset?.distanceKm != null ? Number(cardAsset.distanceKm).toFixed(1) + ' km' : '--'} · ${cardAsset?.damageState || '未评估'}`"
                              :basic-facts="cardBasicFacts"
                              :show-detail-action="false"
                              :evaluate-label="`${hazardLabel}评估`"
                              :evaluating="cardAsset?.assetType === 'TUNNEL' ? tunnelLoading : bridgeLoading"
                              @evaluate="openEvalModal(cardAsset)"
                              @close="cardAssetId = null" />
            </section>

            <div class="disaster-y-resizer" role="separator" aria-label="调整地图与指标栏高度" aria-orientation="horizontal" tabindex="0"
                 :aria-valuenow="Math.round(bottomHeight)" :aria-valuemin="120" :aria-valuemax="Math.round(maxHeight)"
                 title="拖动调整地图与指标栏高度" @pointerdown="startResize" @keydown.up.prevent="resizeBottom(20)" @keydown.down.prevent="resizeBottom(-20)" style="touch-action:none">
                <i></i><i></i><i></i>
            </div>

            <section class="heavy-bottom-panel" :style="{ height: bottomHeight + 'px' }">
                <div class="bottom-tabs">
                    <button v-for="t in [['result', '评估结果'], ['derivation', '推演过程'], ['logs', '任务日志']]"
                            :key="t[0]" :class="{ 'is-active': bottom === t[0] }" @click="bottom = t[0]">{{ t[1] }}</button>
                </div>

                <div v-if="bottom === 'result'" class="assessment-result-row">
                    <div class="curve-panel">
                        <p v-if="!selectedAsset" class="empty-tip">完成评估后，点击地图设施或右侧结果列表切换查看该设施的易损性曲线。</p>
                        <template v-else>
                            <p class="curve-caption">
                                {{ selectedAsset.assetName }} · {{ selectedAsset.modelName }} · 强度指标 {{ selectedAsset.imType }}（{{ curveModel?.imUnit || 'g' }}）
                            </p>
                            <FragilityCurveChart :curves="curves" :current-im="currentIm" :unit="curveModel?.imUnit || 'g'" />
                        </template>
                    </div>
                    <aside class="ds-legend">
                        <template v-if="selectedAsset?.stateProbabilities">
                            <h3>损伤概率</h3>
                            <div v-for="row in dsRows" :key="row.label" class="ds-legend-row">
                                <span class="ds-legend-color" :style="{ background: row.color }"></span>
                                <span class="ds-legend-label">{{ row.label }} {{ row.text }}</span>
                                <strong>{{ (row.value * 100).toFixed(1) }}%</strong>
                            </div>
                            <p v-if="selectedAsset.extrapolated" class="extrapolated-tag">当前 IM 超出模型验证范围，结果为外推</p>
                            <div class="ds-legend-exceed">
                                <span v-for="row in exceedRows" :key="row.label">{{ row.label }} = {{ row.value.toFixed(1) }}%</span>
                            </div>
                        </template>
                        <p v-else class="empty-tip">--</p>
                    </aside>
                </div>

                <div v-else-if="bottom === 'derivation'" class="derivation-flow">
                    <p v-if="!derivation.length" class="empty-tip">完成评估后展示计算过程。</p>
                    <div v-for="d in derivation" :key="d[0]" class="derivation-item">
                        <span>{{ d[0] }}</span><strong>{{ d[1] }}</strong>
                    </div>
                </div>

                <div v-else class="task-log-list">
                    <div v-for="l in logs" :key="l.time + l.text" class="task-log">
                        <time>{{ l.time }}</time><i></i><span>{{ l.text }}</span>
                    </div>
                </div>
            </section>
        </section>

        <aside class="heavy-column heavy-right-column">
            <section class="tech-panel disaster-summary-panel">
                <h2 class="tech-panel-title">{{ hazardLabel }}影响摘要</h2>
                <div class="disaster-risk-orbit" :data-risk="mergedSummary?.level || 'idle'">
                    <span>综合风险</span>
                    <strong>{{ mergedSummary?.level || '等待评估' }}</strong>
                    <small>{{ mergedSummary ? mergedSummary.score.toFixed(1) + '分' : '--' }}</small>
                </div>
                <div class="summary-metric-grid">
                    <div><span>{{ hazardLabel }}源</span><strong>{{ form.longitude }}, {{ form.latitude }}</strong></div>
                    <div v-if="mode === 'EARTHQUAKE'">
                        <span>PGA(g)</span>
                        <strong>{{ primaryResult ? Number(primaryResult.pgaG || 0).toFixed(3) : Number(form.pgaG || 0).toFixed(3) }}</strong>
                    </div>
                    <div v-else>
                        <span>发生概率</span>
                        <strong>{{ primaryResult ? (Number(primaryResult.occurrenceProbability || 0) * 100).toFixed(1) : '--' }}</strong>
                    </div>
                    <div><span>评估桥梁</span><strong>{{ mergedSummary?.bridgeCount ?? 0 }}</strong></div>
                    <div><span>评估隧道</span><strong>{{ mergedSummary?.tunnelCount ?? 0 }}</strong></div>
                </div>
                <div class="summary-rows">
                    <div><span>评估时间</span><strong>{{ mergedSummary?.evaluatedAt || '--' }}</strong></div>
                </div>
                <button class="primary-run-button" :disabled="!mergedAssets.length || saveDialog.saving" @click="openSave">
                    保存任务
                </button>
            </section>

            <RiskDetailPanel :assets="mergedAssets" :selected-asset-id="selectedAssetId"
                             :hazard-label="hazardLabel"
                             @select="focusAndShowCard($event)"
                             @inspect="inspectAsset($event)" />
        </aside>
    </main>

    <AssetDetailModal :asset-id="modalAssetId" mode="disaster"
                      :disaster-result="modalAssetResult"
                      :distance-km="modalAssetBase?.distanceKm"
                      :hazard-label="hazardLabel"
                      :model-hint="modalModelHint"
                      :show-evaluate-action="true"
                      @evaluate="openEvalModal($event)"
                      @close="modalAssetId = null" />

    <DisasterEvaluateModal :open="evalModalAssetId != null"
                           :asset="evalModalAsset"
                           :result="evalModalResult"
                           :hazard-label="hazardLabel"
                           :mode="mode"
                           :hazard-params="evalModalParams"
                           :model-hint="evalModalModelHint"
                           :evaluating="evalModalAsset?.assetType === 'TUNNEL' ? tunnelLoading : bridgeLoading"
                           :error="evalModalError"
                           @evaluate="evaluateSingle($event)"
                           @close="evalModalAssetId = null" />

    <Teleport to="body">
        <div v-if="saveDialog.open" class="save-task-overlay" @click.self="closeSave">
            <div class="save-task-modal">
                <h3>保存评估任务</h3>
                <label class="field-label">任务名称
                    <input v-model="saveDialog.name" placeholder="例如：重庆中心城区地震评估" @keyup.enter="confirmSave" />
                </label>
                <p class="panel-hint">将保存 {{ mergedAssets.length }} 处设施的本{{ hazardLabel }}评估结果，保存前结果不会写入数据库。</p>
                <div class="save-task-actions">
                    <button class="secondary-run-button" :disabled="saveDialog.saving" @click="closeSave">取消</button>
                    <button class="primary-run-button" :disabled="saveDialog.saving || !saveDialog.name?.trim()" @click="confirmSave">
                        {{ saveDialog.saving ? '保存中…' : '确认保存' }}
                    </button>
                </div>
            </div>
        </div>
    </Teleport>
</div>
</ScreenShell>
</template>
