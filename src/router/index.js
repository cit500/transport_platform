import { createRouter, createWebHistory } from 'vue-router';
import { useAuthStore } from '../stores/auth.js';

const LoginView = () => import('../views/LoginView.vue');
const HomeView = () => import('../views/HomeView.vue');
const HeavyView = () => import('../views/HeavyView.vue');
const DisasterView = () => import('../views/DisasterView.vue');
const ResilienceView = () => import('../views/ResilienceView.vue');
const DataManagementView = () => import('../views/DataManagementView.vue');

function resolveSafeRedirect(raw) {
    if (typeof raw !== 'string') return null;
    if (!raw.startsWith('/') || raw.startsWith('//') || raw.startsWith('/login')) {
        return null;
    }
    return raw;
}

const routes = [
    { path: '/login', name: 'login', component: LoginView, meta: { title: '登录 · 交通网络多灾韧性评价可视化平台', public: true } },
    { path: '/', name: 'home', component: HomeView, meta: { title: '交通网络多灾韧性评价可视化平台' } },
    { path: '/heavy', name: 'heavy', component: HeavyView, meta: { title: '重车通行评估 · 交通网络多灾韧性评价可视化平台' } },
    { path: '/disaster', name: 'disaster', component: DisasterView, meta: { title: '灾害风险评估 · 交通网络多灾韧性评价可视化平台' } },
    { path: '/resilience', name: 'resilience', component: ResilienceView, meta: { title: '路网韧性评估 · 交通网络多灾韧性评价可视化平台' } },
    { path: '/admin/data', name: 'admin-data', component: DataManagementView, meta: { title: '数据管理 · 交通网络多灾韧性评价可视化平台' } },
    { path: '/:pathMatch(.*)*', redirect: '/' }
];

const router = createRouter({ history: createWebHistory(), routes });

router.beforeEach(async (to) => {
    const auth = useAuthStore();
    if (!auth.initialized) {
        await auth.restoreSession();
    }
    if (to.meta?.public) {
        if (auth.isAuthenticated) {
            return resolveSafeRedirect(to.query?.redirect) || { name: 'home' };
        }
        return true;
    }
    if (!auth.isAuthenticated) {
        const query = to.fullPath && to.fullPath !== '/' ? { redirect: to.fullPath } : {};
        return { name: 'login', query };
    }
    return true;
});

router.afterEach((to) => { document.title = to.meta.title || '交通网络多灾韧性评价可视化平台'; });

export default router;
