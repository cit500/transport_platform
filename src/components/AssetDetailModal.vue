<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { api } from '../services/api.js';
import {
    BRIDGE_PRIMARY_FIELDS,
    BRIDGE_SECONDARY_FIELDS,
    DS_COLORS,
    DS_TEXT,
    TUNNEL_PRIMARY_FIELDS,
    TUNNEL_SECONDARY_FIELDS,
    assetTypeLabel,
    formatAssetFieldValue,
    passabilityLabel,
    serviceStatusLabel
} from '../constants/assetDictionary.js';

const props = defineProps({
    assetId: { type: [Number, String], default: null },
    mode: { type: String, default: 'disaster' },
    disasterResult: { type: Object, default: null },
    distanceKm: { type: [Number, String], default: null },
    hazardLabel: { type: String, default: '地震' },
    modelHint: { type: String, default: '' },
    heavyAssessment: { type: Object, default: null },
    showEvaluateAction: { type: Boolean, default: false }
});

const emit = defineEmits(['close', 'evaluate']);

const detail = ref(null);
const loading = ref(false);
const loadError = ref('');

const assetType = computed(() => detail.value?.assetType || props.disasterResult?.assetType || 'BRIDGE');
const primarySchema = computed(() => (assetType.value === 'TUNNEL' ? TUNNEL_PRIMARY_FIELDS : BRIDGE_PRIMARY_FIELDS));
const secondarySchema = computed(() => (assetType.value === 'TUNNEL' ? TUNNEL_SECONDARY_FIELDS : BRIDGE_SECONDARY_FIELDS));

const baseRows = computed(() => {
    const d = detail.value;
    if (!d) return [];
    const coord = d.longitude != null && d.latitude != null
        ? `${Number(d.longitude).toFixed(4)}, ${Number(d.latitude).toFixed(4)}`
        : '--';
    return [
        ['设施编码', d.assetCode || '--'],
        ['设施类型', assetTypeLabel(d.assetType)],
        ['所属行政区', d.regionName || d.regionCode || '--'],
        ['服务状态', serviceStatusLabel(d.serviceStatus)],
        ...(props.mode === 'disaster' ? [['距灾害源', (props.disasterResult?.distanceKm ?? props.distanceKm) != null ? `${Number(props.disasterResult?.distanceKm ?? props.distanceKm).toFixed(2)} km` : '--']] : []),
        ['建成年份', d.constructionYear ?? '--'],
        ['道路等级', d.roadClass || '--'],
        ['设计速度', d.designSpeedKmh != null ? `${d.designSpeedKmh} km/h` : '--'],
        ['车道数', d.laneCount != null ? `${d.laneCount}` : '--'],
        ['基线技术状况', d.baselineConditionLevel || '--'],
        ['基线检查日期', d.baselineInspectionDate || '--'],
        ['空间坐标', coord]
    ];
});

const primaryRows = computed(() => {
    const raw = detail.value?.detail || {};
    return primarySchema.value.map(([key, label]) => [label, formatAssetFieldValue(key, raw[key])]);
});

const secondaryRows = computed(() => {
    const raw = detail.value?.detail || {};
    return secondarySchema.value.map(([key, label]) => ({
        key,
        label,
        value: formatAssetFieldValue(key, raw[key]),
        filled: raw[key] != null && raw[key] !== ''
    }));
});

const filledSecondaryCount = computed(() => secondaryRows.value.filter((item) => item.filled).length);

const roadRows = computed(() => (detail.value?.roads || []).map((r) => [
    r.roadName || r.roadRef || `道路 #${r.roadEdgeId}`,
    [
        r.relationType === 'PRIMARY' ? '主边' : '关联边',
        r.roadClass,
        r.designSpeedKmh != null ? `${r.designSpeedKmh} km/h` : null,
        r.laneCount != null ? `${r.laneCount} 车道` : null,
        r.lengthM != null ? `${Number(r.lengthM).toFixed(0)} m` : null
    ].filter(Boolean).join(' · ')
]));

const stateRows = computed(() => {
    const states = props.disasterResult?.stateProbabilities;
    if (!states) return [];
    return [0, 1, 2, 3, 4].map((i) => ({
        label: DS_TEXT[i],
        value: Number(states[`DS${i}`] ?? 0) * 100,
        color: DS_COLORS[i]
    }));
});

