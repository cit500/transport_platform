<script setup>
import { ref, watch } from 'vue';
import { RouterView } from 'vue-router';
import ToastHost from './components/ToastHost.vue';
import { useAuthStore } from './stores/auth.js';

const KEEP_ALIVE_VIEWS = ['HomeView', 'HeavyView', 'DisasterView', 'ResilienceView', 'DataManagementView'];
const auth = useAuthStore();
const keepAliveKey = ref(0);

watch(() => auth.isAuthenticated, (authed, prev) => {
    if (prev && !authed) {
        keepAliveKey.value += 1;
    }
});
</script>

<template>
    <RouterView v-slot="{ Component }">
        <KeepAlive :key="keepAliveKey" :include="KEEP_ALIVE_VIEWS">
            <component :is="Component" />
        </KeepAlive>
    </RouterView>
    <ToastHost />
</template>
