<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import L from 'leaflet';
import { mapConfig } from '../config/map.js';
import { createBaseLayers } from '../services/mapProvider.js';

const props = defineProps({
    regions: Object,
    regionDetails: { type: Array, default: () => [] },
    roads: Object,
    assets: { type: Array, default: () => [] },
    roadResults: { type: Array, default: () => [] },
    defaultRoadStyle: { type: Object, default: null },
    roadStatusStyles: { type: Object, default: null },
    epicenter: { type: Object, default: null },
    pickMode: { type: String, default: '' },
    routes: { type: Array, default: () => [] },
    autoFitRoutes: { type: Boolean, default: true },
    routeEndpoints: { type: Array, default: () => [] },
    emergencyPoints: { type: Array, default: () => [] },
    selectedAssetId: { type: [Number, String], default: null },
    interactiveRegions: { type: Boolean, default: true },
    defaultLayerVisibility: {
        type: Object,
        default: () => ({ regions: true, roads: true, assets: true })
    },
    defaultBase: { type: String, default: 'electronic' },
    decoratedRegions: { type: Boolean, default: false },
    outlineRegions: { type: Boolean, default: false },
    regionIndicator: { type: String, default: 'resilienceIndex' },
    showRegionLabels: { type: Boolean, default: false },
    center: { type: Array, default: () => [30.2, 107.5] },
    zoom: { type: Number, default: 8 },
    className: { type: String, default: 'heavy-map' }
});
const emit = defineEmits(['region-click', 'asset-click', 'map-click']);
const element = ref();
let map;
let regionLayer;
let regionSvgRenderer;
let regionLabelLayer;
let regionLabelEntries = [];
let roadLayer;
let assetLayer;
let routeLayer;
let endpointLayer;
let emergencyLayer;
let routeSvgRenderer;
let endpointSvgRenderer;
let fitRouteFrame = null;
let routesVisible = true;
let resizeObserver;
let epicenterLayer;
let baseLayer;
let satellite;
let electronic;
let selectedRegionName = '';
let initialRegionFit = false;
const layerVisibility = {
    regions: props.defaultLayerVisibility.regions !== false,
    roads: props.defaultLayerVisibility.roads !== false,
    assets: props.defaultLayerVisibility.assets !== false
};

const escapeHtml = (value) => String(value ?? '-').replace(/[&<>'"]/g, (char) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' })[char]);
const numberText = (value, digits = 0, suffix = '') => value != null && value !== '' && Number.isFinite(Number(value)) ? `${Number(value).toFixed(digits)}${suffix}` : '-';
function regionDetail(feature) {
    const properties = feature.properties || {};
    return props.regionDetails.find((item) =>
        (properties.regionCode && item.regionCode === properties.regionCode) ||
        item.regionName === (properties.regionName || properties.name || properties.NAME)
    ) || properties;
}
function metricColor(value) {
    if (value == null || value === '') return props.decoratedRegions ? '#124766' : '#526f84';
    const score = Number(value);
    if (!Number.isFinite(score)) return props.decoratedRegions ? '#124766' : '#526f84';
    const normalized = Math.max(0, Math.min(100, score));
    const stops = normalized <= 50
        ? [[239, 107, 117], [246, 200, 95], normalized / 50]
        : [[246, 200, 95], [57, 200, 137], (normalized - 50) / 50];
    const [start, end, ratio] = stops;
    const rgb = start.map((channel, index) => Math.round(channel + (end[index] - channel) * ratio));
    return `rgb(${rgb.join(',')})`;
}
function regionStyle(feature) {
    const name = feature.properties?.regionName || feature.properties?.name || feature.properties?.NAME;
    const selected = name === selectedRegionName;
    const detail = regionDetail(feature);
    const value = detail[props.regionIndicator];
    return {
        className: props.decoratedRegions ? 'district-region-shape' : '',
        // 参照层去彩色化：仅轮廓模式（与卫星底图搭配）用灰白虚线，
        // 避免与路网数据层的彩色编码抢视觉；装饰模式（首页）保持青色实线。
        color: props.decoratedRegions ? (selected ? '#d8fbff' : '#50d7f3')
            : props.outlineRegions ? (selected ? '#e6edf3' : '#9aa8b6')
            : (selected ? '#15191d' : '#3c444b'),
        weight: selected ? 2.6 : props.decoratedRegions ? 1.45 : props.outlineRegions ? 1.2 : 1.15,
        dashArray: props.outlineRegions && !props.decoratedRegions ? '5 4' : undefined,
        opacity: .96,
        fillColor: metricColor(value),
        fillOpacity: props.outlineRegions ? 0 : props.decoratedRegions ? (selected ? .95 : .83) : (selected ? .72 : .56),
        // 非交互时让点击穿透到地图，避免区县多边形拦截坐标拾取
        interactive: props.interactiveRegions
    };
}
function popupContent(feature) {
    const item = regionDetail(feature);
    const name = item.regionName || feature.properties?.regionName || '行政区';
    return `<div class="region-map-popup"><strong>${escapeHtml(name)}</strong><div><span>韧性指数</span><b>${numberText(item.resilienceIndex, 1, ' 分')}</b></div><div><span>路网连通度</span><b>${numberText(item.connectivityScore, 1, ' 分')}</b></div><div><span>灾害恢复能力</span><b>${numberText(item.recoveryCapacity, 1, ' 分')}</b></div></div>`;
}

