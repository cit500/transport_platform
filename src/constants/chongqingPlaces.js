export const CHONGQING_HUBS = [
    { name: '招商局重庆交通科研设计院', subtitle: '南岸区 · 学府大道', category: '地标', longitude: 106.5789, latitude: 29.5179 },
    { name: '解放碑', subtitle: '渝中区 · 中心商圈', category: '地标', longitude: 106.5770, latitude: 29.5572 },
    { name: '观音桥', subtitle: '江北区 · 商圈枢纽', category: '地标', longitude: 106.5305, latitude: 29.5754 },
    { name: '重庆北站', subtitle: '两江新区 · 铁路枢纽', category: '地标', longitude: 106.5501, latitude: 29.6094 },
    { name: '重庆西站', subtitle: '沙坪坝区 · 铁路枢纽', category: '地标', longitude: 106.4375, latitude: 29.4998 },
    { name: '沙坪坝站', subtitle: '沙坪坝区 · 铁路枢纽', category: '地标', longitude: 106.4628, latitude: 29.5408 },
    { name: '重庆江北国际机场', subtitle: '渝北区 · 航空枢纽', category: '地标', longitude: 106.6417, latitude: 29.7192 },
    { name: '南坪', subtitle: '南岸区 · 交通枢纽', category: '地标', longitude: 106.5718, latitude: 29.5262 },
    { name: '杨家坪', subtitle: '九龙坡区 · 商圈枢纽', category: '地标', longitude: 106.5129, latitude: 29.5015 },
    { name: '大坪', subtitle: '渝中区 · 交通节点', category: '地标', longitude: 106.5162, latitude: 29.5414 },
    { name: '重庆大学城', subtitle: '沙坪坝区 · 高教区', category: '地标', longitude: 106.3067, latitude: 29.6052 },
    { name: '寸滩港', subtitle: '江北区 · 港口物流', category: '地标', longitude: 106.6095, latitude: 29.6093 },
    { name: '果园港', subtitle: '两江新区 · 多式联运港', category: '地标', longitude: 106.7985, latitude: 29.6194 },
    { name: '茶园新区', subtitle: '南岸区 · 东部门户', category: '地标', longitude: 106.6524, latitude: 29.4926 },
    { name: '礼嘉', subtitle: '两江新区 · 北部片区', category: '地标', longitude: 106.5061, latitude: 29.6693 },
    { name: '悦来国际博览中心', subtitle: '两江新区 · 会展片区', category: '地标', longitude: 106.5449, latitude: 29.7219 },
    { name: '西部科学城', subtitle: '高新区 · 含谷片区', category: '地标', longitude: 106.3422, latitude: 29.5245 },
    { name: '朝天门', subtitle: '渝中区 · 两江交汇', category: '地标', longitude: 106.5877, latitude: 29.5665 },
    { name: '磁器口', subtitle: '沙坪坝区 · 嘉陵江岸', category: '地标', longitude: 106.4525, latitude: 29.5799 },
    { name: '鱼嘴', subtitle: '江北区 · 工业物流园', category: '地标', longitude: 106.7745, latitude: 29.6168 },
    { name: '西永微电园', subtitle: '沙坪坝区 · 产业园', category: '地标', longitude: 106.3266, latitude: 29.5679 },
    { name: '永川东站', subtitle: '永川区 · 渝西枢纽', category: '地标', longitude: 105.9324, latitude: 29.3652 },
    { name: '万州北站', subtitle: '万州区 · 渝东北枢纽', category: '地标', longitude: 108.4048, latitude: 30.8691 },
    { name: '涪陵北站', subtitle: '涪陵区 · 渝东南通道', category: '地标', longitude: 107.3095, latitude: 29.7662 }
];

/**
 * Search offline Chongqing hubs, regions, and loaded bridges/tunnels when backend search is unreachable.
 */
export function searchLocalPlaces(rawQuery, { regions, assets } = {}, limit = 10) {
    const q = (rawQuery || '').trim().toLowerCase();
    if (!q) return CHONGQING_HUBS.slice(0, Math.min(limit, 8));

    const results = [];
    const seen = new Set();
    const pushItem = (key, item) => {
        if (seen.has(key) || results.length >= limit) return;
        seen.add(key);
        results.push(item);
    };

    for (const hub of CHONGQING_HUBS) {
        if (hub.name.toLowerCase().includes(q) || hub.subtitle.toLowerCase().includes(q)) {
            pushItem('hub:' + hub.name, hub);
        }
    }

    for (const f of regions?.features || []) {
        const p = f.properties || {};
        const name = p.regionName || '';
        const lon = Number(p.centerLongitude);
        const lat = Number(p.centerLatitude);
        if (name && Number.isFinite(lon) && Number.isFinite(lat) && name.toLowerCase().includes(q)) {
            pushItem('region:' + name, {
                name,
                subtitle: '重庆市行政区县中心',
                category: '区县',
                longitude: lon,
                latitude: lat
            });
        }
    }

    for (const f of assets?.features || []) {
        const p = f.properties || {};
        const name = p.assetName || '';
        const code = p.assetCode || '';
        const lon = Number(f.geometry?.coordinates?.[0]);
        const lat = Number(f.geometry?.coordinates?.[1]);
        if (name && Number.isFinite(lon) && Number.isFinite(lat)
            && (name.toLowerCase().includes(q) || code.toLowerCase().includes(q))) {
            const cat = p.assetType === 'TUNNEL' ? '隧道' : '桥梁';
            pushItem('asset:' + name, {
                name,
                subtitle: code || `在役${cat}`,
                category: cat,
                longitude: lon,
                latitude: lat
            });
        }
    }

    return results.slice(0, limit);
}
