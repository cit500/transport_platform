import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router/index.js';
import 'leaflet/dist/leaflet.css';
import './styles/dashboard.css';
import './styles/data-management.css';
import './styles/heavy.css';
import './styles/disaster.css';
import './styles/resilience.css';
import './styles/ui-system.css';
import './styles/map-district.css';
import './styles/asset-modal.css';

createApp(App).use(createPinia()).use(router).mount('#app');
