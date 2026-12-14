<script setup>
import { useRoute, useRouter } from 'vue-router';
import LoginPanel from '../components/login/LoginPanel.vue';
import { useAuthStore } from '../stores/auth.js';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();

async function signIn(credentials) {
    await auth.login(credentials);
}

function resolveSafeRedirect(raw) {
    if (typeof raw !== 'string') return '/';
    if (!raw.startsWith('/') || raw.startsWith('//') || raw.startsWith('/login')) {
        return '/';
    }
    return raw;
}

function returnToTarget() {
    const target = resolveSafeRedirect(route.query.redirect);
    if (target === '/') {
        router.replace({ name: 'home' });
    } else {
        router.replace(target);
    }
}
</script>

<template>
    <LoginPanel
        :authenticate="signIn"
        :allow-empty="true"
        reset-hint="初版体验模式可直接点击登录；如需重置正式账号密码请联系平台管理员。"
        @authenticated="returnToTarget"
    />
</template>
