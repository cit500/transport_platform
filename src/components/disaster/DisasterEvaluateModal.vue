<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { api } from '../../services/api.js';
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
} from '../../constants/assetDictionary.js';

const props = defineProps({
    open: { type: Boolean, default: false },
    asset: { type: Object, default: null },
    result: { type: Object, default: null },
    hazardLabel: { type: String, default: '地震' },
    mode: { type: String, default: 'EARTHQUAKE' },
    hazardParams: { type: Object, default: () => ({}) },
    modelHint: { type: String, default: '' },
    evaluating: { type: Boolean, default: false },
    error: { type: String, default: '' }
});

const emit = defineEmits(['close', 'evaluate']);

const detail = ref(null);
const loadingDetail = ref(false);
const detailError = ref('');

const assetId = computed(() => props.asset?.assetId ?? props.asset?.id ?? null);
const assetType = computed(() => detail.value?.assetType || props.asset?.assetType || props.result?.assetType || 'BRIDGE');
const primarySchema = computed(() => (assetType.value === 'TUNNEL' ? TUNNEL_PRIMARY_FIELDS : BRIDGE_PRIMARY_FIELDS));
const secondarySchema = computed(() => (assetType.value === 'TUNNEL' ? TUNNEL_SECONDARY_FIELDS : BRIDGE_SECONDARY_FIELDS));
const distanceDisplay = computed(() => {
    const d = props.result?.distanceKm ?? props.asset?.distanceKm;
    return d == null ? '--' : `${Number(d).toFixed(2)} km`;
});