const exceedRows = computed(() => {
    const ex = props.disasterResult?.exceedanceProbabilities;
    if (!ex) return [];
    return [1, 2, 3, 4].map((i) => ({
        label: `P(≥DS${i})`,
        value: Number(ex[`DS${i}`] ?? 0) * 100
    }));
});

const resolvedModel = computed(() => {
    const r = props.disasterResult;
    if (r?.modelName) {
        return {
            name: r.modelName,
            version: r.modelVersion || '--',
            evaluated: true,
            imType: r.imType,
            imValue: r.imValue,
            extrapolated: !!r.extrapolated
        };
    }
    return { name: props.modelHint || '尚未确定', version: '--', evaluated: false };
});

const heavySourceLabel = computed(() => {
    const h = props.heavyAssessment;
    if (!h) return '';
    return h.source === 'MANUAL_OVERRIDE' || h.source === 'MANUAL_SIMULATION' ? '人工调整' : '规则判定';
});

function onKeydown(event) {
    if (props.assetId != null && event.key === 'Escape') {
        event.preventDefault();
        emit('close');
    }
}

async function loadAsset(id) {
    detail.value = null;
    loadError.value = '';
    if (id == null) return;
    loading.value = true;
    try {
        detail.value = await api(`/admin/assets/${id}`);
    } catch (e) {
        loadError.value = e.message;
    } finally {
        loading.value = false;
    }
}

watch(() => props.assetId, (id) => {
    if (id != null) document.addEventListener('keydown', onKeydown);
    else document.removeEventListener('keydown', onKeydown);
    loadAsset(id);
}, { immediate: true });

onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown));
</script>

