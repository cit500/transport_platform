<script setup>
import { computed, h } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NDropdown } from 'naive-ui';
import { useClock } from '../../composables/useClock.js';
import { useAuthStore } from '../../stores/auth.js';
import { useUiStore } from '../../stores/platform.js';

const router = useRouter();
const route = useRoute();
const auth = useAuthStore();
const ui = useUiStore();
const { time, date } = useClock();

const active = computed(() => route.name);
const userLabel = computed(() => auth.user?.displayName || auth.user?.username || '管理员');
const go = (name) => router.push({ name });

const navItems = [
    { name: 'home', label: '首页' },
    { name: 'heavy', label: '重车通行评估' },
    { name: 'disaster', label: '灾害风险评估' },
    { name: 'resilience', label: '路网韧性评估' }
];

const dropdownOptions = [
    { label: '个人信息', key: 'profile' },
    { label: '数据管理', key: 'data' },
    { label: '系统设置', key: 'settings' },
    { type: 'divider', key: 'd1' },
    {
        label: () => h('span', { style: 'color: #ff8e99' }, '退出登录'),
        key: 'logout'
    }
];

async function onAdminSelect(key) {
    if (key === 'data') {
        router.push({ name: 'admin-data' });
        return;
    }
    if (key === 'profile') {
        const username = auth.user?.username || 'admin';
        const displayName = auth.user?.displayName || '平台管理员';
        ui.toast(`当前账号：${username}（${displayName} · 管理员权限）`);
        return;
    }
    if (key === 'logout') {
        await auth.logout();
        ui.toast('已退出登录');
        router.replace({ name: 'login' });
        return;
    }
    ui.toast('系统设置功能将在后续接入');
}
</script>

