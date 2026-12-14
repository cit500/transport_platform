import { onBeforeUnmount, onMounted, ref } from 'vue';

const WEEKDAYS = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六'];
const pad = (value) => String(value).padStart(2, '0');

export function useClock() {
    const time = ref('--:--:--');
    const date = ref('----年--月--日 星期-');
    let timer;
    const update = () => {
        const now = new Date();
        time.value = `${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`;
        date.value = `${now.getFullYear()}年${pad(now.getMonth() + 1)}月${pad(now.getDate())}日 ${WEEKDAYS[now.getDay()]}`;
    };
    onMounted(() => {
        update();
        timer = window.setInterval(update, 1000);
    });
    onBeforeUnmount(() => window.clearInterval(timer));
    return { time, date };
}
