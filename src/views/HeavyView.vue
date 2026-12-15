<script setup>
defineOptions({ name: 'HeavyView' });
import MapTools from '../components/command/MapTools.vue';
import { computed, nextTick, onActivated, onMounted, reactive, ref, watch } from 'vue';
import { storeToRefs } from 'pinia';
import ScreenShell from '../components/command/ScreenShell.vue';
import CommandHeader from '../components/command/CommandHeader.vue';
import TransportMap from '../components/TransportMap.vue';
import VehicleProfileDialog from '../components/VehicleProfileDialog.vue';
import HeavyAssessmentDialog from '../components/HeavyAssessmentDialog.vue';
import MapAssetCard from '../components/MapAssetCard.vue';
import AssetDetailModal from '../components/AssetDetailModal.vue';
import { useMapPanelResize } from '../composables/useMapPanelResize.js';
import { useVehicleProfiles } from '../composables/useVehicleProfiles.js';
import { adminApi, api } from '../services/api.js';
import { PASSABILITY, statusLabel, vehicleSnapshot } from '../services/heavyAssessment.js';
import { searchLocalPlaces } from '../constants/chongqingPlaces.js';
import { buildAssetFacts } from '../utils/assetFacts.js';
import { usePlatformStore } from '../stores/platform.js';
import '../styles/route-planning.css';