function refreshRegionLabels() {
    if (!map || !regionLabelLayer || !map.hasLayer(regionLabelLayer)) return;
    const occupied = [];
    for (const entry of regionLabelEntries) {
        const icon = entry.marker.getElement();
        if (!icon) continue;
        const point = map.latLngToContainerPoint(entry.position);
        const width = entry.name.length > 5 ? 110 : 82;
        const box = { left: point.x + 19, right: point.x + 19 + width, top: point.y - 37, bottom: point.y - 8 };
        const inView = box.right > 0 && box.left < map.getSize().x && box.bottom > 0 && box.top < map.getSize().y;
        const crowded = occupied.some((other) => box.left < other.right && box.right > other.left && box.top < other.bottom && box.bottom > other.top);
        icon.classList.toggle('is-label-suppressed', !inView || crowded);
        if (inView && !crowded) occupied.push(box);
    }
}

function addRegionLabel(feature, layer, name) {
    const centerLatitude = Number(feature.properties?.centerLatitude);
    const centerLongitude = Number(feature.properties?.centerLongitude);
    const position = feature.properties?.centerLatitude != null && feature.properties?.centerLongitude != null
        && Number.isFinite(centerLatitude) && Number.isFinite(centerLongitude)
        ? L.latLng(centerLatitude, centerLongitude) : layer.getBounds().getCenter();
    const detail = regionDetail(feature);
    const metric = props.regionIndicator ? detail[props.regionIndicator] : null;
    const value = metric == null ? '' : `<em>${numberText(metric, 1)}</em>`;
    const icon = L.divIcon({
        className: 'district-label-marker',
        // 圆点锚仅与"带指标数值"的标签搭配（首页）；纯名称标签（灾害页等）不加点，
        // 各元素均为绝对定位，去掉 pin 不影响引线与名称牌的位置
        html: `${value ? '<span class="district-pin"></span>' : ''}<span class="district-leader"></span><span class="district-label">${escapeHtml(name)}${value}</span>`,
        iconSize: [1, 1], iconAnchor: [0, 0]
    });
    const marker = L.marker(position, { icon, interactive: false, keyboard: false });
    marker.addTo(regionLabelLayer);
    regionLabelEntries.push({ marker, position, name });
}

function fitRegions() {
    if (map && regionLayer?.getBounds().isValid()) {
        map.fitBounds(regionLayer.getBounds(), { padding: [36, 38], maxZoom: 8 });
    }
}

