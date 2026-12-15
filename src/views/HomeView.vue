<script setup>
defineOptions({ name: 'HomeView' });
import MapTools from '../components/command/MapTools.vue';
import { computed, nextTick, onMounted, reactive, ref } from 'vue';
import { storeToRefs } from 'pinia';
import { useRouter } from 'vue-router';
import { NButton, NInput, NScrollbar, NTag } from 'naive-ui';
import ScreenShell from '../components/command/ScreenShell.vue';
import CommandHeader from '../components/command/CommandHeader.vue';
import CommandCard from '../components/command/CommandCard.vue';
import TransportMap from '../components/TransportMap.vue';
import MapAssetCard from '../components/MapAssetCard.vue';
import EChart from '../components/EChart.vue';
import { usePlatformStore, useUiStore } from '../stores/platform.js';
import { adminApi, api } from '../services/api.js';
import { assetTypeLabel, passabilityLabel } from '../constants/assetDictionary.js';
import { buildAssetFacts } from '../utils/assetFacts.js';
import '../styles/command-home.css';

const platform = usePlatformStore();
const ui = useUiStore();
const router = useRouter();
const { dashboard, mapData } = storeToRefs(platform);

const indicator = ref(null);
const selectedRegion = ref(null);
const selectedAssetId = ref(null);
const assetDetailCache = reactive({});
const mapRef = ref();
const visibleLayers = reactive({ regions: true, roads: false, assets: false });
const baseLayer = ref('administrative');
const search = ref('');
const chat = reactive([{ role: 'assistant', text: '欢迎进入交通网络多灾韧性评价可视化平台。' }]);
const message = ref('');
const loadingError = ref('');

const stats = [
    { key: 'roadCount', name: '道路总数', unit: '条', path: 'M4 21 8 3m12 18L16 3M12 4v3m0 4v3m0 4v3' },
    { key: 'regionCount', name: '行政区数', unit: '个', path: 'M2 5l7-3 6 3 7-3v17l-7 3-6-3-7 3ZM9 2v17m6-14v17' },
    { key: 'bridgeCount', name: '桥梁总数', unit: '座', path: 'M2 15h20M6 21V4m12 17V4M2 12l4-6q6 10 12 0l4 6M10 11v4m4-4v4' },
    { key: 'tunnelCount', name: '隧道总数', unit: '座', path: 'M2 20v-8a10 10 0 0 1 20 0v8h-4v-8a6 6 0 1 0-12 0v8ZM12 13v2m0 3v3' }
];
const damageColors = { DS0: '#2dd496', DS1: '#38d9f5', DS2: '#f6c85f', DS3: '#f59e42', DS4: '#f45d6d' };
const damageRanges = { DS0: '0–20%', DS1: '20–40%', DS2: '40–60%', DS3: '60–80%', DS4: '80–100%' };
const indicatorOptions = [['resilienceIndex', '韧性指数'], ['connectivityScore', '路网连通度'], ['recoveryCapacity', '灾害恢复能力']];
const indicatorLabel = computed(() => Object.fromEntries(indicatorOptions)[indicator.value] || '行政区划');
const format = (v, digits = 0) => Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: digits });

const average = (key) => {
    const values = (dashboard.value.regions || []).filter((row) => row[key] != null).map((row) => Number(row[key])).filter(Number.isFinite);
    return values.length ? values.reduce((sum, value) => sum + value, 0) / values.length : 0;
};

const overallMetric = computed(() => ({
    regionName: '重庆市总体',
    resilienceIndex: dashboard.value.resilienceOverall?.resilienceIndex ?? average('resilienceIndex'),
    connectivityScore: dashboard.value.resilienceOverall?.connectivityScore ?? average('connectivityScore'),
    recoveryCapacity: dashboard.value.resilienceOverall?.recoveryCapacity ?? average('recoveryCapacity')
}));

const metric = computed(() => selectedRegion.value || overallMetric.value);
const resilienceGrade = computed(() => {
    const score = Number(metric.value.resilienceIndex);
    if (!Number.isFinite(score) || score <= 0) return { label: '待评估', type: 'default' };
    if (score >= 80) return { label: '高韧性', type: 'success' };
    if (score >= 60) return { label: '中韧性', type: 'warning' };
    return { label: '低韧性', type: 'error' };
});

const radarMetrics = computed(() => [
    ['resilienceIndex', '韧性指数'], ['connectivityScore', '路网连通度'], ['recoveryCapacity', '灾害恢复能力']
].map(([key, name]) => ({ name, value: metric.value[key] == null ? null : Number(metric.value[key]) })));