<template>
<Teleport to="body">
    <div v-if="assetId != null" class="unified-modal-overlay" @click.self="emit('close')">
        <section class="unified-modal" role="dialog" aria-modal="true" aria-labelledby="unified-asset-title">
            <header class="unified-modal-head">
                <div class="unified-modal-title">
                    <strong id="unified-asset-title">{{ detail?.assetName || disasterResult?.assetName || '设施详情' }}</strong>
                    <span class="status-pill" :class="assetType === 'TUNNEL' ? 'is-tunnel' : 'is-bridge'">
                        {{ assetTypeLabel(assetType) }}
                    </span>
                    <span v-if="mode === 'disaster' && disasterResult?.damageState" class="status-pill"
                          :class="disasterResult.damageState === 'PENDING_DATA' ? 'is-PENDING_DATA' : 'is-ok'">
                        {{ disasterResult.damageState }}
                    </span>
                    <span v-if="mode === 'heavy' && heavyAssessment?.effectiveStatus" class="status-pill"
                          :class="'is-' + heavyAssessment.effectiveStatus">
                        {{ passabilityLabel(heavyAssessment.effectiveStatus) }}
                    </span>
                </div>
                <button type="button" class="unified-modal-close" aria-label="关闭设施详情" @click="emit('close')">×</button>
            </header>

            <div class="unified-modal-body">
                <p v-if="loading" class="empty-tip">正在读取设施档案…</p>
                <p v-if="loadError" class="panel-error">设施档案读取失败：{{ loadError }}</p>

                <section v-if="baseRows.length" class="unified-modal-block">
                    <h3>基础信息</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in baseRows" :key="row[0]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <section class="unified-modal-block">
                    <h3>{{ assetType === 'TUNNEL' ? '隧道核心专业属性' : '桥梁核心专业属性' }}</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in primaryRows" :key="row[0]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <details class="unified-secondary-details">
                    <summary>
                        <span>更多专业参数（二级字段）</span>
                        <small>已填 {{ filledSecondaryCount }} / {{ secondaryRows.length }} 项</small>
                    </summary>
                    <div class="unified-modal-grid">
                        <template v-for="row in secondaryRows" :key="row.key">
                            <span>{{ row.label }}</span><strong>{{ row.value }}</strong>
                        </template>
                    </div>
                </details>

                <section v-if="roadRows.length" class="unified-modal-block">
                    <h3>关联路网（道路等级与限速由路网边派生）</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in roadRows" :key="row[0] + row[1]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <template v-if="mode === 'disaster'">
                    <section class="unified-modal-block">
                        <h3>本次{{ hazardLabel }}评估所用模型</h3>
                        <div class="unified-modal-grid">
                            <span>模型名称</span><strong>{{ resolvedModel.name }}</strong>
                            <span>模型版本</span><strong>{{ resolvedModel.version }}</strong>
                            <template v-if="resolvedModel.evaluated">
                                <span>强度指标类型</span><strong>{{ resolvedModel.imType || '--' }}</strong>
                                <span>强度指标取值</span><strong>{{ resolvedModel.imValue ?? '--' }}{{ resolvedModel.imType === 'PGA' ? ' g' : '' }}</strong>
                                <span>适用范围</span>
                                <strong :class="{ 'warn-text': resolvedModel.extrapolated }">
                                    {{ resolvedModel.extrapolated ? '超出模型验证范围（外推）' : '位于模型验证范围内' }}
                                </strong>
                            </template>
                            <template v-else>
                                <span>评估状态</span><strong>尚未评估，显示当前默认模型</strong>
                            </template>
                        </div>
                    </section>

                    <section v-if="stateRows.length" class="unified-modal-block">
                        <h3>损伤状态概率分布</h3>
                        <div v-for="row in stateRows" :key="row.label" class="asset-ds-row">
                            <span class="asset-ds-label">{{ row.label }}</span>
                            <div class="asset-ds-track">
                                <i :style="{ width: row.value + '%', background: row.color }"></i>
                            </div>
                            <strong>{{ row.value.toFixed(1) }}%</strong>
                        </div>
                        <div v-if="exceedRows.length" class="asset-exceed-row">
                            <span v-for="row in exceedRows" :key="row.label">{{ row.label }} = {{ row.value.toFixed(1) }}%</span>
                        </div>
                    </section>

                    <section v-if="disasterResult" class="unified-modal-block">
                        <h3>评估结论与建议</h3>
                        <div class="unified-modal-grid">
                            <span>通行状态</span><strong>{{ passabilityLabel(disasterResult.passabilityStatus) }}</strong>
                            <span>损伤概率</span><strong>{{ disasterResult.damageProbability != null ? `${Number(disasterResult.damageProbability).toFixed(1)} %` : '--' }}</strong>
                            <span>距灾害源</span><strong>{{ disasterResult.distanceKm ?? '--' }} km</strong>
                            <span>评估依据</span><strong>{{ disasterResult.assessmentReason || '--' }}</strong>
                            <span>处置建议</span><strong>{{ disasterResult.recommendedAction || '--' }}</strong>
                        </div>
                    </section>
                </template>

                <section v-if="mode === 'heavy' && heavyAssessment" class="unified-modal-block">
                    <h3>重车通行判定结果</h3>
                    <div class="unified-modal-grid">
                        <span>通行状态</span>
                        <strong :class="'pass-status-' + heavyAssessment.effectiveStatus">
                            {{ passabilityLabel(heavyAssessment.effectiveStatus) }}
                        </strong>
                        <span>判定来源</span><strong>{{ heavySourceLabel }}</strong>
                        <span>评估车辆</span><strong>{{ heavyAssessment.vehicle?.profileName || '--' }}</strong>
                        <span>记录编号</span><strong>{{ heavyAssessment.savedAssessmentId ? `#${heavyAssessment.savedAssessmentId}` : '未保存' }}</strong>
                        <span>判定依据</span><strong>{{ heavyAssessment.overrideReason || heavyAssessment.explanation || '--' }}</strong>
                        <span>处置建议</span><strong>{{ heavyAssessment.recommendedAction || '--' }}</strong>
                    </div>
                </section>
            </div>

            <footer class="unified-modal-foot">
                <span>{{ detail?.assetCode || '' }}</span>
                <button v-if="showEvaluateAction && detail" type="button" class="unified-modal-btn is-primary"
                        @click="emit('evaluate', detail)">
                    {{ mode === 'heavy' ? '通行评估' : '立即评估' }}
                </button>
                <button type="button" class="unified-modal-btn" @click="emit('close')">关闭</button>
            </footer>
        </section>
    </div>
</Teleport>
</template>