const platform = usePlatformStore();
const { mapData } = storeToRefs(platform);
const form = reactive({ originLongitude: '', originLatitude: '', destinationLongitude: '', destinationLatitude: '' });
const placeQuery = reactive({ origin: '', destination: '' });
const placeOptions = reactive({ origin: [], destination: [] });
const activePlaceField = ref('');
let placeBlurTimer = null;
const placeTimers = { origin: null, destination: null };
const result = ref(null), loading = ref(false), error = ref(''), mapError = ref('');
const pickMode = ref(''), mapRef = ref(), logs = ref([]);
const centerCol = ref(), bottomTab = ref('summary'), bottomTabsRef = ref(null), bottomInnerRef = ref(null);
const { bottomHeight, maxHeight, startResize, resizeBottom, setBottomHeight } = useMapPanelResize(centerCol, mapRef, 142);
const statusFilter = ref('ALL');
const { profiles, selectedId:vehicleProfileId, selectedProfile:vehicle, error:vehicleError, save:saveVehicleProfile } = useVehicleProfiles();
const vehicleDialogOpen = ref(false);
const assessmentDialogOpen = ref(false), assessmentAsset = ref(null), assessments = ref({});
const cardAssetId = ref(null), detailAssetId = ref(null);
const assetDetailCache = reactive({});
const batchLoading = ref(false);
const continuityResult = ref(null), continuityLoading = ref(false), continuityAvoidedAssets = ref([]), continuityNotice = ref('');
const assessmentTab = ref('overview');
const newScenarioId = () => 'route-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2,12);
const scenarioId = ref(newScenarioId());
const selectedAssessment = computed(() => selectedAsset.value == null ? null : assessments.value[String(selectedAsset.value)]);
const selectedFacility = computed(() => result.value?.assets?.find(a => String(a.id)===String(selectedAsset.value)) || null);
function assessmentOf(asset) { return assessments.value[String(asset.id)]; }
function effectiveStatus(asset) { return assessmentOf(asset)?.effectiveStatus || 'PENDING_DATA'; }
function openAssessment(asset) {
    if(loading.value)return;
    const id = asset.id ?? asset.assetId;
    const normalized = routeAssets.value.find(a => String(a.id) === String(id)) || { ...asset, id };
    selectedAsset.value=id; cardAssetId.value=id; detailAssetId.value=null; assessmentTab.value='detail';
    assessmentAsset.value=normalized; assessmentDialogOpen.value=true;
}
function saveAssessment(saved) {
    assessments.value={...assessments.value,[String(saved.assetId)]:saved};
    addLog('已保存 '+saved.asset.assetName+'：'+statusLabel(saved.effectiveStatus)+'，记录 #'+saved.savedAssessmentId);
}
function invalidateAssessment(id) {
    const next={...assessments.value}; delete next[String(id)]; assessments.value=next;
    addLog('设施档案已变化，原评估结论已失效，请重新评估');
}
watch(() => JSON.stringify(vehicleSnapshot(vehicle.value)), () => {
    if(Object.keys(assessments.value).length)addLog('车辆参数已变化，沿线原结论已失效；已保存历史仍保留在数据库');
    assessments.value={}; statusFilter.value='ALL'; scenarioId.value=newScenarioId(); assessmentDialogOpen.value=false;
    clearContinuityPlan();
});
function editVehicle() { vehicleError.value=''; vehicleDialogOpen.value=true; }
function saveVehicle(profile) {
    if (saveVehicleProfile(profile)) { vehicleDialogOpen.value=false; addLog('车辆参数方案已保存到本机：'+vehicle.value.profileName); }
}
const statusOptions = computed(() => PASSABILITY.map(status => ({...status,
    count:(result.value?.assets||[]).filter(a=>effectiveStatus(a)===status.key).length
})));
const filteredAssets = computed(() => (result.value?.assets||[]).filter(a=>statusFilter.value==='ALL'||effectiveStatus(a)===statusFilter.value));
const base = ref('electronic'), selectedAsset = ref(null);
const blockedRouteAssets = computed(() =>
    (result.value?.assets || []).filter(a => ['BLOCKED', 'CONDITIONAL'].includes(effectiveStatus(a)))
);
const continuityDeltaKm = computed(() => {
    if (!continuityResult.value?.reachable || !result.value?.reachable) return null;
    return Number(continuityResult.value.distanceKm) - Number(result.value.distanceKm);
});
const routeAssets = computed(() => {
    const merged = new Map();
    for (const a of (result.value?.assets || [])) {
        merged.set(String(a.id), {
            ...a, latitude: a.focusLatitude, longitude: a.focusLongitude, status: effectiveStatus(a),
            statusLabel: statusLabel(effectiveStatus(a))
        });
    }
    if (continuityResult.value?.reachable) {
        for (const a of (continuityResult.value.assets || [])) {
            if (!merged.has(String(a.id))) {
                merged.set(String(a.id), {
                    ...a, latitude: a.focusLatitude, longitude: a.focusLongitude, status: effectiveStatus(a),
                    statusLabel: statusLabel(effectiveStatus(a))
                });
            }
        }
    }
    return [...merged.values()];
});
const cardAsset = computed(() => routeAssets.value.find(a => String(a.id) === String(cardAssetId.value)) || null);
const cardBasicFacts = computed(() => cardAsset.value ? buildAssetFacts(cardAsset.value, assetDetailCache[String(cardAsset.value.id)]) : []);
const detailHeavyAssessment = computed(() => detailAssetId.value == null ? null : (assessments.value[String(detailAssetId.value)] || null));
const format = (value, digits = 0) => value == null ? '—' : Number(value).toLocaleString('zh-CN', { maximumFractionDigits: digits });
const mapAssetPropsById = computed(() => new Map(
    (mapData.value.assets?.features || []).map((f) => [Number(f.properties?.id), f.properties || {}])
));
function assetConstraints(asset) {
    const cached = assetDetailCache[String(asset.id)]?.detail || {};
    const fallback = mapAssetPropsById.value.get(Number(asset.id)) || {};
    if (asset.assetType === 'TUNNEL') {
        const vClr = asset.verticalClearanceM ?? cached.vertical_clearance_m ?? fallback.verticalClearanceM;
        const hClr = asset.horizontalClearanceM ?? cached.horizontal_clearance_m ?? fallback.horizontalClearanceM;
        return [
            { label: '净高', value: vClr != null ? `${Number(vClr).toFixed(1)} m` : '—' },
            { label: '净宽', value: hClr != null ? `${Number(hClr).toFixed(1)} m` : '—' }
        ];
    }
    const loadTon = asset.designLoadTon ?? cached.design_load_ton ?? fallback.designLoadTon;
    const deckW = asset.deckWidthM ?? cached.deck_width_m ?? fallback.deckWidthM;
    return [
        { label: '限载', value: loadTon != null ? `${Number(loadTon).toFixed(0)} t` : '—' },
        { label: '桥面宽', value: deckW != null ? `${Number(deckW).toFixed(1)} m` : '—' }
    ];
}
const groups = computed(() => [
    { name: '沿线桥梁', type: 'BRIDGE', items: filteredAssets.value.filter(a => a.assetType === 'BRIDGE') },
    { name: '沿线隧道', type: 'TUNNEL', items: filteredAssets.value.filter(a => a.assetType === 'TUNNEL') }
]);
function validPoint(prefix) {
    const lon = form[prefix + 'Longitude'], lat = form[prefix + 'Latitude'];
    return lon !== '' && lat !== '' && Number.isFinite(Number(lon)) && Number.isFinite(Number(lat))
        && Math.abs(Number(lon)) <= 180 && Math.abs(Number(lat)) <= 90;
}
const endpoints = computed(() => ['origin', 'destination'].filter(validPoint).map(prefix => ({
    longitude: Number(form[prefix + 'Longitude']), latitude: Number(form[prefix + 'Latitude']),
    node: result.value?.[prefix]?.node, role: prefix
})));
const canPlan = computed(() => validPoint('origin') && validPoint('destination'));
function addLog(text) { logs.value.unshift({ id: Date.now() + Math.random(), time: new Date().toLocaleTimeString('zh-CN', { hour12: false }), text }); logs.value = logs.value.slice(0, 30); }
const routePaths = computed(() => {
    const segs = result.value?.segments || [];
    if (!result.value?.reachable || !segs.length) return [];
    if (continuityResult.value?.reachable && (continuityResult.value.segments || []).length) {
        return [
            ...segs.flatMap(segment => [
                { points: segment.points, style: { color: '#0b192c', weight: 6, opacity: .55, lineCap: 'round', lineJoin: 'round' } },
                { points: segment.points, style: { color: '#ff7b54', weight: 3.5, dashArray: '8 6', opacity: .92, lineCap: 'round', lineJoin: 'round' } }
            ]),
            ...(continuityResult.value.segments || []).flatMap(segment => [
                { points: segment.points, style: { color: '#04182b', weight: 10, opacity: .92, lineCap: 'round', lineJoin: 'round' } },
                { points: segment.points, style: { color: '#22c55e', weight: 5.5, opacity: 1, lineCap: 'round', lineJoin: 'round' } }
            ])
        ];
    }
    return segs.flatMap(segment => [
        { points: segment.points, style: { color: '#04182b', weight: 10, opacity: .92, lineCap: 'round', lineJoin: 'round' } },
        { points: segment.points, style: { color: '#00d4ff', weight: 5.5, opacity: 1, lineCap: 'round', lineJoin: 'round' } }
    ]);
});
const zeroRouteNotice = computed(() =>
    result.value && (!result.value.reachable || result.value.status === 'SAME_NODE') ? result.value.message : ''
);
function clearContinuityPlan() {
    continuityResult.value = null;
    continuityAvoidedAssets.value = [];
    continuityNotice.value = '';
}
function clearResult() {
    result.value=null; error.value=''; selectedAsset.value=null; cardAssetId.value=null; detailAssetId.value=null; statusFilter.value='ALL';
    continuityResult.value=null; continuityAvoidedAssets.value=[]; continuityNotice.value='';
    assessmentDialogOpen.value=false;
}
watch(() => Object.values(form), clearResult, { flush: 'sync' });
function togglePick(target) { if (!loading.value) pickMode.value = pickMode.value === target ? '' : target; }
function onMapClick(point) {
    if (loading.value) return;
    if (!pickMode.value) { cardAssetId.value = null; return; }
    const prefix = pickMode.value;
    form[prefix + 'Longitude'] = Number(point.longitude.toFixed(7));
    form[prefix + 'Latitude'] = Number(point.latitude.toFixed(7));
    placeQuery[prefix] = '';
    pickMode.value = '';
    addLog((prefix === 'origin' ? '起点' : '终点') + '已从地图选取');
}
async function fetchPlaceOptions(field, q) {
    try {
        const res = await api(`/heavy/places?q=${encodeURIComponent(q || '')}&limit=10`);
        if (Array.isArray(res?.items)) {
            placeOptions[field] = res.items;
            return;
        }
    } catch {
        // 后台未重启或临时不可用时降级为本机地标+已加载区县/桥隧检索
    }
    placeOptions[field] = searchLocalPlaces(q, { regions: mapData.value.regions, assets: mapData.value.assets }, 10);
}
function openPlaceSearch(field) {
    clearTimeout(placeBlurTimer);
    activePlaceField.value = field;
    fetchPlaceOptions(field, placeQuery[field]);
}
function onPlaceInput(field) {
    clearTimeout(placeTimers[field]);
    activePlaceField.value = field;
    const text = placeQuery[field];
    placeTimers[field] = setTimeout(() => fetchPlaceOptions(field, text), 160);
}
function closePlaceSearchDelayed() {
    clearTimeout(placeBlurTimer);
    placeBlurTimer = setTimeout(() => { activePlaceField.value = ''; }, 160);
}
function selectPlace(field, option) {
    if (!option) return;
    clearTimeout(placeBlurTimer);
    form[field + 'Longitude'] = Number(Number(option.longitude).toFixed(6));
    form[field + 'Latitude'] = Number(Number(option.latitude).toFixed(6));
    placeQuery[field] = option.name;
    activePlaceField.value = '';
    mapRef.value?.focusGently(Number(option.latitude), Number(option.longitude));
    addLog(`${field === 'origin' ? '起点' : '终点'}已定位：${option.name}`);
}
function pickFirstPlace(field) {
    const first = placeOptions[field]?.[0];
    if (first) selectPlace(field, first);
}
function swap() {
    const { originLongitude, originLatitude } = form;
    const origText = placeQuery.origin;
    form.originLongitude = form.destinationLongitude; form.originLatitude = form.destinationLatitude;
    form.destinationLongitude = originLongitude; form.destinationLatitude = originLatitude;
    placeQuery.origin = placeQuery.destination;
    placeQuery.destination = origText;
}
function reset() {
    Object.keys(form).forEach(key => { form[key] = ''; });
    placeQuery.origin = ''; placeQuery.destination = '';
    activePlaceField.value = '';
    clearResult(); assessments.value={}; scenarioId.value=newScenarioId(); pickMode.value = ''; mapRef.value?.reset(); addLog('已清空起终点与规划结果');
}
async function run() {
    if (!canPlan.value || loading.value) return;
    loading.value = true; pickMode.value = ''; clearResult();
    addLog('读取数据库路网，匹配最近节点并计算最短路径');
    try {
        const planned = await api('/heavy/plan', { method: 'POST', body: JSON.stringify(Object.fromEntries(Object.entries(form).map(([key, value]) => [key, Number(value)]))) });
        const candidates=(planned.assets||[]).map(a=>assessmentOf(a)).filter(Boolean);
        if(candidates.length) {
            try {
                const checked=await api('/heavy/assessment-validations',{method:'POST',body:JSON.stringify({
                    scenarioId:scenarioId.value,vehicle:vehicleSnapshot(vehicle.value),savedAssessmentIds:candidates.map(a=>a.savedAssessmentId)
                })});
                const valid=new Set(checked.validAssessmentIds.map(String)), next={...assessments.value};
                candidates.forEach(a=>{if(!valid.has(String(a.savedAssessmentId)))delete next[String(a.assetId)];});
                assessments.value=next;
            } catch(e) { assessments.value={}; addLog('旧评估结果未能核对，沿线设施需重新评估：'+e.message); }
        }
        result.value=planned;
        prefetchAssetDetails(planned.assets);
        if (result.value.status === 'SAME_NODE') mapRef.value?.focus(result.value.origin.node.latitude, result.value.origin.node.longitude, 13);
        addLog(result.value.message + '；服务端 ' + format(result.value.timings.totalMs, 1) + ' ms');
    } catch (e) { error.value = e.message; addLog('规划失败：' + e.message); }
    finally { loading.value = false; }
}
async function runBatchAssess() {
    const allAssets = result.value?.assets || [];
    if (!allAssets.length || loading.value || batchLoading.value) return;
    const unevaluated = allAssets.filter(a => !assessmentOf(a));
    const targets = unevaluated.length
        ? unevaluated
        : allAssets.filter(a => {
            const saved = assessmentOf(a);
            return saved && saved.source !== 'MANUAL_OVERRIDE' && saved.source !== 'MANUAL_SIMULATION';
        });
    if (!targets.length) {
        addLog('沿线设施均已完成评估。');
        return;
    }
    batchLoading.value = true;
    try {
        const res = await api('/heavy/assets/batch-assess', {
            method: 'POST',
            body: JSON.stringify({
                scenarioId: scenarioId.value,
                vehicle: vehicleSnapshot(vehicle.value),
                assetIds: targets.map(a => Number(a.id))
            })
        });
        const next = { ...assessments.value };
        const counts = { PASS: 0, CONDITIONAL: 0, BLOCKED: 0, PENDING_DATA: 0 };
        for (const item of (res.items || [])) {
            next[String(item.assetId)] = item;
            counts[item.effectiveStatus] = (counts[item.effectiveStatus] || 0) + 1;
        }
        assessments.value = next;
        continuityResult.value = null;
        continuityAvoidedAssets.value = [];
        continuityNotice.value = '';
        addLog(`一键批量评估完成（${res.count || 0} 处）：可通行 ${counts.PASS}、条件通行 ${counts.CONDITIONAL}、禁止通行 ${counts.BLOCKED}、待核查 ${counts.PENDING_DATA}。`);
    } catch (e) {
        addLog('批量评估失败：' + e.message);
        error.value = e.message;
    } finally {
        batchLoading.value = false;
    }
}
async function runContinuityPlan() {
    if (!result.value?.reachable || loading.value || batchLoading.value || continuityLoading.value) return;
    const blocked = blockedRouteAssets.value;
    if (!blocked.length) {
        const hasUnevaluated = (result.value.assets || []).some(a => !assessmentOf(a));
        continuityResult.value = null;
        continuityAvoidedAssets.value = [];
        continuityNotice.value = hasUnevaluated
            ? '沿线尚有未评估桥隧，请先执行「一键批量评估」完成判定。'
            : '当前最短路径沿线无禁止通行或条件通行设施，原路径即可通行，无需绕行。';
        addLog(continuityNotice.value);
        return;
    }
    continuityLoading.value = true;
    continuityNotice.value = '';
    const avoided = blocked.map(a => ({ id: a.id, assetName: a.assetName, assetCode: a.assetCode }));
    try {
        const coords = Object.fromEntries(Object.entries(form).map(([key, value]) => [key, Number(value)]));
        const planned = await api('/heavy/plan', {
            method: 'POST',
            body: JSON.stringify({ ...coords, disabledAssetIds: avoided.map(a => Number(a.id)) })
        });
        continuityAvoidedAssets.value = avoided;
        continuityResult.value = planned;
        prefetchAssetDetails(planned.assets);
        if (planned.reachable) {
            const delta = Number(planned.distanceKm) - Number(result.value.distanceKm);
            continuityNotice.value = `已避开 ${avoided.length} 处不可通行设施，绕行里程 ${format(planned.distanceKm, 3)} km（+${format(delta, 3)} km）。`;
            addLog(continuityNotice.value);
        } else {
            continuityNotice.value = planned.message || '避开不可通行设施后起点与终点不连通。';
            addLog(continuityNotice.value);
        }
    } catch (e) {
        continuityNotice.value = '保通路径规划失败：' + e.message;
        addLog(continuityNotice.value);
    } finally {
        continuityLoading.value = false;
    }
}
async function prefetchAssetDetails(list = []) {
    const missing = (list || [])
        .filter((a) => a && a.id != null && !assetDetailCache[String(a.id)]
            && a.designLoadTon == null && a.verticalClearanceM == null)
        .map((a) => Number(a.id));
    if (!missing.length) return;
    await Promise.allSettled(missing.map(async (id) => {
        try {
            assetDetailCache[String(id)] = await adminApi(`/assets/${id}`);
        } catch { /* 静默降级 */ }
    }));
}
async function focusAsset(asset) {
    const id = asset.id ?? asset.assetId;
    selectedAsset.value = id; cardAssetId.value = id; assessmentTab.value = 'detail';
    mapRef.value?.focusGently(asset.focusLatitude, asset.focusLongitude);
    if (!assetDetailCache[String(id)]) {
        try { assetDetailCache[String(id)] = await adminApi(`/assets/${id}`); } catch { /* 静默降级 */ }
    }
}
function setBase(value) { base.value = value; mapRef.value?.setBase(value); }
async function autoFitBottomPanel() {
    await nextTick();
    if (!bottomInnerRef.value) return;
    const tabsH = bottomTabsRef.value?.offsetHeight || 38;
    const innerH = bottomInnerRef.value.offsetHeight || 0;
    const cap = bottomTab.value === 'logs' ? 220 : Math.min(maxHeight.value || 420, 360);
    const target = Math.max(128, Math.min(cap, Math.ceil(tabsH + innerH + 26)));
    if (Math.abs(target - bottomHeight.value) >= 2) setBottomHeight(target);
}
watch([result, continuityResult, bottomTab], autoFitBottomPanel, { flush: 'post' });
async function loadMap() {
    mapError.value = '';
    try { await Promise.all([platform.loadMap('roads'), platform.loadMap('regions'), platform.loadMap('assets')]); }
    catch (e) { mapError.value = '背景路网加载失败：' + e.message; }
}
onMounted(() => { loadMap(); autoFitBottomPanel(); });
onActivated(() => { mapRef.value?.resize(); autoFitBottomPanel(); });
</script>

