<script setup>
import { computed, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as echarts from 'echarts/core';
import { LineChart } from 'echarts/charts';
import { GridComponent, LegendComponent, MarkLineComponent, TooltipComponent } from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';

echarts.use([LineChart, GridComponent, LegendComponent, MarkLineComponent, TooltipComponent, CanvasRenderer]);

const props = defineProps({
    curves: { type: Array, default: () => [] },
    currentIm: { type: Number, default: null },
    unit: { type: String, default: 'g' }
});

const element = ref();
let chart;
let observer;

const option = computed(() => {
    const rows = (props.curves || []).filter((row) => !row.invalid);
    const axis = rows.map((row) => Number(row.im));
    const colors = ['#38d9f5', '#f6c85f', '#f59e42', '#f45d6d'];
    const series = [1, 2, 3, 4].map((ds) => ({
        name: `P(DS≥DS${ds})`,
        type: 'line',
        smooth: false,
        symbol: 'none',
        lineStyle: { width: 2.2, color: colors[ds - 1] },
        itemStyle: { color: colors[ds - 1] },
        data: rows.map((row) => row[`exceedanceDS${ds}`])
    }));
    // x 轴是类目轴：markLine 的 xAxis 会被解释为"类目下标"而非数值，
    // 必须把当前 IM 换算成最近采样点的下标，否则虚线永远贴在最左侧。
    let imIndex = null;
    let outOfRange = false;
    if (props.currentIm != null && axis.length >= 2) {
        const min = axis[0];
        const max = axis[axis.length - 1];
        outOfRange = props.currentIm < min || props.currentIm > max;
        const clamped = Math.min(Math.max(props.currentIm, min), max);
        imIndex = Math.round(((clamped - min) / (max - min)) * (axis.length - 1));
    }
    if (imIndex != null && series.length) {
        series[0].markLine = {
            silent: true,
            symbol: 'none',
            label: {
                position: 'insideEndTop',
                distance: [0, 6],
                formatter: `当前 ${props.currentIm} ${props.unit}${outOfRange ? '（超出曲线范围）' : ''}`,
                color: '#ff935c',
                fontSize: 13,
                fontWeight: 600
            },
            lineStyle: { color: '#ff935c', type: 'dashed', width: 1.5 },
            data: [{ xAxis: imIndex }]
        };
    }
    return {
        grid: { left: 56, right: 20, top: 36, bottom: 42 },
        tooltip: {
            trigger: 'axis',
            backgroundColor: 'rgba(6, 22, 42, 0.94)',
            borderColor: 'rgba(56, 189, 248, 0.45)',
            textStyle: { fontSize: 13, color: '#e6f4ff' },
            valueFormatter: (v) => (v == null ? '-' : Number(v).toFixed(4))
        },
        legend: {
            top: 2,
            left: 'center',
            itemHeight: 10,
            itemWidth: 18,
            itemGap: 14,
            textStyle: { fontSize: 13, color: '#d4eaf8' }
        },
        xAxis: {
            type: 'category',
            data: axis,
            name: `IM (${props.unit})`,
            nameLocation: 'middle',
            nameGap: 24,
            nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
            axisLabel: {
                fontSize: 12,
                color: '#b4d0e4',
                formatter: (v) => (Number(v) >= 1 ? Number(v).toFixed(1) : Number(v).toFixed(2))
            },
            axisLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.42)' } }
        },
        yAxis: {
            type: 'value',
            min: 0,
            max: 1,
            name: '超越概率',
            nameLocation: 'middle',
            nameGap: 38,
            nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
            axisLabel: { fontSize: 12, color: '#b4d0e4' },
            splitLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.16)' } }
        },
        series
    };
});

onMounted(() => {
    chart = echarts.init(element.value);
    chart.setOption(option.value, true);
    observer = new ResizeObserver(() => chart?.resize());
    observer.observe(element.value);
});
onActivated(() => chart?.resize());
watch(option, (value) => chart?.setOption(value, true), { deep: true });
onBeforeUnmount(() => { observer?.disconnect(); chart?.dispose(); });
</script>

<template><div ref="element" class="fragility-curve"></div></template>

<style scoped>
.fragility-curve { width: 100%; flex: 1 1 auto; min-height: 150px; }
</style>
