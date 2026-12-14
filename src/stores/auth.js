import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { api } from '../services/api.js';
import { usePlatformStore } from './platform.js';

export const useAuthStore = defineStore('auth', () => {
    const user = ref(null);
    const expiresAt = ref(null);
    const allowAnyLogin = ref(true);
    const initialized = ref(false);
    let restorePromise = null;

    const isAuthenticated = computed(() => Boolean(user.value));

    function applySession(data) {
        user.value = data?.user || null;
        expiresAt.value = data?.expiresAt || null;
        if (typeof data?.allowAnyLogin === 'boolean') {
            allowAnyLogin.value = data.allowAnyLogin;
        }
        initialized.value = true;
    }

    function clearSession() {
        user.value = null;
        expiresAt.value = null;
        initialized.value = true;
        usePlatformStore().resetCache();
    }

    async function restoreSession(force = false) {
        if (!force && initialized.value) {
            return user.value;
        }
        if (restorePromise) {
            return restorePromise;
        }
        restorePromise = api('/auth/me')
            .then((data) => {
                applySession(data);
                return user.value;
            })
            .catch((error) => {
                if (error?.status === 401) {
                    user.value = null;
                    expiresAt.value = null;
                    initialized.value = true;
                    return null;
                }
                user.value = null;
                expiresAt.value = null;
                initialized.value = true;
                return null;
            })
            .finally(() => {
                restorePromise = null;
            });
        return restorePromise;
    }

    async function login({ username = '', password = '' } = {}) {
        const data = await api('/auth/login', {
            method: 'POST',
            body: JSON.stringify({ username, password })
        });
        applySession(data);
        return data.user;
    }

    async function logout() {
        try {
            await api('/auth/logout', { method: 'POST' });
        } catch {
            // 即使后端会话已过期或不可达，也必须清理前端登录态
        } finally {
            clearSession();
        }
    }

    return {
        user,
        expiresAt,
        allowAnyLogin,
        initialized,
        isAuthenticated,
        restoreSession,
        login,
        logout,
        clearSession
    };
});