<template>
    <header class="cm-header">
        <svg class="cm-header-svg" viewBox="0 0 1920 124" preserveAspectRatio="none" aria-hidden="true">
            <defs>
                <linearGradient id="cm-hdr-fill" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stop-color="#0d294d" stop-opacity="0.92" />
                    <stop offset="100%" stop-color="#061428" stop-opacity="0.72" />
                </linearGradient>
                <linearGradient id="cm-hdr-crown" x1="0" y1="0" x2="1" y2="0">
                    <stop offset="0%" stop-color="#2275c7" stop-opacity="0.06" />
                    <stop offset="28%" stop-color="#2994e6" stop-opacity="0.28" />
                    <stop offset="50%" stop-color="#38d9f5" stop-opacity="0.34" />
                    <stop offset="72%" stop-color="#2994e6" stop-opacity="0.28" />
                    <stop offset="100%" stop-color="#2275c7" stop-opacity="0.06" />
                </linearGradient>
                <linearGradient id="cm-hdr-stroke" x1="0" y1="0" x2="1" y2="0">
                    <stop offset="0%" stop-color="#2068a8" stop-opacity="0.35" />
                    <stop offset="26%" stop-color="#38d9f5" stop-opacity="0.88" />
                    <stop offset="50%" stop-color="#9cf2ff" stop-opacity="1" />
                    <stop offset="74%" stop-color="#38d9f5" stop-opacity="0.88" />
                    <stop offset="100%" stop-color="#2068a8" stop-opacity="0.35" />
                </linearGradient>
            </defs>
            <path d="M0 0 H1920 V64 H1374 L1346 73 H574 L546 64 H0 Z" fill="url(#cm-hdr-fill)" />
            <path d="M560 0 H1360 L1338 73 H582 Z" fill="url(#cm-hdr-crown)" />
            <path d="M0 64 H546 L574 73 H1346 L1374 64 H1920" fill="none" stroke="url(#cm-hdr-stroke)" stroke-width="1.6" />
            <path d="M840 73 H1080" stroke="#7ff1ff" stroke-width="3" stroke-linecap="round" />
            <g stroke="#38d9f5" stroke-width="2" stroke-opacity="0.55">
                <path d="M512 56 l8 -10 M524 56 l8 -10 M536 56 l8 -10" />
                <path d="M1384 56 l-8 -10 M1396 56 l-8 -10 M1408 56 l-8 -10" />
            </g>
        </svg>

        <!-- 左翼：单位名称 + 右侧天气 -->
        <div class="cm-hdr-left">
            <svg class="cm-brand-logo" viewBox="0 0 100 76" aria-hidden="true">
                <path fill="currentColor" opacity="0.92" d="M36 48Q44 4 47 1Q51 5 56 44L50 44 46 23 42 46Z" />
                <path fill="currentColor" opacity="0.62" d="M1 57Q49 31 99 48Q56 41 5 66ZM15 70Q42 49 92 52Q54 56 35 73Z" />
                <path fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" d="M5 54 46 10 95 46M17 51 46 15 82 44M28 48 46 20 69 43" />
            </svg>
            <div class="cm-brand-row">
                <strong>招商局重庆交通科研设计院有限公司</strong>
                <i class="cm-brand-sep" aria-hidden="true"></i>
                <span class="cm-brand-weather">🌦 重庆 · 多云 26℃</span>
            </div>
        </div>

        <!-- 中央主标题（无英文副标题） -->
        <div class="cm-hdr-title">
            <h1>交通网络多灾韧性评价可视化平台</h1>
        </div>

        <!-- 右翼：日期、时钟与管理员菜单 -->
        <div class="cm-hdr-right">
            <div class="cm-clock" aria-label="系统时间">
                <svg class="cm-clock-cal" viewBox="0 0 24 24" aria-hidden="true">
                    <rect x="3" y="4" width="18" height="17" rx="2" />
                    <path d="M8 2v4M16 2v4M3 10h18" />
                </svg>
                <span class="cm-clock-date">{{ date }}</span>
                <strong class="cm-clock-time">{{ time }}</strong>
            </div>

            <i class="cm-hdr-sep" aria-hidden="true"></i>

            <NDropdown trigger="click" placement="bottom-end" :options="dropdownOptions" @select="onAdminSelect">
                <button
                    type="button"
                    class="cm-admin-trigger"
                    :class="{ 'is-active': active === 'admin-data' }"
                    :title="userLabel"
                >
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                        <circle cx="12" cy="8" r="4" />
                        <path d="M4 20c0-3.5 3.6-5.5 8-5.5s8 2 8 5.5" />
                    </svg>
                    <span>{{ userLabel }}</span>
                    <em aria-hidden="true">⌄</em>
                </button>
            </NDropdown>
        </div>

        <!-- 嵌于中央下方：更大字号与更大间距的四项导航菜单 -->
        <nav class="cm-subnav" aria-label="平台主导航">
            <button
                v-for="item in navItems"
                :key="item.name"
                type="button"
                class="cm-subnav-btn"
                :class="{ 'is-active': active === item.name }"
                @click="go(item.name)"
            >
                <svg v-if="item.name === 'home'" viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M3 11.5 12 4l9 7.5" />
                    <path d="M6 10v10h12V10" />
                    <path d="M10 20v-5h4v5" />
                </svg>
                <svg v-else-if="item.name === 'heavy'" viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M2 16V6h12v10H2Zm12-7h4l3 4v3h-7V9Z" />
                    <circle cx="6.5" cy="17.5" r="2" />
                    <circle cx="17.5" cy="17.5" r="2" />
                </svg>
                <svg v-else-if="item.name === 'disaster'" viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M12 3 4 6.5v5.5c0 5 3.6 8.3 8 9.5 4.4-1.2 8-4.5 8-9.5V6.5L12 3Z" />
                    <path d="M6.5 12h3l1.7-3.5L13 15l1.6-3h2.9" />
                </svg>
                <svg v-else viewBox="0 0 24 24" aria-hidden="true">
                    <circle cx="5.5" cy="16.5" r="2.2" />
                    <circle cx="12" cy="6.5" r="2.2" />
                    <circle cx="18.5" cy="16.5" r="2.2" />
                    <path d="M7 14.6 10.6 8.4M13.4 8.4 17 14.6M7.7 16.5h8.6" />
                </svg>
                <span>{{ item.label }}</span>
            </button>
        </nav>
    </header>
</template>