function renderRegions() {
    if (!map || !props.regions) return;
    regionLayer?.remove();
    regionLabelLayer?.remove();
    // 名称标签层：装饰模式（首页）与普通模式（灾害页等）都可用；
    // 普通模式下未传 regionDetails/regionIndicator，标签只显示区县名。
    regionLabelLayer = (props.decoratedRegions || props.showRegionLabels) ? L.layerGroup() : null;
    regionLabelEntries = [];
    regionLayer = L.geoJSON(props.regions, {
        renderer: regionSvgRenderer || undefined,
        style: regionStyle,
        onEachFeature(feature, layer) {
            const name = feature.properties?.regionName || feature.properties?.name || feature.properties?.NAME;
            if (name && props.showRegionLabels) addRegionLabel(feature, layer, name);
            // 悬停提示仅在关闭标签时绑定，避免标签与气泡同时出现
            if (name && !props.decoratedRegions && !props.showRegionLabels) layer.bindTooltip(name);
            if (!props.interactiveRegions) return;
            layer.bindPopup(popupContent(feature), { closeButton: true, maxWidth: 260 });
            layer.on({
                mouseover() {
                    layer.setStyle(props.decoratedRegions
                        ? { color: '#e0fbff', weight: 2.8, fillOpacity: .98 }
                        : { color: '#20262b', weight: 2.3, fillOpacity: props.outlineRegions ? 0 : .68 });
                    layer.getElement()?.classList.add('is-region-hovered');
                    regionLabelEntries.find((entry) => entry.name === name)?.marker.getElement()?.classList.add('is-label-highlight');
                },
                mouseout() {
                    layer.setStyle(regionStyle(feature));
                    layer.getElement()?.classList.remove('is-region-hovered');
                    regionLabelEntries.find((entry) => entry.name === name)?.marker.getElement()?.classList.remove('is-label-highlight');
                },
                click() {
                    selectRegion(name);
                    emit('region-click', { name, feature, details: regionDetail(feature), layer });
                }
            });
        }
    });
    if (layerVisibility.regions) {
        regionLayer.addTo(map);
        if (props.decoratedRegions && !initialRegionFit && regionLayer.getBounds().isValid()) {
            fitRegions();
            initialRegionFit = true;
        }
        requestAnimationFrame(refreshRegionLabels);
    }
    // 区县名称独立于行政边界开关；首页仍随行政底图一起显示。
    if (props.showRegionLabels && (!props.decoratedRegions || layerVisibility.regions)) {
        regionLabelLayer?.addTo(map);
        requestAnimationFrame(refreshRegionLabels);
    }
}

function renderRoads() {
    if (!map || !props.roads) return;
    roadLayer?.remove();
    const resultMap = new Map(props.roadResults.map((item) => [Number(item.roadEdgeId || item.id), item]));
    // 路网着色按"任务"区分：各页面自己决定传入的 roadResults。
    // 有结果行的路走状态色标（任务数据层），无结果的路用中性蓝灰低透明度
    // （表示"存在但无信息"），不与行政边界（灰白虚线）和灾害源高亮抢视觉。
    // 后续韧性模块若需连续指标/关键性排名着色，在 row 分支里扩展映射即可。
    const fallbackStyle = { color: '#8fb4cf', weight: 1.6, opacity: 0.58, interactive: false, ...(props.defaultRoadStyle || {}) };
    const defaultStatusStyles = {
        BLOCKED: { color: '#ff5669', weight: 2.8, opacity: 0.9, interactive: false },
        CONDITIONAL: { color: '#efd253', weight: 2.8, opacity: 0.9, interactive: false },
        REDUCED: { color: '#ff9748', weight: 2.8, opacity: 0.9, interactive: false },
        PASS: { color: '#35da87', weight: 2.8, opacity: 0.9, interactive: false }
    };
    roadLayer = L.geoJSON(props.roads, {
        style(feature) {
            const row = resultMap.get(Number(feature.properties?.id));
            if (!row) return fallbackStyle;
            const status = row?.status || row?.passabilityStatus;
            const custom = props.roadStatusStyles?.[status];
            if (custom) return { weight: 2.8, opacity: 0.92, interactive: false, ...custom };
            return defaultStatusStyles[status] || { ...fallbackStyle, weight: 2.8, opacity: 0.9 };
        }
    });
    if (layerVisibility.roads) roadLayer.addTo(map);
}

