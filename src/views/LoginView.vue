<script setup>
import { useRouter } from 'vue-router';
import LoginPanel from '../components/login/LoginPanel.vue';
import { useAuthStore } from '../stores/auth.js';

const router = useRouter();
const auth = useAuthStore();

async function signIn(credentials) {
    await auth.login(credentials);
}

function returnToTarget() {
    router.replace({ name: 'home' });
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
