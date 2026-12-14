<script setup>
import { computed } from 'vue';
import { passabilityLabel } from '../../constants/assetDictionary.js';

const props = defineProps({
    assetType: { type: String, required: true },
    items: { type: Array, default: () => [] },
    resultsMap: { type: Object, default: () => ({}) },
    selectedAssetId: { type: [Number, String], default: null },
    allowResearch: { type: Boolean, default: false },
    loading: { type: Boolean, default: false }
});
const emit = defineEmits(['update:allowResearch', 'batch-run', 'select', 'evaluate']);

const typeLabel = computed(() => (props.assetType === 'TUNNEL' ? '隧道' : '桥梁'));

const rows = computed(() => props.items.map((item, index) => {
    const assessed = props.resultsMap[String(item.assetId)] || null;
    return { item, id: Number(item.assetId), index: index + 1, assessed };
}));

const evaluatedCount = computed(() => rows.value.filter((row) => row.assessed != null).length);

const currentModel = computed(() => {
    const first = Object.values(props.resultsMap).find((x) => x?.modelName);
    return first ? `${first.modelName}${first.modelVersion ? ' · ' + first.modelVersion : ''}` : '';
});

function formatKm(km) {
    return km == null ? '—' : `${Number(km).toFixed(1)} km`;
}
</script>

<template>
<section class="tech-panel asset-eval-panel">
    <h2 class="tech-panel-title">{{ typeLabel }}评估</h2>

    <div class="asset-batch-bar">
        <span class="asset-progress-text">已评 <strong>{{ evaluatedCount }}</strong> / {{ items.length }}</span>
        <button class="asset-action-button primary" :disabled="loading || !items.length" @click="emit('batch-run')">
            {{ loading ? '批量评估中…' : '批量评估' }}
        </button>
    </div>

    <div class="asset-selected-list scroll-region">
        <div v-for="row in rows" :key="row.id"
             class="asset-selected-item is-clickable"
             :class="{ 'has-result': row.assessed, 'is-current': Number(row.id) === Number(selectedAssetId) }"
             @click="emit('select', row.item)">
            <span class="asset-order">{{ row.index }}</span>
            <div class="asset-selected-main">
                <strong :title="row.item.assetName">{{ row.item.assetName || `设施 ${row.id}` }}</strong>
                <span class="asset-dist-tag">{{ formatKm(row.item.distanceKm) }}</span>
                <span v-if="row.assessed" class="damage-badge" :data-ds="row.assessed.damageState">
                    {{ row.assessed.damageState }}
                </span>
            </div>
            <div class="asset-selected-side">
                <span v-if="row.assessed" class="asset-pass-text" :class="'pass-status-' + row.assessed.passabilityStatus">
                    {{ passabilityLabel(row.assessed.passabilityStatus) }}
                </span>
                <button type="button" class="asset-eval-btn" :disabled="loading" @click.stop="emit('evaluate', row.item)">
                    评估
                </button>
            </div>
        </div>
        <p v-if="!rows.length" class="empty-tip">暂无在役{{ typeLabel }}设施。</p>
    </div>

    <div class="asset-panel-meta">
        <label class="research-toggle">
            <input type="checkbox" :checked="allowResearch"
                   @change="emit('update:allowResearch', $event.target.checked)" />
            <span>参考模型</span>
        </label>
        <span v-if="currentModel" class="asset-model-name">{{ currentModel }}</span>
    </div>
</section>
</template>