const resilienceRadarOption = computed(() => ({
    tooltip: {
        trigger: 'item',
        backgroundColor: 'rgba(8, 24, 46, 0.94)',
        borderColor: 'rgba(56, 217, 245, 0.45)',
        textStyle: { color: '#eaf4ff', fontSize: 12 },
        formatter: (params) => `${params.name}<br/>${radarMetrics.value.map((item) => `${item.name}：${item.value == null ? '暂无结果' : item.value.toFixed(1)}`).join('<br/>')}`
    },
    radar: {
        center: ['50%', '56%'],
        radius: '64%',
        nameGap: 9,
        splitNumber: 4,
        indicator: radarMetrics.value.map((item) => ({ name: item.name, max: 100 })),
        axisName: { color: '#cbe4f8', fontSize: 13, fontWeight: 500 },
        axisLine: { lineStyle: { color: 'rgba(64, 174, 238, 0.32)' } },
        splitLine: { lineStyle: { color: 'rgba(64, 174, 238, 0.22)' } },
        splitArea: { areaStyle: { color: ['rgba(18, 55, 94, 0.08)', 'rgba(18, 55, 94, 0.24)'] } }
    },
    series: [{
        type: 'radar',
        symbol: 'circle',
        symbolSize: 6,
        lineStyle: { color: '#38d9f5', width: 2.2 },
        itemStyle: { color: '#8ef0ff' },
        areaStyle: { color: 'rgba(56, 217, 245, 0.25)' },
        data: [{ name: metric.value.regionName, value: radarMetrics.value.map((item) => Math.max(0, Math.min(100, item.value || 0))) }]
    }]
}));

const totalDamagedAssessed = computed(() =>
    (dashboard.value.damageDistribution || []).reduce((sum, item) => sum + Number(item.value || 0), 0)
);

const damageOption = computed(() => ({
    color: (dashboard.value.damageDistribution || []).map((x) => damageColors[x.name]),
    tooltip: {
        trigger: 'item',
        backgroundColor: 'rgba(8, 24, 46, 0.94)',
        borderColor: 'rgba(56, 217, 245, 0.45)',
        textStyle: { color: '#eaf4ff', fontSize: 12 },
        formatter: (item) => `${item.name}（${damageRanges[item.name]}）<br/>${item.value} 处`
    },
    title: {
        text: `${totalDamagedAssessed.value} 处`,
        subtext: '已评估',
        left: 'center',
        top: 'middle',
        itemGap: 2,
        textStyle: { color: '#eaf4ff', fontSize: 20, fontWeight: 700 },
        subtextStyle: { color: '#a0bed3', fontSize: 12 }
    },
    series: [{
        type: 'pie',
        radius: ['65%', '91%'],
        stillShowZeroSum: false,
        emptyCircleStyle: { color: '#164157' },
        center: ['50%', '50%'],
        padAngle: 2,
        itemStyle: { borderRadius: 2 },
        label: { show: false },
        data: totalDamagedAssessed.value ? dashboard.value.damageDistribution : []
    }]
}));

const gaugeOption = (value, name, accentColor = '#38d9f5') => ({
    series: [{
        type: 'gauge',
        startAngle: 215,
        endAngle: -35,
        radius: '88%',
        center: ['50%', '52%'],
        progress: { show: true, width: 8, roundCap: true, itemStyle: { color: accentColor } },
        axisLine: { roundCap: true, lineStyle: { width: 8, color: [[1, 'rgba(64, 174, 238, 0.16)']] } },
        pointer: { show: false },
        axisTick: { show: false },
        splitLine: { show: false },
        axisLabel: { show: false },
        title: { offsetCenter: [0, '65%'], fontSize: 14, color: '#9ec0dc' },
        detail: {
            offsetCenter: [0, '-5%'],
            formatter: value == null ? '暂无' : '{value}%',
            fontSize: 23,
            fontWeight: 700,
            color: '#eaf4ff'
        },
        data: [{ value: value == null ? 0 : Number(Number(value).toFixed(1)), name }]
    }]
});