<template>
<ScreenShell @resized="mapRef?.resize()">
  <CommandHeader />
  <div class="heavy-workbench route-workbench">
  <main class="heavy-main route-main">
    <aside class="heavy-column heavy-left-column route-left">
      <section class="tech-panel route-input-panel">
        <h2 class="tech-panel-title">路径规划</h2>
        <fieldset :disabled="loading">
          <template v-for="(item,index) in [{key:'origin',label:'起点'},{key:'destination',label:'终点'}]" :key="item.key">
            <div class="route-endpoint-group">
              <div class="route-place-box">
                <strong>{{ item.label }}</strong>
                <div class="route-place-input-wrap">
                  <input
                    v-model="placeQuery[item.key]"
                    type="text"
                    autocomplete="off"
                    placeholder="搜索地名 / 区县 / 道路 / 桥隧"
                    :aria-label="item.label+'地名搜索'"
                    @focus="openPlaceSearch(item.key)"
                    @input="onPlaceInput(item.key)"
                    @blur="closePlaceSearchDelayed"
                    @keydown.enter.prevent="pickFirstPlace(item.key)"
                  >
                  <div v-if="activePlaceField===item.key && placeOptions[item.key].length" class="route-place-dropdown" role="listbox">
                    <button
                      v-for="opt in placeOptions[item.key]"
                      :key="opt.category+':'+opt.name"
                      type="button"
                      class="route-place-item"
                      role="option"
                      @mousedown.prevent="selectPlace(item.key, opt)"
                    >
                      <span class="route-place-tag">{{ opt.category }}</span>
                      <strong>{{ opt.name }}</strong>
                      <small>{{ opt.subtitle }}</small>
                    </button>
                  </div>
                </div>
                <button type="button" :class="{'is-active':pickMode===item.key}" :aria-pressed="pickMode===item.key" @click="togglePick(item.key)">{{ pickMode===item.key ? '取消选点' : '地图选点' }}</button>
              </div>
              <div class="route-endpoint-line">
                <input v-model="form[item.key+'Longitude']" type="number" step="any" min="-180" max="180" placeholder="经度" :aria-label="item.label+'经度'">
                <input v-model="form[item.key+'Latitude']" type="number" step="any" min="-90" max="90" placeholder="纬度" :aria-label="item.label+'纬度'">
              </div>
            </div>
            <div v-if="index===0" class="route-swap-row"><button type="button" title="交换起终点" aria-label="交换起终点" @click="swap">⇅</button></div>
          </template>
          <div class="run-actions"><button class="primary-run-button" :disabled="!canPlan" @click="run">{{ loading ? '规划中…' : '规划最短路径' }}</button><button class="secondary-run-button" @click="reset">重置</button></div>
        </fieldset>
        <p v-if="error" class="route-error" role="alert">{{ error }}</p>
      </section>
      <section v-for="group in groups" :key="group.type" class="tech-panel route-facility-panel">
        <h2 class="tech-panel-title">{{ group.name }}<span class="route-count">{{ group.items.length }} 处</span></h2>
        <div class="route-facility-scroll">
          <div v-for="(asset,index) in group.items" :key="asset.id" class="route-facility" :class="{'is-selected':selectedAsset===asset.id}">
            <div class="route-facility-top">
              <span class="route-order">{{ index+1 }}</span>
              <button class="route-facility-focus" @click="focusAsset(asset)">
                <strong>{{ asset.assetName }}<em :class="['route-facility-status','pass-status-'+effectiveStatus(asset)]">{{ statusLabel(effectiveStatus(asset)) }}</em></strong>
              </button>
              <button class="route-assess-button" :disabled="loading" @click="openAssessment(asset)">通行评估</button>
            </div>
            <div class="route-facility-specs">
              <div class="route-facility-chips">
                <span v-for="spec in assetConstraints(asset)" :key="spec.label" class="route-spec-chip">
                  <em>{{ spec.label }}</em><b>{{ spec.value }}</b>
                </span>
              </div>
              <small>{{ asset.assetCode }}</small>
            </div>
          </div>
          <p v-if="!group.items.length" class="empty-tip">{{ !result ? '规划完成后显示沿线清单' : !result.reachable ? '当前无可达路径' : statusFilter!=='ALL' ? '当前筛选条件下无设施' : '本路径未检索到绑定'+(group.type==='BRIDGE'?'桥梁':'隧道') }}</p>
        </div>
      </section>
    </aside>
    <section ref="centerCol" class="heavy-center-column route-center">
      <section class="heavy-map-panel">
        <TransportMap ref="mapRef" :roads="mapData.roads" :regions="mapData.regions" :assets="routeAssets" :routes="routePaths" :route-endpoints="endpoints" :pick-mode="pickMode" :selected-asset-id="selectedAsset" :interactive-regions="false" :outline-regions="true" :show-region-labels="false" :region-indicator="''" :default-layer-visibility="{regions:false,roads:true,assets:true}" :center="[30.2,107.5]" :zoom="8" @map-click="onMapClick" @asset-click="focusAsset" />
        <div v-if="pickMode || mapError || zeroRouteNotice" class="cm-map-top">
          <div class="cm-map-top-center">
            <div v-if="pickMode" class="route-pick-banner" role="status">点击地图选择{{ pickMode==='origin'?'起点':'终点' }}<button @click="pickMode=''">取消</button></div>
            <div v-if="mapError" class="route-map-error">{{ mapError }} <button @click="loadMap">重试</button></div>
            <div v-if="zeroRouteNotice" class="route-map-error" role="status">{{ zeroRouteNotice }}</div>
          </div>
        </div>
        <div class="cm-map-bottom-left">
          <div class="cm-switcher-bar">
            <div class="cm-pill-group" role="radiogroup" aria-label="底图切换">
              <button v-for="mode in [['electronic','电子地图'],['satellite','卫星地图']]" :key="mode[0]" type="button" role="radio" class="cm-pill-btn" :class="{'is-active':base===mode[0]}" :aria-checked="base===mode[0]" @click="setBase(mode[0])">{{ mode[1] }}</button>
            </div>
          </div>
        </div>
        <div class="cm-map-bottom-center">
          <div class="route-map-legend">
            <template v-if="continuityResult?.reachable">
              <span><i class="route-orig-dashed-key"></i>原最短路径</span>
              <span><i class="route-detour-key"></i>保通绕行路径</span>
            </template>
            <span v-else><i class="route-line-key"></i>最短路径</span>
          </div>
        </div>
        <div class="cm-map-bottom-right">
          <MapTools @zoom-in="mapRef?.zoomIn()" @zoom-out="mapRef?.zoomOut()" @reset="mapRef?.reset()" />
        </div>
        <MapAssetCard :asset="cardAsset" :status="cardAsset ? effectiveStatus(cardAsset) : 'PENDING_DATA'" :basic-facts="cardBasicFacts" :show-detail-action="false" evaluate-label="通行评估" @evaluate="openAssessment(cardAsset)" @close="cardAssetId = null" />
      </section>
      <div class="disaster-y-resizer route-y-resizer" role="separator" aria-label="调整地图与底部面板高度" aria-orientation="horizontal" tabindex="0"
           :aria-valuenow="Math.round(bottomHeight)" :aria-valuemin="120" :aria-valuemax="Math.round(maxHeight)"
           @pointerdown="startResize" @keydown.up.prevent="resizeBottom(20)" @keydown.down.prevent="resizeBottom(-20)"><i></i><i></i><i></i></div>
      <section class="tech-panel route-summary-panel" :style="{height:bottomHeight+'px'}">
        <div ref="bottomTabsRef" class="bottom-tabs route-bottom-tabs" role="tablist" aria-label="路径信息页签">
          <button v-for="tab in [['summary','路径方案信息'],['network','路网与计算状态'],['logs','评估日志']]" :id="'route-tab-'+tab[0]" :key="tab[0]" role="tab" :aria-selected="bottomTab===tab[0]" :aria-controls="'route-panel-'+tab[0]" :class="{'is-active':bottomTab===tab[0]}" @click="bottomTab=tab[0]">{{ tab[1] }}</button>
        </div>
        <div v-if="bottomTab==='summary'" id="route-panel-summary" class="route-bottom-content" role="tabpanel" aria-labelledby="route-tab-summary">
        <div ref="bottomInnerRef" class="route-bottom-inner">
        <div class="route-stat-grid">
          <article><span>路径总长度</span><strong>{{ format(result?.distanceKm,3) }}<small> km</small></strong></article>
          <article><span>途经路网边</span><strong>{{ result?.reachable ? result.edgeCount : '—' }}<small> 条</small></strong></article>
          <article><span>途经节点</span><strong>{{ result?.reachable ? result.nodeIds.length : '—' }}<small> 个</small></strong></article>
          <article><span>桥梁 / 隧道</span><strong>{{ result?.bridgeCount??0 }} / {{ result?.tunnelCount??0 }}<small> 处</small></strong></article>
          <article><span>算法求解耗时</span><strong>{{ format(result?.timings.solveMs,2) }}<small> ms</small></strong></article>
        </div>
        <div v-if="result" class="route-snap-summary"><span>起点 → 节点 #{{ result.origin.node.id }} · 匹配距离 {{ format(result.origin.snapDistanceM,1) }} m</span><span>终点 → 节点 #{{ result.destination.node.id }} · 匹配距离 {{ format(result.destination.snapDistanceM,1) }} m</span></div>
        <div v-if="zeroRouteNotice" class="route-continuity-summary is-unreachable">
          <strong>当前未形成路网最短路径</strong>
          <p>{{ zeroRouteNotice }}</p>
        </div>
        <div v-if="continuityResult" class="route-continuity-summary" :class="{ 'is-unreachable': !continuityResult.reachable }">
          <template v-if="continuityResult.reachable">
            <strong>保通绕行路径已生成 · {{ format(continuityResult.distanceKm, 3) }} km（里程增量 +{{ format(continuityDeltaKm, 3) }} km）</strong>
            <p>已绕开 {{ continuityAvoidedAssets.length }} 处不可通行设施：{{ continuityAvoidedAssets.map(a => a.assetName).join('、') }}</p>
          </template>
          <template v-else>
            <strong>保通绕行不可达</strong>
            <p>{{ continuityResult.message }}（不可通行设施：{{ continuityAvoidedAssets.map(a => a.assetName).join('、') }}）</p>
          </template>
        </div>
        </div>
        </div>
        <div v-else-if="bottomTab==='network'" id="route-panel-network" class="route-bottom-content" role="tabpanel" aria-labelledby="route-tab-network">
          <div ref="bottomInnerRef" class="route-bottom-inner">
          <div class="route-network-status"><i :class="{'is-ready':result?.reachable}"></i>{{ loading ? '正在规划' : error ? '规划失败' : result ? result.message : '等待规划' }}</div>
          <dl class="route-network-grid"><div><dt>网络节点数</dt><dd>{{ format(result?.network.nodeCount) }}</dd></div><div><dt>网络道路边数</dt><dd>{{ format(result?.network.edgeCount) }}</dd></div><div><dt>首建拓扑</dt><dd>{{ format(result?.network.buildMs,1) }} ms</dd></div><div><dt>节点匹配</dt><dd>{{ format(result?.timings.snapMs,2) }} ms</dd></div><div><dt>服务端总耗时</dt><dd>{{ format(result?.timings.totalMs,1) }} ms</dd></div></dl>
          </div>
        </div>
        <div v-else id="route-panel-logs" class="route-bottom-content route-log-scroll" role="tabpanel" aria-labelledby="route-tab-logs"><div ref="bottomInnerRef" class="route-bottom-inner"><p v-for="log in logs" :key="log.id"><time>{{ log.time }}</time>{{ log.text }}</p><p v-if="!logs.length" class="empty-tip">尚无评估日志</p></div></div>
      </section>
    </section>
    <aside class="heavy-column route-right">
      <section class="tech-panel route-vehicle-panel"><h2 class="tech-panel-title">重车任务配置<span class="route-panel-badge">本机方案</span></h2>
        <label class="route-profile-select">重车参数方案<select v-model="vehicleProfileId" aria-label="重车参数方案"><option v-for="profile in profiles" :key="profile.id" :value="profile.id">{{ profile.profileName }}</option></select></label>
        <div class="route-vehicle-details"><div><span>总车重</span><strong>{{ vehicle.grossWeightTon }}<small> t</small></strong></div><div><span>轴数</span><strong>{{ vehicle.axleCount }}<small> 轴</small></strong></div><div><span>长度</span><strong>{{ vehicle.vehicleLengthM }}<small> m</small></strong></div><div><span>宽度</span><strong>{{ vehicle.vehicleWidthM }}<small> m</small></strong></div><div><span>高度</span><strong>{{ vehicle.vehicleHeightM }}<small> m</small></strong></div><div><span>计划速度</span><strong>{{ vehicle.plannedSpeedKmh }}<small> km/h</small></strong></div></div>
        <button class="route-edit-vehicle" @click="editVehicle">编辑车辆参数</button>
        <p v-if="vehicleError && !vehicleDialogOpen" class="route-error" role="alert">{{ vehicleError }}</p>
      </section>
      <section class="tech-panel route-assessment-panel"><h2 class="tech-panel-title">沿线桥隧判定</h2>
        <div class="route-assessment-tabs"><button :class="{'is-active':assessmentTab==='overview'}" @click="assessmentTab='overview'">总览</button><button :class="{'is-active':assessmentTab==='detail'}" @click="assessmentTab='detail'">单设施</button><span>限载限界</span></div>
        <template v-if="assessmentTab==='overview'">
        <div class="route-assessment-header">
          <span>沿线共 {{ result?.assets?.length||0 }} 处</span>
          <div class="route-assessment-actions">
            <button type="button" class="route-batch-btn" :disabled="!result?.assets?.length || loading || batchLoading" @click="runBatchAssess">{{ batchLoading ? '批量评估中…' : '一键批量评估' }}</button>
            <button type="button" :class="{'is-active':statusFilter==='ALL'}" @click="statusFilter='ALL'">显示全部</button>
          </div>
        </div>
        <div class="route-status-filters"><button v-for="status in statusOptions" :key="status.key" :class="['status-'+status.key,{'is-active':statusFilter===status.key}]" :aria-pressed="statusFilter===status.key" @click="statusFilter=status.key"><span><i></i>{{ status.label }}</span><strong>{{ status.count }}</strong></button></div>
        <div class="route-assessment-note"><strong>{{ !result ? '等待路径规划' : `已评估 ${result.assets.filter(a=>assessmentOf(a)).length} / ${result.assets.length} 处` }}</strong></div>
        </template>
        <div v-else class="route-single-assessment">
          <select v-model="selectedAsset" aria-label="选择沿线设施"><option :value="null">选择桥梁或隧道</option><option v-for="asset in result?.assets||[]" :key="asset.id" :value="asset.id">{{ asset.assetName }}</option></select>
          <template v-if="selectedFacility"><h3>{{ selectedFacility.assetName }}</h3><strong :class="'pass-status-'+effectiveStatus(selectedFacility)">{{ statusLabel(effectiveStatus(selectedFacility)) }}</strong>
            <dl v-if="selectedAssessment"><dt>评估结论</dt><dd>{{ statusLabel(selectedAssessment.effectiveStatus) }}</dd><dt>评估车辆</dt><dd>{{ selectedAssessment.vehicle.profileName }}</dd><dt>记录编号</dt><dd>#{{ selectedAssessment.savedAssessmentId }}</dd></dl>
            <p>{{ selectedAssessment?.overrideReason || selectedAssessment?.explanation || '该设施尚未评估。' }}</p><button @click="openAssessment(selectedFacility)">打开评估详情</button>
          </template><p v-else class="empty-tip">选择设施查看或发起单独评估</p>
        </div>
      </section>
      <section class="tech-panel route-continuity-panel"><h2 class="tech-panel-title">执行保通路径规划</h2><div class="route-continuity-state"><span class="route-pending-dot" :class="{ 'is-ready': result?.reachable && !blockedRouteAssets.length, 'is-blocked': blockedRouteAssets.length > 0 }"></span>{{ !result?.reachable ? '等待路径规划' : blockedRouteAssets.length ? `检出 ${blockedRouteAssets.length} 处不可通行设施（含条件通行）` : '沿线可通行' }}</div><p>{{ continuityNotice || '将「禁止通行」「条件通行」桥隧均视为不可通行，基于真实路网重算绕行路线。' }}</p><div class="route-continuity-actions"><button type="button" class="is-primary" :disabled="!result?.reachable || loading || batchLoading || continuityLoading" @click="runContinuityPlan">{{ continuityLoading ? '重算保通中…' : '执行保通路径规划' }}</button><button v-if="continuityResult" type="button" class="route-clear-detour" @click="clearContinuityPlan">清除对比</button></div></section>
    </aside>
  </main>
  <VehicleProfileDialog :open="vehicleDialogOpen" :profile="vehicle" :error="vehicleError" @close="vehicleDialogOpen=false" @save="saveVehicle" />
  <HeavyAssessmentDialog :open="assessmentDialogOpen" :asset="assessmentAsset" :vehicle="vehicle" :scenario-id="scenarioId" :saved="assessmentAsset?assessments[String(assessmentAsset.id)]:null" @close="assessmentDialogOpen=false" @saved="saveAssessment" @invalidated="invalidateAssessment" />
  <AssetDetailModal :asset-id="detailAssetId" mode="heavy" :heavy-assessment="detailHeavyAssessment" :show-evaluate-action="true" @evaluate="openAssessment($event)" @close="detailAssetId=null" />
  </div>
</ScreenShell>
</template>
