<script setup>
import { assetTypeLabel, passabilityLabel } from '../constants/assetDictionary.js';

defineProps({
    asset: { type: Object, default: null },
    status: { type: String, default: 'PENDING_DATA' },
    subtitle: { type: String, default: '' },
    reason: { type: String, default: '' },
    basicFacts: { type: Array, default: () => [] },
    damageLevel: { type: String, default: null },
    damageProbability: { type: [Number, String], default: null },
    damageEvaluatedAt: { type: String, default: '' },
    readonly: { type: Boolean, default: false },
    showDetailAction: { type: Boolean, default: true },
    evaluateLabel: { type: String, default: '评估' },
    evaluating: { type: Boolean, default: false }
});

const emit = defineEmits(['detail', 'evaluate', 'close']);
</script>

<template>
<section v-if="asset" class="map-asset-card" role="region" aria-label="选中设施浮卡">
    <header class="map-asset-card-head">
        <div class="map-asset-card-title">
            <strong>{{ asset.assetName || asset.name || '交通设施' }}</strong>
            <span class="status-pill" :class="asset.assetType === 'TUNNEL' ? 'is-tunnel' : 'is-bridge'">
                {{ assetTypeLabel(asset.assetType) }}
            </span>
        </div>
        <button type="button" class="map-asset-card-close" title="关闭浮卡" aria-label="关闭浮卡" @click="emit('close')">×</button>
    </header>
    <div class="map-asset-card-meta">
        <span class="status-pill" :class="'is-' + (status || 'PENDING_DATA')">
            {{ passabilityLabel(status || 'PENDING_DATA') }}
        </span>
        <span v-if="asset.assetCode">{{ asset.assetCode }}</span>
        <span v-if="subtitle">{{ subtitle }}</span>
    </div>
    <div v-if="basicFacts?.length" class="map-asset-card-facts">
        <div v-for="fact in basicFacts" :key="fact.label" class="map-asset-fact-item">
            <span>{{ fact.label }}</span>
            <strong>{{ fact.value }}</strong>
        </div>
    </div>
    <p v-if="reason" class="map-asset-card-reason">{{ reason }}</p>
    <div v-if="damageLevel !== null" class="map-asset-card-damage">
        <span>最近灾害风险</span>
        <div class="map-asset-card-damage-vals">
            <strong :class="damageLevel ? `ds-${damageLevel}` : ''">{{ damageLevel || '暂无' }}</strong>
            <small v-if="damageProbability != null">受损率 {{ Number(damageProbability).toFixed(1) }}%</small>
            <small v-if="damageEvaluatedAt">{{ String(damageEvaluatedAt).slice(0, 10) }}</small>
        </div>
    </div>
    <div v-if="!readonly" class="map-asset-card-actions">
        <button v-if="showDetailAction" type="button" @click="emit('detail', asset)">详情</button>
        <button type="button" class="is-primary" :disabled="evaluating" @click="emit('evaluate', asset)">
            {{ evaluating ? '评估中…' : evaluateLabel }}
        </button>
    </div>
</section>
</template>
