<script setup>
import { assetTypeLabel, passabilityLabel } from '../constants/assetDictionary.js';

defineProps({
    asset: { type: Object, default: null },
    status: { type: String, default: 'PENDING_DATA' },
    subtitle: { type: String, default: '' },
    reason: { type: String, default: '' },
    damageLevel: { type: String, default: null },
    readonly: { type: Boolean, default: false },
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
    <p v-if="reason" class="map-asset-card-reason">{{ reason }}</p>
    <div v-if="damageLevel !== null" class="map-asset-card-damage">
        <span>最近灾害损伤</span>
        <strong>{{ damageLevel || '暂无' }}</strong>
    </div>
    <div v-if="!readonly" class="map-asset-card-actions">
        <button type="button" @click="emit('detail', asset)">详情</button>
        <button type="button" class="is-primary" :disabled="evaluating" @click="emit('evaluate', asset)">
            {{ evaluating ? '评估中…' : evaluateLabel }}
        </button>
    </div>
</section>
</template>
