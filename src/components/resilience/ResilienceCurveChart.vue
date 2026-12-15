<script setup>
import { computed, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as echarts from 'echarts/core';
import { LineChart } from 'echarts/charts';
import {
    DataZoomComponent,
    GridComponent,
    LegendComponent,
    MarkLineComponent,
    MarkPointComponent,
    TooltipComponent
} from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';

echarts.use([
    LineChart,
    DataZoomComponent,
    GridComponent,
    LegendComponent,
    MarkLineComponent,
    MarkPointComponent,
    TooltipComponent,
    CanvasRenderer
]);

const props = defineProps({
    mode: { type: String, default: 'network' }, // 'network' | 'asset'
    timeline: { type: Array, default: () => [] },
    assetCurve: { type: Object, default: null },
    horizonDay: { type: Number, default: 180 },
    t90Day: { type: Number, default: null },
    currentDay: { type: Number, default: null }
});

const element = ref();
let chart;
let observer;

const option = computed(() => {
    const defaultWindow = Math.max(30, Number(props.horizonDay || 180));
    const toPct = (v) => Math.round(Number(v || 0) * 1000) / 10;

    if (props.mode === 'asset' && props.assetCurve?.points?.length) {
        const pts = [...props.assetCurve.points].sort((a, b) => Number(a.day) - Number(b.day));
        const maxDay = Math.max(defaultWindow, Number(pts[pts.length - 1]?.day || defaultWindow));
        const data = pts.map((p) => [Number(p.day), toPct(p.value)]);

        const assetMarkPoints = pts
            .filter((p) => p.stage === '应急抢通' || p.stage === '永久完工')
            .map((p) => ({
                name: p.stage,
                coord: [Number(p.day), toPct(p.value)],
                symbol: 'circle',
                symbolSize: 8,
                itemStyle: {
                    color: p.stage === '应急抢通' ? '#ef4444' : '#16a34a',
                    borderColor: '#ffffff',
                    borderWidth: 1.5
                },
                label: {
                    position: p.stage === '应急抢通' ? 'bottom' : 'insideTopRight',
                    distance: 7,
                    fontSize: 12,
                    fontWeight: 700,
                    color: p.stage === '应急抢通' ? '#ff7b7b' : '#35da87',
                    backgroundColor: 'rgba(4, 20, 38, 0.9)',
                    padding: [2, 6],
                    borderRadius: 4,
                    formatter: p.stage === '应急抢通'
                        ? `抢通 ${p.day}d (80%)`
                        : `完工 ${p.day}d (100%)`
                }
            }));

        const markLines = [];
        if (props.currentDay != null && Number.isFinite(Number(props.currentDay))) {
            const clamped = Math.max(0, Math.min(maxDay, Number(props.currentDay)));
            const nearRight = clamped >= maxDay * 0.84;
            markLines.push({ xAxis: clamped, label: { show: false }, lineStyle: { color: '#ff9c4d', type: 'dashed', width: 1.6 } });
            assetMarkPoints.push({
                name: '当前时刻',
                coord: [clamped, 24],
                symbol: 'circle',
                symbolSize: 6,
                itemStyle: { color: '#ff9c4d' },
                label: {
                    position: nearRight ? 'left' : 'right',
                    distance: 6,
                    formatter: `第 ${Math.round(clamped)} 天`,
                    color: '#ff9c4d',
                    backgroundColor: 'rgba(4, 20, 38, 0.9)',
                    borderColor: 'rgba(255, 156, 77, 0.55)',
                    borderWidth: 1,
                    padding: [2, 6],
                    borderRadius: 3,
                    fontSize: 12,
                    fontWeight: 600
                }
            });
        }

        return {
            grid: { left: 54, right: 24, top: 38, bottom: 38 },
            dataZoom: [
                {
                    type: 'inside',
                    xAxisIndex: 0,
                    filterMode: 'none',
                    startValue: 0,
                    endValue: Math.min(defaultWindow, maxDay),
                    zoomOnMouseWheel: true,
                    moveOnMouseMove: true,
                    moveOnMouseWheel: false
                }
            ],
            tooltip: {
                trigger: 'axis',
                backgroundColor: 'rgba(6, 22, 42, 0.94)',
                borderColor: 'rgba(56, 189, 248, 0.45)',
                textStyle: { fontSize: 13, color: '#e6f4ff' },
                formatter(params) {
                    if (!params?.length) return '';
                    const [d, v] = params[0].data || [0, 0];
                    return `<div style="color:#7ee6ff;font-weight:600;">${props.assetCurve.assetName}（${props.assetCurve.damageState}）</div>第 ${d} 天 · 设施功能保持率 <b>${Number(v).toFixed(0)}%</b>`;
                }
            },
            legend: {
                top: 2,
                left: 'center',
                textStyle: { fontSize: 13, color: '#d7edf9' }
            },
            xAxis: {
                type: 'value',
                min: 0,
                max: maxDay,
                name: '恢复时间（天，可拖拽/滚轮缩放）',
                nameLocation: 'middle',
                nameGap: 24,
                nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
                axisLabel: { fontSize: 12, color: '#b4d0e4', formatter: '{value} d' },
                axisLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.42)' } },
                splitLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.12)' } }
            },
            yAxis: {
                type: 'value',
                min: 0,
                max: 100,
                name: '功能保持率 (%)',
                nameLocation: 'middle',
                nameGap: 38,
                nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
                axisLabel: { fontSize: 12, color: '#b4d0e4', formatter: '{value}%' },
                splitLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.16)' } }
            },
            series: [
                {
                    name: `${props.assetCurve.assetName} 恢复曲线 (${props.assetCurve.damageState})`,
                    type: 'line',
                    step: 'end',
                    symbol: 'circle',
                    symbolSize: 6,
                    lineStyle: { width: 2.8, color: '#38e0ff' },
                    itemStyle: { color: '#38e0ff' },
                    areaStyle: {
                        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                            { offset: 0, color: 'rgba(56, 224, 255, 0.28)' },
                            { offset: 1, color: 'rgba(56, 224, 255, 0.03)' }
                        ])
                    },
                    markLine: { silent: true, symbol: 'none', data: markLines },
                    markPoint: assetMarkPoints.length ? { data: assetMarkPoints } : undefined,
                    data
                }
            ]
        };
    }

    const rows = Array.isArray(props.timeline) ? [...props.timeline] : [];
    rows.sort((a, b) => Number(a.day || 0) - Number(b.day || 0));
    const maxDataDay = rows.length ? Math.max(defaultWindow, Number(rows[rows.length - 1].day || defaultWindow)) : defaultWindow;
    if (rows.length && Number(rows[rows.length - 1].day) < maxDataDay) {
        rows.push({ ...rows[rows.length - 1], day: maxDataDay });
    }

    // 自适应纵轴范围（根据实际曲线最低值向上下微留余量，避免集中在顶部 90~100% 时拉不开区分度）
    let minVal = 90;
    for (const r of rows) {
        for (const k of ['f', 'n', 'd', 't']) {
            if (r[k] != null) minVal = Math.min(minVal, toPct(r[k]));
        }
    }
    const yMin = rows.length ? Math.max(0, Math.min(85, Math.floor((minVal - 4) / 5) * 5)) : 0;
    const yMax = 100;
    const cursorY = yMin + (yMax - yMin) * 0.24;

    const seriesData = (key) => rows.map((r) => [Number(r.day || 0), toPct(r[key])]);

    const markLines = [
        {
            yAxis: 90,
            name: '90% 达标线',
            label: {
                position: 'insideEndBottom',
                formatter: '90% 达标线',
                color: '#f6c85f',
                fontSize: 12,
                fontWeight: 600
            },
            lineStyle: { color: '#f6c85f', type: 'dashed', width: 1.4, opacity: 0.85 }
        }
    ];
    const markPointData = [];
    if (props.t90Day != null && Number.isFinite(Number(props.t90Day)) && rows.length) {
        const t90 = Number(props.t90Day);
        const match = rows.find((r) => Number(r.day) === t90) || rows.find((r) => Number(r.f || 0) >= 0.9);
        const yVal = match ? toPct(match.f) : 90;
        markPointData.push({
            name: 'T90',
            coord: [t90, yVal],
            symbol: 'circle',
            symbolSize: 9,
            itemStyle: { color: '#35da87', borderColor: '#ffffff', borderWidth: 1.5 },
            label: {
                position: 'bottom',
                distance: 8,
                fontSize: 12,
                fontWeight: 700,
                color: '#35da87',
                backgroundColor: 'rgba(4, 20, 38, 0.9)',
                borderColor: 'rgba(53, 218, 135, 0.55)',
                borderWidth: 1,
                borderRadius: 4,
                padding: [2, 6],
                formatter: `T90 = ${t90}d`
            }
        });
    }
    if (props.currentDay != null && Number.isFinite(Number(props.currentDay))) {
        const clamped = Math.max(0, Math.min(maxDataDay, Number(props.currentDay)));
        const nearRight = clamped >= defaultWindow * 0.84;
        markLines.push({
            xAxis: clamped,
            name: '当前恢复时刻',
            label: { show: false },
            lineStyle: { color: '#ff9c4d', type: 'dashed', width: 1.6 }
        });
        markPointData.push({
            name: '当前时刻',
            coord: [clamped, cursorY],
            symbol: 'circle',
            symbolSize: 6,
            itemStyle: { color: '#ff9c4d' },
            label: {
                position: nearRight ? 'left' : 'right',
                distance: 6,
                formatter: `第 ${Math.round(clamped)} 天`,
                color: '#ff9c4d',
                backgroundColor: 'rgba(4, 20, 38, 0.9)',
                borderColor: 'rgba(255, 156, 77, 0.55)',
                borderWidth: 1,
                padding: [2, 6],
                borderRadius: 3,
                fontSize: 12,
                fontWeight: 600
            }
        });
    }

    return {
        grid: { left: 54, right: 24, top: 38, bottom: 38 },
        dataZoom: [
            {
                type: 'inside',
                xAxisIndex: 0,
                filterMode: 'none',
                startValue: 0,
                endValue: defaultWindow,
                zoomOnMouseWheel: true,
                moveOnMouseMove: true,
                moveOnMouseWheel: false
            }
        ],
        tooltip: {
            trigger: 'axis',
            confine: true,
            padding: [6, 10],
            extraCssText: 'pointer-events: none;',
            backgroundColor: 'rgba(6, 22, 42, 0.94)',
            borderColor: 'rgba(56, 189, 248, 0.45)',
            textStyle: { fontSize: 12, color: '#e6f4ff' },
            formatter(params) {
                if (!params?.length) return '';
                const day = params[0].data?.[0] ?? 0;
                const lines = params.map((p) => {
                    const val = Array.isArray(p.data) ? p.data[1] : p.value;
                    return `<span style="display:inline-block;margin-right:6px;width:8px;height:8px;border-radius:50%;background:${p.color};"></span>${p.seriesName}：<b>${Number(val).toFixed(1)}%</b>`;
                });
                return `<div style="margin-bottom:4px;color:#7ee6ff;font-weight:600;">第 ${day} 天</div>` + lines.join('<br/>');
            }
        },
        legend: {
            top: 2,
            left: 'center',
            itemHeight: 10,
            itemWidth: 18,
            itemGap: 18,
            textStyle: { fontSize: 13, color: '#d7edf9' }
        },
        xAxis: {
            type: 'value',
            min: 0,
            max: maxDataDay,
            name: '恢复时间（天，默认 0–180d，可左右拖拽）',
            nameLocation: 'middle',
            nameGap: 24,
            nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
            axisLabel: { fontSize: 12, color: '#b4d0e4', formatter: '{value} d' },
            axisLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.42)' } },
            splitLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.12)' } }
        },
        yAxis: {
            type: 'value',
            min: yMin,
            max: yMax,
            name: '功能保持率 (%)',
            nameLocation: 'middle',
            nameGap: 38,
            nameTextStyle: { fontSize: 13, color: '#c4e0f2' },
            axisLabel: { fontSize: 12, color: '#b4d0e4', formatter: '{value}%' },
            splitLine: { lineStyle: { color: 'rgba(120, 180, 220, 0.16)' } }
        },
        series: [
            {
                name: '综合功能 F',
                type: 'line',
                step: 'end',
                symbol: 'circle',
                symbolSize: 5,
                showSymbol: false,
                lineStyle: { width: 2.8, color: '#38e0ff' },
                itemStyle: { color: '#38e0ff' },
                areaStyle: {
                    color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                        { offset: 0, color: 'rgba(56, 224, 255, 0.28)' },
                        { offset: 1, color: 'rgba(56, 224, 255, 0.02)' }
                    ])
                },
                markLine: { silent: true, symbol: 'none', data: markLines },
                markPoint: markPointData.length ? { data: markPointData } : undefined,
                data: seriesData('f')
            },
            {
                name: '路网结构 N',
                type: 'line',
                step: 'end',
                symbol: 'none',
                lineStyle: { width: 1.8, color: '#35da87' },
                itemStyle: { color: '#35da87' },
                data: seriesData('n')
            },
            {
                name: '路网冗余 D',
                type: 'line',
                step: 'end',
                symbol: 'none',
                lineStyle: { width: 1.8, color: '#f6c85f' },
                itemStyle: { color: '#f6c85f' },
                data: seriesData('d')
            },
            {
                name: '交通服务 T',
                type: 'line',
                step: 'end',
                symbol: 'none',
                lineStyle: { width: 1.8, color: '#a78bfa' },
                itemStyle: { color: '#a78bfa' },
                data: seriesData('t')
            }
        ]
    };
});

onMounted(() => {
    chart = echarts.init(element.value);
    chart.setOption(option.value, true);
    observer = new ResizeObserver(() => chart?.resize());
    observer.observe(element.value);
});
onActivated(() => chart?.resize());

// 数据源/模式切换时全量刷新（重置窗口为默认 0–180d）；仅拖动当前时刻时局部更新标线，不打断用户拖拽视角
watch(() => [props.mode, props.timeline, props.assetCurve?.assetId, props.t90Day], () => {
    chart?.setOption(option.value, true);
}, { deep: true });

watch(() => props.currentDay, () => {
    const s0 = option.value.series?.[0];
    if (!chart || !s0) return;
    chart.setOption({
        series: [{ markLine: s0.markLine, markPoint: s0.markPoint || { data: [] } }]
    }, false);
});

onBeforeUnmount(() => { observer?.disconnect(); chart?.dispose(); });
</script>

<template><div ref="element" class="resilience-curve-chart"></div></template>

<style scoped>
.resilience-curve-chart {
    width: 100%;
    height: 185px;
    min-height: 170px;
    cursor: grab;
}
.resilience-curve-chart:active {
    cursor: grabbing;
}
</style>