function conciseHeavyReason(item) {
    const raw = String(item?.restrictionReason || '').trim();
    if (!raw) return '暂无评估结论';
    if (item?.passabilityStatus === 'PENDING_DATA') {
        if (raw.includes('限载')) return '缺桥梁限载参数';
        if (raw.includes('净空')) return '缺隧道净空参数';
        return '待核查参数';
    }
    const loadPair = raw.match(/([\d.]+)\s*\/\s*([\d.]+)\s*t/);
    const pct = raw.match(/(\d+)\s*%/);
    if (item?.assetType === 'BRIDGE') {
        if (raw.includes('超过桥梁限载')) {
            const cap = raw.match(/限载\s*([\d.]+)\s*t/);
            return cap ? `超桥梁限载（限 ${Number(cap[1])}t）` : '超桥梁限载';
        }
        if (raw.includes('超过桥面宽度')) return '超桥面净宽';
        if (raw.includes('荷载利用率') && raw.includes('桥面')) {
            return `接近限载与桥宽阈值`;
        }
        if (loadPair) {
            const cap = Number(loadPair[2]);
            const util = pct ? pct[1] : Math.round((Number(loadPair[1]) / cap) * 100);
            return `限载 ${cap}t · 利用率 ${util}%`;
        }
        if (raw.includes('车宽')) return `桥面净宽余量偏小`;
    }
    if (item?.assetType === 'TUNNEL') {
        if (raw.includes('超过隧道净空')) return '车辆外廓超隧道净空';
        if (raw.includes('接近隧道净空阈值')) {
            const hv = raw.match(/高占比\s*(\d+%).*?宽占比\s*(\d+%)/);
            return hv ? `接近净空（高${hv[1]} · 宽${hv[2]}）` : '接近净空阈值（>90%）';
        }
        const clr = raw.match(/高\s*[\d.]+\/([\d.]+)\s*m，宽\s*[\d.]+\/([\d.]+)\s*m/);
        if (clr) return `净空 ${clr[1]}×${clr[2]}m · 满足`;
        if (raw.includes('满足隧道净空')) return '满足隧道净空要求';
    }
    return raw.split(/[，。；]/)[0];
}

function heavyTagType(status) {
    if (status === 'PASS') return 'success';
    if (status === 'CONDITIONAL') return 'warning';
    if (status === 'BLOCKED') return 'error';
    return 'default';
}

const tickerNotices = computed(() => {
    const raw = dashboard.value.hazardNotices || [];
    if (raw.length) {
        return raw.map((n) => ({ id: n.id, text: `${n.regionName} · ${n.content}` }));
    }
    return [{ id: 'empty', text: loadingError.value ? '灾害动态暂不可用' : '暂无灾害动态' }];
});

const assistantAnswers = computed(() => Object.fromEntries((dashboard.value.assistantQuestions || []).map((x) => [x.questionCode, x.answerText])));
const assistantBusy = ref(false);
const assistantStageCollapsed = ref(false);
const chatScrollRef = ref();

async function scrollChatToBottom() {
    await nextTick();
    const scroller = chatScrollRef.value;
    if (!scroller) return;
    if (typeof scroller.scrollTo === 'function') {
        scroller.scrollTo({ top: 999999 });
    } else if (scroller.scrollTop != null) {
        scroller.scrollTop = scroller.scrollHeight;
    }
}

async function ask(code, text) {
    const question = (typeof text === 'string' ? text : '').trim() || message.value.trim();
    if (!question || assistantBusy.value) return;
    if (chat.length === 1) assistantStageCollapsed.value = true;
    chat.push({ role: 'user', text: question });
    message.value = '';
    assistantBusy.value = true;
    chat.push({ role: 'assistant', text: '正在思考…' });
    const pending = chat[chat.length - 1];
    scrollChatToBottom();
    const history = chat.slice(0, -2).slice(-10).map((m) => ({ role: m.role, text: m.text }));
    try {
        const { answer } = await api('/assistant/chat', { method: 'POST', body: JSON.stringify({ question, history }) });
        pending.text = answer || '抱歉，我暂时没有生成有效回答，请换个问法试试。';
    } catch (e) {
        pending.text = assistantAnswers.value[code] || `大模型服务暂不可用（${e.message}），请稍后重试。`;
    } finally {
        assistantBusy.value = false;
        scrollChatToBottom();
    }
}

const mapAssets = computed(() => {
    const heavyById = new Map((dashboard.value.heavyResults || []).map((item) => [Number(item.assetId), item]));
    return (mapData.value.assets?.features || []).map((f) => {
        const id = Number(f.properties?.id);
        const heavy = heavyById.get(id);
        return {
            ...f.properties,
            id,
            longitude: f.geometry?.coordinates?.[0],
            latitude: f.geometry?.coordinates?.[1],
            status: heavy?.passabilityStatus || 'PENDING_DATA'
        };
    });
});

