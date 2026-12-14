import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router/index.js';
import { setUnauthorizedHandler } from './services/api.js';
import { useAuthStore } from './stores/auth.js';
import { useUiStore } from './stores/platform.js';
import 'leaflet/dist/leaflet.css';
import './styles/dashboard.css';
import './styles/data-management.css';
import './styles/heavy.css';
import './styles/disaster.css';
import './styles/resilience.css';
import './styles/ui-system.css';
import './styles/map-district.css';
import './styles/asset-modal.css';

const pinia = createPinia();
const app = createApp(App);
app.use(pinia).use(router);

let handlingUnauthorized = false;
setUnauthorizedHandler(async () => {
    const auth = useAuthStore(pinia);
    const ui = useUiStore(pinia);
    const hadSession = auth.isAuthenticated;
    auth.clearSession();
    const current = router.currentRoute.value;
    if (current.name === 'login' || handlingUnauthorized) return;
    handlingUnauthorized = true;
    try {
        if (hadSession) {
            ui.toast('登录状态已过期，请重新登录', 'warn');
        }
        const query = current.fullPath && current.fullPath !== '/' ? { redirect: current.fullPath } : {};
        await router.replace({ name: 'login', query });
    } finally {
        handlingUnauthorized = false;
    }
});

app.mount('#app');