function renderAssets() {
    if (!map) return;
    assetLayer?.clearLayers();
    assetLayer ||= L.layerGroup();
    const stemLevels = [28, 52, 76];
    let calloutIdx = 0;
    props.assets.forEach((asset) => {
        if (asset.latitude == null || asset.longitude == null) return;
        const status = asset.status || 'PENDING_DATA';
        const selected = props.selectedAssetId != null && String(asset.id ?? asset.assetId) === String(props.selectedAssetId);
        const icon = L.divIcon({
            className: 'heavy-asset-marker-wrap',
            html: `<span class="asset-marker status-${status}${selected ? ' is-selected' : ''}">${asset.assetType === 'BRIDGE' ? '桥' : '隧'}</span>`,
            iconSize: [19, 19], iconAnchor: [10, 10]
        });
        const marker = L.marker([Number(asset.latitude), Number(asset.longitude)], { icon }).addTo(assetLayer);
        const name = escapeHtml(asset.assetName || asset.name || '交通设施');
        if (asset.statusLabel) {
            const tier = calloutIdx++ % stemLevels.length;
            const stemPx = stemLevels[tier];
            const bubbleHtml = `<div class="heavy-callout-bubble status-${status}"><span class="heavy-callout-name">${name}</span><span class="heavy-callout-status">${escapeHtml(asset.statusLabel)}</span></div>`;
            marker.bindTooltip(bubbleHtml, {
                permanent: true,
                direction: 'top',
                offset: [0, -(10 + stemPx)],
                className: `heavy-callout-tooltip stem-${tier}`
            });
        } else {
            marker.bindTooltip(name, { direction: 'top' });
        }
        marker.on('click', () => emit('asset-click', asset));
    });
    if (layerVisibility.assets && !map.hasLayer(assetLayer)) assetLayer.addTo(map);
}

function renderEpicenter() {
    if (!map) return;
    epicenterLayer?.remove();
    epicenterLayer = null;
    const center = props.epicenter;
    if (!center || center.latitude == null || center.longitude == null) return;
    epicenterLayer = L.layerGroup().addTo(map);
    (center.ringsKm || []).forEach((km) => {
        L.circle([Number(center.latitude), Number(center.longitude)], {
            radius: Number(km) * 1000,
            color: '#ff6b35',
            weight: 1.5,
            // 影像底图偏暗，原来的 0.75 透明度线条发虚；描边提到 1（实线感），
            // 环带填充略提一点以便分辨三级影响圈
            opacity: 1,
            dashArray: '5 5',
            fillColor: '#ff6b35',
            fillOpacity: .08
        }).addTo(epicenterLayer).bindTooltip(`${km} km`);
    });
    const icon = L.divIcon({
        className: 'epicenter-marker-wrap',
        html: '<span class="epicenter-marker"><i></i></span>',
        iconSize: [18, 18], iconAnchor: [9, 9]
    });
    L.marker([Number(center.latitude), Number(center.longitude)], { icon, interactive: true })
        .addTo(epicenterLayer)
        .bindTooltip(String(center.label || '灾害源'), { direction: 'top', offset: [0, -10] });
}

function renderEmergencyPoints() {
    if (!map) return;
    emergencyLayer?.remove();
    emergencyLayer = null;
    const stations = Array.isArray(props.emergencyPoints) ? props.emergencyPoints : [];
    if (!stations.length) return;
    emergencyLayer = L.layerGroup().addTo(map);
    stations.forEach((station) => {
        if (station.latitude == null || station.longitude == null) return;
        const label = escapeHtml(station.label || '应急救援点');
        const icon = L.divIcon({
            className: 'emergency-station-wrap',
            html: `<span class="emergency-station-badge">援</span>`,
            iconSize: [22, 22],
            iconAnchor: [11, 11]
        });
        L.marker([Number(station.latitude), Number(station.longitude)], { icon, zIndexOffset: 240 })
            .addTo(emergencyLayer)
            .bindTooltip(`${label} · 应急救援接入点`, { direction: 'top', offset: [0, -12] });
    });
}

