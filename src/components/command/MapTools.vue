<script setup>
defineProps({ layers: Boolean, expanded: Boolean, hazard: Boolean });
defineEmits(['zoom-in', 'zoom-out', 'reset', 'layers']);
</script>

<template>
    <div class="cm-map-tools" role="group" aria-label="地图控制">
        <button type="button" title="放大" aria-label="放大" @click="$emit('zoom-in')">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12h16M12 4v16" /></svg>
        </button>
        <button type="button" title="缩小" aria-label="缩小" @click="$emit('zoom-out')">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12h16" /></svg>
        </button>
        <button type="button" :title="hazard ? '聚焦灾害源' : '复位'" :aria-label="hazard ? '聚焦灾害源' : '复位'" @click="$emit('reset')">
            <svg viewBox="0 0 24 24" aria-hidden="true">
                <circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="2.5"/>
                <path d="M12 1v4m0 14v4M1 12h4m14 0h4"/>
            </svg>
        </button>
        <button v-if="layers" type="button" title="图层控制" aria-label="图层控制" :aria-expanded="expanded" @click="$emit('layers')">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m2 7 10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5"/></svg>
        </button>
    </div>
</template>
