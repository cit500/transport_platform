<script setup>
import { computed, onActivated, onBeforeUnmount, onMounted, ref } from 'vue';
import { NConfigProvider, darkTheme } from 'naive-ui';
import { commandThemeOverrides } from '../../theme/commandTheme.js';
import '../../styles/command-platform.css';

const emit = defineEmits(['resized']);
const viewport = ref();
const scale = ref(1);

// 先让内容在桌面范围内重排。小屏只缩到能容纳紧凑布局，大屏按 1920×1080 放大。
const stageStyle = computed(() => ({
    width: (100 / scale.value) + '%',
    height: (100 / scale.value) + '%',
    transformOrigin: '0 0',
    transform: scale.value === 1 ? 'none' : 'scale(' + scale.value + ')'
}));
let observer;
let frame;
onMounted(() => {
    observer = new ResizeObserver(([entry]) => {
        const { width, height } = entry.contentRect;
        if (!width || !height) return;
        const compact = Math.min(width / 1540, height / 890);
        const large = Math.min(width / 1920, height / 1080);
        scale.value = Math.min(compact, Math.max(1, large));
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => emit('resized'));
    });
    observer.observe(viewport.value);
});
onActivated(() => {
    cancelAnimationFrame(frame);
    frame = requestAnimationFrame(() => emit('resized'));
});
onBeforeUnmount(() => {
    observer?.disconnect();
    cancelAnimationFrame(frame);
});
</script>

<template>
    <NConfigProvider :theme="darkTheme" :theme-overrides="commandThemeOverrides">
        <div ref="viewport" class="cm-screen-viewport">
            <div id="command-screen-stage" class="cm-screen-stage" :style="stageStyle">
                <slot />
            </div>
        </div>
    </NConfigProvider>
</template>
