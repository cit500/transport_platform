/**
 * Build concise key-value facility facts for floating map cards.
 */
export function buildAssetFacts(asset, cached) {
    const detail = cached?.detail || {};
    const regionName = asset?.regionName || cached?.regionName || '—';
    const structureType = asset?.structureType || detail.bridge_type || detail.tunnel_type || '—';
    const year = asset?.constructionYear ?? cached?.constructionYear;
    const totalLength = asset?.totalLengthM ?? detail.total_length_m;
    const facts = [
        { label: '所属区县', value: regionName },
        { label: '结构类型', value: structureType },
        { label: '建成年代', value: year ? `${year} 年` : '—' },
        { label: '全长', value: totalLength != null ? `${Number(totalLength).toFixed(0)} m` : '—' }
    ];
    if (asset?.assetType === 'BRIDGE') {
        const loadTon = asset?.designLoadTon ?? detail.design_load_ton;
        const deckW = asset?.deckWidthM ?? detail.deck_width_m;
        facts.push({ label: '桥梁限载', value: loadTon != null ? `${Number(loadTon).toFixed(0)} t` : '—' });
        facts.push({ label: '桥面宽度', value: deckW != null ? `${Number(deckW).toFixed(1)} m` : '—' });
    } else {
        const vClr = asset?.verticalClearanceM ?? detail.vertical_clearance_m;
        const hClr = asset?.horizontalClearanceM ?? detail.horizontal_clearance_m;
        facts.push({ label: '竖向净空', value: vClr != null ? `${Number(vClr).toFixed(1)} m` : '—' });
        facts.push({ label: '横向净空', value: hClr != null ? `${Number(hClr).toFixed(1)} m` : '—' });
    }
    return facts;
}