onMounted(() => {
    map = L.map(element.value, { zoomControl: false, attributionControl: false, preferCanvas: true, minZoom: mapConfig.minZoom, maxZoom: mapConfig.maxZoom, zoomSnap: props.decoratedRegions ? .25 : 1 }).setView(props.center, props.zoom);
    regionSvgRenderer = props.decoratedRegions ? L.svg({ padding: .2 }) : null;
    ({ satellite, electronic } = createBaseLayers());
    baseLayer = null;
    if (!['administrative', 'none'].includes(props.defaultBase)) {
        baseLayer = props.defaultBase === 'electronic' ? electronic : satellite;
        baseLayer.addTo(map);
    }
    assetLayer = L.layerGroup();
    if (layerVisibility.assets) assetLayer.addTo(map);
    map.createPane('endpointPane');
    map.getPane('endpointPane').style.zIndex = 445;
    endpointSvgRenderer = L.svg({ pane: 'endpointPane', padding: 0.5 });
    map.createPane('routePane');
    map.getPane('routePane').style.zIndex = 460;
    map.getPane('routePane').style.pointerEvents = 'none';
    routeSvgRenderer = L.svg({ pane: 'routePane', padding: 0.5 });
    routeLayer = L.layerGroup().addTo(map);
    renderRouteEndpoints();
    if (props.routes.length) drawRoutes(props.routes);
    renderRegions(); renderRoads(); renderAssets(); renderEpicenter(); renderEmergencyPoints();
    map.on('click', (event) => emit('map-click', { latitude: event.latlng.lat, longitude: event.latlng.lng }));
    map.on('zoomend moveend', refreshRegionLabels);
    map.on('resize', () => {
        if (props.decoratedRegions && layerVisibility.regions && regionLayer?.getBounds().isValid()) {
            fitRegions();
        }
        refreshRegionLabels();
    });
    resizeObserver = new ResizeObserver(() => map?.invalidateSize({ pan: false }));
    resizeObserver.observe(element.value);
});
onBeforeUnmount(() => { cancelAnimationFrame(fitRouteFrame); resizeObserver?.disconnect(); emergencyLayer?.remove(); map?.remove(); map = null; });
watch(() => props.regions, renderRegions, { deep: true });
watch(() => props.regionDetails, renderRegions, { deep: true });
watch(() => props.showRegionLabels, renderRegions);
watch(() => [props.outlineRegions, props.regionIndicator], renderRegions);
watch(() => [props.roads, props.roadResults, props.defaultRoadStyle, props.roadStatusStyles], renderRoads, { deep: true });
watch(() => props.assets, renderAssets, { deep: true });
watch(() => props.selectedAssetId, renderAssets, { deep: true });
watch(() => props.epicenter, renderEpicenter, { deep: true });
watch(() => props.emergencyPoints, renderEmergencyPoints, { deep: true });
watch(() => props.routes, (paths) => drawRoutes(paths), { deep: true });
watch(() => props.routeEndpoints, renderRouteEndpoints, { deep: true });
watch(() => props.pickMode, (mode) => {
    element.value?.classList.toggle('is-picking', Boolean(mode));
});