const selectedMapAsset = computed(() => {
    if (baseLayer.value === 'administrative' || !visibleLayers.assets || selectedAssetId.value == null) return null;
    const id = Number(selectedAssetId.value);
    const asset = mapAssets.value.find((item) => Number(item.id) === id);
    if (!asset) return null;
    const heavy = (dashboard.value.heavyResults || []).find((item) => Number(item.assetId) === id);
    const damage = (dashboard.value.damageResults || []).find((item) => Number(item.assetId) === id);
    const cached = assetDetailCache[id];
    return {
        ...asset,
        status: heavy?.passabilityStatus || asset.status || 'PENDING_DATA',
        restrictionReason: heavy ? conciseHeavyReason(heavy) : '暂无重车评估结果',
        basicFacts: buildAssetFacts(asset, cached),
        damageLevel: damage?.damageLevel || '暂无',
        damageProbability: damage?.damageProbability ?? null,
        damageEvaluatedAt: damage?.evaluatedAt || ''
    };
});

async function onAssetClick(asset) {
    const id = Number(asset?.id ?? asset?.assetId);
    if (!Number.isFinite(id)) return;
    selectedAssetId.value = id;
    if (!asset.structureType && !assetDetailCache[id]) {
        try {
            assetDetailCache[id] = await adminApi(`/assets/${id}`);
        } catch {
            // 详情兜底静默降级，不阻塞浮卡展示
        }
    }
}

function onMapBlankClick() {
    selectedAssetId.value = null;
}

function findRegion() {
    const name = search.value.trim();
    if (!name) return;
    const found = (dashboard.value.regions || []).find((x) => x.regionName?.includes(name));
    if (found) {
        setBaseLayer('administrative');
        selectedRegion.value = found;
        mapRef.value?.selectRegion(found.regionName);
    } else {
        ui.toast('未找到匹配行政区');
    }
}

function showOverall() {
    selectedRegion.value = null;
    mapRef.value?.selectRegion(null);
}

function setLayer(name, checked) {
    if (baseLayer.value === 'administrative' || !['roads', 'assets'].includes(name)) return;
    visibleLayers[name] = checked;
    if (name === 'assets' && !checked) selectedAssetId.value = null;
    mapRef.value?.toggleLayer(name, checked);
}

function setBaseLayer(name) {
    if (!['administrative', 'satellite', 'electronic'].includes(name)) return;
    baseLayer.value = name;
    const administrative = name === 'administrative';
    visibleLayers.regions = administrative;
    mapRef.value?.setBase(name);
    mapRef.value?.toggleLayer('regions', administrative);
    if (administrative) {
        selectedAssetId.value = null;
        for (const layer of ['roads', 'assets']) {
            visibleLayers[layer] = false;
            mapRef.value?.toggleLayer(layer, false);
        }
    }
}

function toggleIndicator(name) {
    indicator.value = indicator.value === name ? null : name;
}

onMounted(async () => {
    try {
        await Promise.all([
            platform.loadDashboard(),
            platform.loadMap('regions'),
            platform.loadMap('roads'),
            platform.loadMap('assets')
        ]);
    } catch (e) {
        loadingError.value = e.message;
        ui.toast('后台未连接，页面已使用空状态');
    }
});
</script>

