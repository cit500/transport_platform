<script setup>
import { nextTick, onBeforeUnmount, onMounted } from 'vue';
import { NConfigProvider, darkTheme } from 'naive-ui';
import autofit from 'autofit.js';
import { commandThemeOverrides } from '../../theme/commandTheme.js';
import '../../styles/command-platform.css';

const emit = defineEmits(['resized']);

function handleResize() {
    window.requestAnimationFrame(() => {
        window.dispatchEvent(new Event('resize'));
        emit('resized');
    });
}

onMounted(async () => {
    autofit.init(
        {
            dw: 1920,
            dh: 1080,
            el: '#command-screen-stage',
            resize: true,
            limit: 0.02
        },
        false
    );
    await nextTick();
    emit('resized');
    window.addEventListener('resize', handleResize);
});

onBeforeUnmount(() => {
    window.removeEventListener('resize', handleResize);
    autofit.off('#command-screen-stage');
});
</script>

<template>
    <NConfigProvider :theme="darkTheme" :theme-overrides="commandThemeOverrides">
        <div class="cm-screen-viewport">
            <div id="command-screen-stage" class="cm-screen-stage">
                <slot />
            </div>
        </div>
    </NConfigProvider>
</template>