const baseRows = computed(() => {
    const d = detail.value;
    if (!d) return [];
    return [
        ['设施编码', d.assetCode || '--'],
        ['设施类型', assetTypeLabel(d.assetType)],
        ['所属行政区', d.regionName || d.regionCode || '--'],
        ['服务状态', serviceStatusLabel(d.serviceStatus)],
        ['距灾害源', distanceDisplay.value],
        ['建成年份', d.constructionYear ?? '--'],
        ['道路等级', d.roadClass || '--'],
        ['设计速度', d.designSpeedKmh != null ? `${d.designSpeedKmh} km/h` : '--']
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

const paramRows = computed(() => {
    const p = props.hazardParams || {};
    const rows = [
        ['灾害模式', props.hazardLabel],
        ['灾害源坐标', `${p.longitude ?? '--'}, ${p.latitude ?? '--'}`],
        ['参考模型', p.allowResearch ? '允许使用研究参考模型' : '仅平台默认模型']
    ];
    if (props.mode === 'EARTHQUAKE') {
        rows.push(['地震强度输入', p.groundMotionName ? `地震动 ${p.groundMotionName}` : `统一 PGA ${Number(p.pgaG ?? 0).toFixed(3)} g`]);
    } else {
        const ctx = p.debrisContext || {};
        rows.push(['降雨强度', ctx.intensityMmH != null ? `${ctx.intensityMmH} mm/h` : '由大模型/默认值推导']);
        rows.push(['流域面积', ctx.catchmentAreaKm2 != null ? `${ctx.catchmentAreaKm2} km²` : '--']);
    }
    if (props.result?.modelName) {
        rows.push(['选用模型', `${props.result.modelName}（${props.result.modelVersion || '--'}）`]);
    } else if (props.modelHint) {
        rows.push(['预设模型', props.modelHint]);
    }
    return rows;
});

const stateRows = computed(() => {
    const states = props.result?.stateProbabilities;
    if (!states) return [];
    return [0, 1, 2, 3, 4].map((i) => ({
        label: DS_TEXT[i],
        value: Number(states[`DS${i}`] ?? 0) * 100,
        color: DS_COLORS[i]
    }));
});

const exceedRows = computed(() => {
    const ex = props.result?.exceedanceProbabilities;
    if (!ex) return [];
    return [1, 2, 3, 4].map((i) => ({
        label: `P(≥DS${i})`,
        value: Number(ex[`DS${i}`] ?? 0) * 100
    }));
});

function requestClose() {
    if (!props.evaluating) emit('close');
}

function onKeydown(event) {
    if (props.open && event.key === 'Escape') {
        event.preventDefault();
        requestClose();
    }
}

async function loadArchive(id) {
    detail.value = null;
    detailError.value = '';
    if (!props.open || id == null) return;
    loadingDetail.value = true;
    try {
        detail.value = await api(`/admin/assets/${id}`);
    } catch (e) {
        detailError.value = e.message;
    } finally {
        loadingDetail.value = false;
    }
}

watch(() => [props.open, assetId.value], ([open, id]) => {
    if (open) document.addEventListener('keydown', onKeydown);
    else document.removeEventListener('keydown', onKeydown);
    if (open && id != null) loadArchive(id);
}, { immediate: true });

onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown));
</script>

<template>
<Teleport to="body">
    <div v-if="open && asset" class="unified-modal-overlay" @click.self="requestClose">
        <section class="unified-modal" role="dialog" aria-modal="true" aria-labelledby="disaster-eval-modal-title">
            <header class="unified-modal-head">
                <div class="unified-modal-title">
                    <strong id="disaster-eval-modal-title">{{ detail?.assetName || asset.assetName || '设施' }} · {{ hazardLabel }}评估</strong>
                    <span class="status-pill" :class="assetType === 'TUNNEL' ? 'is-tunnel' : 'is-bridge'">
                        {{ assetTypeLabel(assetType) }}
                    </span>
                    <span v-if="result?.damageState" class="status-pill"
                          :class="result.damageState === 'PENDING_DATA' ? 'is-PENDING_DATA' : 'is-ok'">
                        {{ result.damageState }}
                    </span>
                    <span v-if="result?.passabilityStatus" class="status-pill" :class="'is-' + result.passabilityStatus">
                        {{ passabilityLabel(result.passabilityStatus) }}
                    </span>
                </div>
                <button type="button" class="unified-modal-close" :disabled="evaluating" aria-label="关闭灾害评估弹窗" @click="requestClose">×</button>
            </header>

            <div class="unified-modal-body">
                <p v-if="loadingDetail" class="empty-tip">正在读取设施档案…</p>
                <p v-if="detailError" class="panel-error">设施档案读取失败：{{ detailError }}</p>

                <section v-if="baseRows.length" class="unified-modal-block">
                    <h3>设施基础档案</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in baseRows" :key="row[0]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <section v-if="detail" class="unified-modal-block">
                    <h3>{{ assetType === 'TUNNEL' ? '隧道核心专业属性' : '桥梁核心专业属性' }}</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in primaryRows" :key="row[0]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <details v-if="detail" class="unified-secondary-details">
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

                <section class="unified-modal-block">
                    <h3>本次{{ hazardLabel }}参数与模型</h3>
                    <div class="unified-modal-grid">
                        <template v-for="row in paramRows" :key="row[0]">
                            <span>{{ row[0] }}</span><strong>{{ row[1] }}</strong>
                        </template>
                    </div>
                </section>

                <section v-if="result" class="unified-modal-block">
                    <h3>评估结果与损伤概率</h3>
                    <div class="unified-modal-grid" style="margin-bottom: 10px;">
                        <span>主导损伤状态</span><strong>{{ result.damageState || '--' }}</strong>
                        <span>通行状态</span>
                        <strong :class="'pass-status-' + result.passabilityStatus">{{ passabilityLabel(result.passabilityStatus) }}</strong>
                        <span>综合损伤概率</span><strong>{{ result.damageProbability != null ? `${Number(result.damageProbability).toFixed(1)} %` : '--' }}</strong>
                        <span>强度指标（IM）</span>
                        <strong>{{ result.imValue ?? '--' }} {{ result.imType === 'PGA' ? 'g' : '' }}（{{ result.imType || '--' }}）</strong>
                        <span>适用范围</span>
                        <strong :class="{ 'warn-text': result.extrapolated }">
                            {{ result.extrapolated ? '超出模型验证范围（外推结果）' : '位于模型验证范围内' }}
                        </strong>
                        <span>评估依据</span><strong>{{ result.assessmentReason || '--' }}</strong>
                    </div>
                    <template v-if="stateRows.length">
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
                    </template>
                </section>
                <p v-else class="empty-tip">点击下方「开始评估」计算该设施在当前{{ hazardLabel }}场景下的损伤概率与通行状态。</p>

                <p v-if="error" class="panel-error">{{ error }}</p>
            </div>

            <footer class="unified-modal-foot">
                <span>{{ result ? '评估结果已合并入本页草稿，点击右侧「保存任务」入库' : '单设施评估不覆盖其他设施结果' }}</span>
                <button type="button" class="unified-modal-btn" :disabled="evaluating" @click="requestClose">关闭</button>
                <button type="button" class="unified-modal-btn is-primary" :disabled="evaluating" @click="emit('evaluate', asset)">
                    {{ evaluating ? '评估中…' : result ? '重新评估' : '开始评估' }}
                </button>
            </footer>
        </section>
    </div>
</Teleport>
</template>