<template>
    <ScreenShell @resized="mapRef?.resize()">
        <CommandHeader />

        <main class="cm-main">
            <!-- 左侧面板：数据概览 + 重车通行评估 -->
            <aside class="cm-col cm-col-left">
                <CommandCard title="数据概览" card-class="cm-card-overview">
                    <template #extra>
                        <NTag v-if="loadingError" size="small" round :bordered="false" type="error">后台离线</NTag>
                    </template>

                    <div class="cm-hero-kpi">
                        <div class="cm-hero-kpi-left">
                            <span class="cm-hero-label">道路总里程</span>
                            <strong class="cm-hero-value">{{ format(dashboard.overview.roadLengthKm, 1) }}<small>km</small></strong>
                        </div>
                        <svg class="cm-viaduct" viewBox="0 0 180 84" fill="none" aria-hidden="true">
                            <defs>
                                <linearGradient id="cable" x2="0" y2="1">
                                    <stop stop-color="#9affff"/><stop offset="1" stop-color="#008bc5"/>
                                </linearGradient>
                            </defs>
                            <g stroke="#178ab5" opacity=".48">
                                <path d="M5 56L35 38l9 3 24-12 28 12L126 28l17 9 16-7 23 15M0 71l49-13 36 3 49-19 49 20"/>
                                <path d="M2 79L62 70 94 75 135 64 180 76M51 84l55-6 35 1 42-9"/>
                            </g>
                            <g stroke="url(#cable)">
                                <path v-for="n in 6" :key="n" :d="'M'+(n*12-10)+' '+(64-n*1.6)+' L84 '+(n*4+4)+' L'+(170-n*12)+' '+(48+n*1.1)" opacity=".86"/>
                                <path d="M77 77L84 4 92 76M118 50l1 16M150 47v10M37 60v11" stroke-width="2.4"/>
                                <path d="M0 64 180 43M0 69 180 47" stroke-width="2"/>
                                <path d="M0 66 180 45" stroke-dasharray="3 3" stroke-width="2"/>
                            </g>
                        </svg>
                    </div>
                    <div class="cm-kpi-grid">
                        <article v-for="stat in stats" :key="stat.key" class="cm-kpi-tile">
                            <svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><path :d="stat.path"/></svg>
                            <span>{{ stat.name }}</span>
                            <strong>{{ format(dashboard.overview[stat.key]) }}<small>{{ stat.unit }}</small></strong>
                        </article>
                    </div>
                </CommandCard>

                <CommandCard title="重车通行概况" card-class="cm-card-heavy">
                    <template #extra>
                        <NTag size="small" round :bordered="false" type="info">基准车辆</NTag>
                    </template>

                    <div class="cm-vehicle-bar">
                        <div class="cm-vehicle-icon" aria-hidden="true">
                            <svg viewBox="0 0 24 24">
                                <path d="M2 16V6h12v10H2Zm12-7h4l3 4v3h-7V9Z" />
                                <circle cx="6.5" cy="17.5" r="2" />
                                <circle cx="17.5" cy="17.5" r="2" />
                            </svg>
                        </div>
                        <div class="cm-vehicle-info">
                            <strong>{{ dashboard.defaultVehicle.profileName || '基准重车（40t）' }}</strong>
                            <p>
                                {{ dashboard.defaultVehicle.grossWeightTon || '--' }}t ·
                                {{ dashboard.defaultVehicle.axleCount || '--' }}轴 ·
                                {{ dashboard.defaultVehicle.vehicleLengthM || '--' }} ×
                                {{ dashboard.defaultVehicle.vehicleWidthM || '--' }} ×
                                {{ dashboard.defaultVehicle.vehicleHeightM || '--' }}m
                            </p>
                        </div>
                        <NButton size="tiny" secondary type="info" @click="router.push({ name: 'admin-data' })">
                            参数
                        </NButton>
                    </div>

                    <div class="cm-gauge-row">
                        <EChart
                            class="cm-gauge-item"
                            :option="gaugeOption(dashboard.passSummary?.find((x) => x.assetType === 'BRIDGE')?.strictPassRate, '桥梁通行率', '#38d9f5')"
                        />
                        <EChart
                            class="cm-gauge-item"
                            :option="gaugeOption(dashboard.passSummary?.find((x) => x.assetType === 'TUNNEL')?.strictPassRate, '隧道通行率', '#2dd496')"
                        />
                    </div>

                    <div class="cm-section-bar">
                        <span>桥隧通行结果</span>
                        <small>
                            已判定 {{ dashboard.heavyResults.filter((x) => x.passabilityStatus && x.passabilityStatus !== 'PENDING_DATA').length }} /
                            {{ dashboard.heavyResults.length }}
                        </small>
                    </div>

                    <NScrollbar class="cm-scroll-list">
                        <div
                            v-for="item in dashboard.heavyResults"
                            :key="item.assetId"
                            class="cm-heavy-row"
                            :title="item.recommendedAction || item.restrictionReason || '暂无评估结果'"
                        >
                            <div class="cm-heavy-name">
                                <strong>{{ item.assetName }}</strong>
                                <small>{{ conciseHeavyReason(item) }}</small>
                            </div>
                            <span class="cm-heavy-type">{{ assetTypeLabel(item.assetType) }}</span>
                            <NTag size="small" :type="heavyTagType(item.passabilityStatus)">
                                {{ passabilityLabel(item.passabilityStatus) }}
                            </NTag>
                        </div>
                        <p v-if="!dashboard.heavyResults?.length" class="cm-empty-tip">暂无在役桥隧设施</p>
                    </NScrollbar>
                </CommandCard>
            </aside>

            <!-- 中间主区域：地图 + 底部灾害动态 -->
            <section class="cm-col cm-col-center">
                <section class="cm-map-card">
                    <div class="cm-map-stage">
                        <TransportMap
                            ref="mapRef"
                            class-name="overview-map"
                            :class="{ 'is-administrative': baseLayer === 'administrative' }"
                            :regions="mapData.regions"
                            :region-details="dashboard.regions"
                            :region-indicator="indicator"
                            :roads="mapData.roads"
                            :assets="mapAssets"
                            :selected-asset-id="selectedAssetId"
                            :default-layer-visibility="visibleLayers"
                            default-base="administrative"
                            :decorated-regions="true"
                            :show-region-labels="baseLayer === 'administrative'"
                            @region-click="selectedRegion = $event.details"
                            @asset-click="onAssetClick"
                            @map-click="onMapBlankClick"
                        />

                        <MapAssetCard
                            v-if="selectedMapAsset"
                            :asset="selectedMapAsset"
                            :status="selectedMapAsset.status"
                            :reason="selectedMapAsset.restrictionReason"
                            :basic-facts="selectedMapAsset.basicFacts"
                            :damage-level="selectedMapAsset.damageLevel"
                            :damage-probability="selectedMapAsset.damageProbability"
                            :damage-evaluated-at="selectedMapAsset.damageEvaluatedAt"
                            :readonly="true"
                            @close="selectedAssetId = null"
                        />

                        <div class="map-grid-overlay" :class="{ 'is-district-grid': baseLayer === 'administrative' }"></div>

                        <!-- 地图上侧：状态标题 + 行政区搜索框 -->
                        <div class="cm-map-top">
                            <div class="cm-map-caption">
                                <span class="cm-pulse-dot"></span>
                                <span>
                                    {{ selectedRegion?.regionName || '重庆市' }} ·
                                    {{ baseLayer === 'administrative' ? indicatorLabel : baseLayer === 'satellite' ? '卫星地图' : '电子地图' }}
                                </span>
                            </div>

                            <form class="cm-map-search" @submit.prevent="findRegion">
                                <NInput
                                    v-model:value="search"
                                    size="small"
                                    clearable
                                    placeholder="搜索行政区"
                                    aria-label="搜索行政区"
                                />
                                <button type="submit" class="cm-search-btn" title="搜索" aria-label="搜索行政区"><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/></svg></button>
                            </form>
                        </div>

                        <!-- 地图左下角：底图与上下文按钮一上一下（底图在上，指标/图层在下），右侧展示图例 -->
                        <div class="cm-map-bottom-left">
                            <div class="cm-switcher-bar">
                                <div class="cm-pill-group" role="radiogroup" aria-label="底图切换">
                                    <button
                                        v-for="mode in [['administrative', '行政区划'], ['electronic', '电子地图'], ['satellite', '卫星地图']]"
                                        :key="mode[0]"
                                        type="button"
                                        role="radio"
                                        class="cm-pill-btn"
                                        :class="{ 'is-active': baseLayer === mode[0] }"
                                        :aria-checked="baseLayer === mode[0]"
                                        @click="setBaseLayer(mode[0])"
                                    >
                                        {{ mode[1] }}
                                    </button>
                                </div>

                                <div v-if="baseLayer === 'administrative'" class="cm-pill-group" aria-label="行政区指标">
                                    <button
                                        v-for="item in indicatorOptions"
                                        :key="item[0]"
                                        type="button"
                                        class="cm-pill-btn"
                                        :class="{ 'is-active': indicator === item[0] }"
                                        :aria-pressed="indicator === item[0]"
                                        @click="toggleIndicator(item[0])"
                                    >
                                        {{ item[1] }}
                                    </button>
                                </div>
                                <div v-else class="cm-pill-group" aria-label="业务图层开关">
                                    <button
                                        type="button"
                                        class="cm-pill-btn"
                                        :class="{ 'is-active': visibleLayers.roads }"
                                        :aria-pressed="visibleLayers.roads"
                                        @click="setLayer('roads', !visibleLayers.roads)"
                                    >
                                        道路网
                                    </button>
                                    <button
                                        type="button"
                                        class="cm-pill-btn"
                                        :class="{ 'is-active': visibleLayers.assets }"
                                        :aria-pressed="visibleLayers.assets"
                                        @click="setLayer('assets', !visibleLayers.assets)"
                                    >
                                        桥梁隧道
                                    </button>
                                </div>
                            </div>

                            <div
                                v-if="baseLayer === 'administrative' && indicator"
                                class="cm-map-legend"
                                :aria-label="`${indicatorLabel}连续颜色图例`"
                            >
                                <span>低 0</span>
                                <i class="cm-gradient-bar is-low"></i>
                                <span>50 中</span>
                                <i class="cm-gradient-bar is-high"></i>
                                <span>100 高</span>
                            </div>
                            <div v-else-if="baseLayer !== 'administrative' && visibleLayers.assets" class="cm-map-legend" aria-label="桥隧通行状态图例">
                                <span class="cm-legend-dot-item"><i class="is-pass"></i>可通行</span>
                                <span class="cm-legend-dot-item"><i class="is-conditional"></i>条件通行</span>
                                <span class="cm-legend-dot-item"><i class="is-blocked"></i>禁止通行</span>
                                <span class="cm-legend-dot-item"><i class="is-pending"></i>待核查</span>
                            </div>
                        </div>

                        <!-- 地图右下角：仅保留 放大、缩小、恢复 -->
                        <div class="cm-map-bottom-right">
                            <MapTools @zoom-in="mapRef?.zoomIn()" @zoom-out="mapRef?.zoomOut()" @reset="mapRef?.reset()" />
                        </div>
                    </div>
                </section>

                <!-- 底部一栏：保持灾害动态 -->
                <section class="cm-ticker" aria-label="灾害动态">
                    <div class="cm-ticker-label">
                        <span class="cm-alert-dot"></span>
                        <span>灾害动态</span>
                    </div>
                    <div class="cm-ticker-viewport">
                        <div class="cm-ticker-track" :class="{ 'is-still': !dashboard.hazardNotices?.length }">
                            <span v-for="n in tickerNotices" :key="'a-' + n.id" class="cm-ticker-item">
                                {{ n.text }}
                            </span>
                            <span v-for="n in tickerNotices" :key="'b-' + n.id" class="cm-ticker-item" aria-hidden="true">
                                {{ n.text }}
                            </span>
                        </div>
                    </div>
                </section>
            </section>

            <!-- 右侧面板：灾害风险概况 + 路网韧性概况 + 数字人助手 -->
            <aside class="cm-col cm-col-right">
                <CommandCard title="灾害风险概况" card-class="cm-card-risk">
                    <template #extra>
                        <NTag size="small" round :bordered="false" type="warning">桥隧受损</NTag>
                    </template>

                    <div class="cm-risk-summary">
                        <EChart class="cm-risk-pie" :option="damageOption" />
                        <div class="cm-risk-legend">
                            <div v-for="item in dashboard.damageDistribution" :key="item.name" class="cm-risk-legend-row">
                                <i :style="{ background: damageColors[item.name] }"></i>
                                <span>{{ item.name }}（{{ damageRanges[item.name] }}）</span>
                                <strong>{{ item.value }}处</strong>
                            </div>
                        </div>
                    </div>

                    <NScrollbar class="cm-scroll-list">
                        <div
                            v-for="asset in dashboard.damageResults"
                            :key="asset.assetId"
                            class="cm-damage-row"
                            :title="asset.evaluatedAt ? `最近评估：${asset.evaluatedAt}` : '暂无评估结果'"
                        >
                            <strong>{{ asset.assetName }}</strong>
                            <span class="cm-damage-score">
                                {{ asset.damageProbability == null ? '—' : `${Number(asset.damageProbability).toFixed(1)}%` }}
                            </span>
                            <NTag
                                size="small"
                                :bordered="true"
                                :color="{
                                    color: 'rgba(8, 24, 46, 0.85)',
                                    borderColor: damageColors[asset.damageLevel] || '#526f84',
                                    textColor: damageColors[asset.damageLevel] || '#84a7c6'
                                }"
                            >
                                {{ asset.damageLevel || '暂无' }}
                            </NTag>
                        </div>
                        <p v-if="!dashboard.damageResults?.length" class="cm-empty-tip">暂无桥隧设施</p>
                    </NScrollbar>
                </CommandCard>

                <CommandCard title="路网韧性概况" card-class="cm-card-resilience">
                    <template #extra>
                        <NButton v-if="selectedRegion" size="tiny" secondary type="info" @click="showOverall">
                            查看总体
                        </NButton>
                        <NTag size="small" round :bordered="false" :type="resilienceGrade.type">
                            {{ resilienceGrade.label }}
                        </NTag>
                        <NTag size="small" round :bordered="false" type="info">
                            {{ selectedRegion ? selectedRegion.regionName : '重庆市总体' }}
                        </NTag>
                    </template>

                    <div class="cm-resilience-kpis">
                        <div class="cm-resilience-kpi is-cyan">
                            <span>韧性指数</span>
                            <strong>{{ metric.resilienceIndex == null ? '—' : Number(metric.resilienceIndex).toFixed(1) }}</strong>
                        </div>
                        <div class="cm-resilience-kpi is-blue">
                            <span>路网连通度</span>
                            <strong>{{ metric.connectivityScore == null ? '—' : Number(metric.connectivityScore).toFixed(1) }}</strong>
                        </div>
                        <div class="cm-resilience-kpi is-green">
                            <span>灾害恢复能力</span>
                            <strong>{{ metric.recoveryCapacity == null ? '—' : Number(metric.recoveryCapacity).toFixed(1) }}</strong>
                        </div>
                    </div>

                    <div class="cm-radar-wrap">
                        <EChart class="cm-radar-chart" :option="resilienceRadarOption" />
                    </div>
                </CommandCard>

                <CommandCard title="数字人助手" card-class="cm-card-assistant">
                    <template #extra>
                        <NTag size="small" round :bordered="false" type="success">● 在线</NTag>
                    </template>

                    <div v-if="!assistantStageCollapsed" class="cm-assistant-stage">
                        <div class="cm-assistant-avatar" aria-label="韧安助手">
                            <svg viewBox="0 0 88 84" fill="none" aria-hidden="true">
                                <defs>
                                    <linearGradient id="visor" x2=".2" y2="1">
                                        <stop stop-color="#e8ffff"/><stop offset=".56" stop-color="#96e9ff"/><stop offset="1" stop-color="#388cd6"/>
                                    </linearGradient>
                                    <linearGradient id="aiBody" x2="0" y2="1">
                                        <stop stop-color="#318cc4"/><stop offset="1" stop-color="#071d38"/>
                                    </linearGradient>
                                </defs>
                                <ellipse cx="44" cy="72" rx="38" ry="9" stroke="#038abc"/>
                                <ellipse cx="44" cy="70" rx="30" ry="6" fill="#169eda55" stroke="#6bf5ff"/>
                                <path d="M22 67q1-15 22-15t22 15q-20 10-44 0Z" fill="url(#visor)" />
                                <path d="M44 17V8" stroke="#66ecff" stroke-width="2"/>
                                <circle cx="44" cy="7" r="3" fill="#8bffff"/>
                                <rect x="11" y="28" width="66" height="18" rx="7" fill="#00b8ee" stroke="#7cecff"/>
                                <rect x="16" y="14" width="56" height="43" rx="19" fill="url(#visor)"/>
                                <rect x="21" y="22" width="46" height="30" rx="14" fill="url(#aiBody)" stroke="#ccffff"/>
                                <path d="M33 34v5m22-5v5" stroke="#83ffff" stroke-width="4.5" stroke-linecap="round"/>
                                <path d="M40 42q4 4 8 0" stroke="#91faff" stroke-width="2" stroke-linecap="round"/>
                                <path d="M9 12v10M4 17h10M75 2v8M71 6h8" stroke="#6aeafa" stroke-width="1.5"/>
                            </svg>
                        </div>
                        <div class="cm-assistant-bubble">您好，我可以介绍平台功能和评估模块，并协助查询桥隧与路网韧性数据。</div>
                    </div>

                    <div class="cm-chat-box" :hidden="chat.length === 1">
                        <button
                            type="button"
                            class="cm-chat-toggle"
                            @click="assistantStageCollapsed = !assistantStageCollapsed"
                        >
                            {{ assistantStageCollapsed ? '展开形象' : '收起形象' }}
                        </button>
                        <NScrollbar ref="chatScrollRef" class="cm-chat-scroll">
                            <div
                                v-for="(m, i) in chat"
                                :key="i"
                                class="cm-chat-msg"
                                :class="m.role === 'assistant' ? 'is-assistant' : 'is-user'"
                            >
                                {{ m.text }}
                            </div>
                        </NScrollbar>
                    </div>

                    <div class="cm-prompt-row">
                        <button type="button" class="cm-prompt-btn" @click="ask('platform', '平台有哪些功能？')">平台功能</button>
                        <button type="button" class="cm-prompt-btn" @click="ask('map', '地图颜色代表什么？')">地图图例</button>
                        <button type="button" class="cm-prompt-btn" @click="ask('heavy', '如何进行重车评估？')">重车评估</button>
                    </div>

                    <form class="cm-chat-input-row" @submit.prevent="ask('', message)">
                        <NInput
                            v-model:value="message"
                            size="small"
                            :disabled="assistantBusy"
                            placeholder="请输入您想了解的问题"
                        />
                        <NButton attr-type="submit" size="small" type="primary" :loading="assistantBusy">
                            发送
                        </NButton>
                    </form>
                </CommandCard>
            </aside>
        </main>
    </ScreenShell>
</template>