function setBase(type) {
    if (!map) return;
    if (baseLayer && map.hasLayer(baseLayer)) map.removeLayer(baseLayer);
    if (type === 'administrative' || type === 'none') { baseLayer = null; return; }
    const next = type === 'electronic' ? electronic : satellite;
    if (next) { next.addTo(map); baseLayer = next; }
}
function drawRoutes(paths = []) {
    if (!map || !routeLayer) return;
    cancelAnimationFrame(fitRouteFrame);
    routeLayer.clearLayers();
    if (routesVisible) {
        if (!map.hasLayer(routeLayer)) routeLayer.addTo(map);
    } else if (map.hasLayer(routeLayer)) {
        map.removeLayer(routeLayer);
    }
    const list = Array.isArray(paths) ? paths : [];
    list.forEach((item) => {
        if (Array.isArray(item?.points) && item.points.length >= 2) {
            L.polyline(item.points, { pane: 'routePane', renderer: routeSvgRenderer, interactive: false, ...item.style }).addTo(routeLayer);
        }
    });
    const points = list.flatMap((item) => item?.points || []);
    if (props.autoFitRoutes && points.length) {
        fitRouteFrame = requestAnimationFrame(() => {
            if (!map) return;
            map.invalidateSize({ pan: false });
            map.fitBounds(L.latLngBounds(points), { padding: [54, 54], maxZoom: 13 });
        });
    }
}
function renderRouteEndpoints() {
    if (!map) return;
    endpointLayer?.remove();
    endpointLayer = L.layerGroup().addTo(map);
    props.routeEndpoints.forEach((point) => {
        const pinColor = point.role === 'origin' ? '#0ea5e9' : '#f59e0b';
        const hintColor = point.role === 'origin' ? '#60a5fa' : '#f59e0b';
        L.circleMarker([point.latitude, point.longitude], {
            pane: 'endpointPane', renderer: endpointSvgRenderer,
            radius: 7, color: '#fff', weight: 2, fillColor: pinColor, fillOpacity: 1
        }).addTo(endpointLayer).bindTooltip(point.role === 'origin' ? '输入起点' : '输入终点');
        if (point.node) {
            const node = [point.node.latitude, point.node.longitude];
            L.polyline([[point.latitude, point.longitude], node], {
                pane: 'endpointPane', renderer: endpointSvgRenderer,
                color: hintColor, weight: 2, dashArray: '4 6', opacity: 0.72, interactive: false
            }).addTo(endpointLayer);
            L.circleMarker(node, {
                pane: 'endpointPane', renderer: endpointSvgRenderer,
                radius: 5, color: hintColor, weight: 2, fillColor: '#03101e', fillOpacity: 1
            }).addTo(endpointLayer).bindTooltip('匹配节点 #' + point.node.id);
        }
    });
}
function focus(lat, lng, zoom = 13) { map?.flyTo([Number(lat), Number(lng)], zoom, { duration: .5 }); }
function focusGently(lat, lng) {
    if (!map) return;
    const zoom = map.getZoom();
    map.flyTo([Number(lat), Number(lng)], Math.max(zoom, Math.min(zoom + 1, 10)), { duration: .5 });
}
function reset() {
    if (props.decoratedRegions && layerVisibility.regions) fitRegions();
    else map?.setView(props.center, props.zoom);
}
function selectRegion(name) {
    selectedRegionName = name || null;
    regionLayer?.eachLayer((item) => item.setStyle(regionStyle(item.feature)));
    if (!name) map?.closePopup();
}
function toggleLayer(name, show) {
    if (name === 'route') {
        routesVisible = show;
        if (routeLayer && map) { if (show) routeLayer.addTo(map); else routeLayer.remove(); }
        return;
    }
    layerVisibility[name] = show;
    const layer = { regions: regionLayer, roads: roadLayer, assets: assetLayer }[name];
    if (!layer) return;
    if (show) layer.addTo(map); else map.removeLayer(layer);
    if (name === 'regions' && regionLabelLayer && props.decoratedRegions) {
        if (show) { regionLabelLayer.addTo(map); requestAnimationFrame(refreshRegionLabels); }
        else map.removeLayer(regionLabelLayer);
    }
    if (name === 'regions' && show && props.decoratedRegions && !initialRegionFit) {
        fitRegions();
        initialRegionFit = true;
    }
}
defineExpose({ zoomIn: () => map?.zoomIn(), zoomOut: () => map?.zoomOut(), reset, setBase, drawRoutes, focus, focusGently, toggleLayer, selectRegion,
    resize: () => map?.invalidateSize({ pan: false }) });
</script>

<template><div ref="element" :class="className"></div></template>
