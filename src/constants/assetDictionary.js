export const PASSABILITY_STATUSES = [
    { key: 'PASS', label: '可通行' },
    { key: 'CONDITIONAL', label: '条件通行' },
    { key: 'BLOCKED', label: '禁止通行' },
    { key: 'PENDING_DATA', label: '待核查' }
];

const PASSABILITY_MAP = Object.fromEntries(PASSABILITY_STATUSES.map((item) => [item.key, item.label]));

export function passabilityLabel(status) {
    return PASSABILITY_MAP[status] || '待核查';
}

export const SERVICE_STATUS_LABELS = {
    IN_SERVICE: '运营中',
    CLOSED: '停用'
};

export function serviceStatusLabel(status) {
    return SERVICE_STATUS_LABELS[status] || status || '--';
}

export const ASSET_TYPE_LABELS = {
    BRIDGE: '桥梁',
    TUNNEL: '隧道'
};

export function assetTypeLabel(type) {
    return ASSET_TYPE_LABELS[type] || type || '--';
}

export const BRIDGE_PRIMARY_FIELDS = [
    ['bridge_type', '桥梁类型', 'text'],
    ['total_length_m', '桥梁全长（m）', 'number'],
    ['deck_width_m', '桥面宽度（m）', 'number'],
    ['design_load_ton', '限载 / 允许总重（t）', 'number']
];

export const BRIDGE_SECONDARY_FIELDS = [
    ['span_count', '跨数', 'number'],
    ['max_span_m', '最大跨径（m）', 'number'],
    ['pier_count', '桥墩数量', 'number'],
    ['representative_pier_height_m', '代表墩高（m）', 'number'],
    ['pier_section_type', '桥墩截面形式', 'text'],
    ['pier_section_width_m', '桥墩截面宽（m）', 'number'],
    ['pier_section_height_m', '桥墩截面高（m）', 'number'],
    ['concrete_strength_mpa', '混凝土强度（MPa）', 'number'],
    ['steel_strength_mpa', '钢材强度（MPa）', 'number'],
    ['reinforcement_ratio', '配筋率', 'number'],
    ['bearing_type', '支座类型', 'text'],
    ['bearing_count', '支座数量', 'number'],
    ['bearing_stiffness_kn_m', '支座刚度（kN/m）', 'number'],
    ['has_restrainer', '防落梁装置', 'boolean']
];

export const TUNNEL_PRIMARY_FIELDS = [
    ['tunnel_type', '隧道类型', 'text'],
    ['total_length_m', '隧道长度（m）', 'number'],
    ['vertical_clearance_m', '竖向净空（m）', 'number'],
    ['horizontal_clearance_m', '横向净空（m）', 'number']
];

export const TUNNEL_SECONDARY_FIELDS = [
    ['diameter_m', '洞径（m）', 'number'],
    ['buried_depth_m', '埋深（m）', 'number'],
    ['lining_thickness_cm', '衬砌厚度（cm）', 'number'],
    ['concrete_strength_mpa', '混凝土强度（MPa）', 'number'],
    ['steel_strength_mpa', '钢筋强度（MPa）', 'number'],
    ['elastic_modulus_gpa', '弹性模量（GPa）', 'number'],
    ['surrounding_rock_grade', '围岩级别', 'text'],
    ['groundwater_level', '地下水等级', 'text'],
    ['site_category', '场地类别', 'text']
];

export const ASSET_DETAIL_LABELS = Object.fromEntries([
    ...BRIDGE_PRIMARY_FIELDS,
    ...BRIDGE_SECONDARY_FIELDS,
    ...TUNNEL_PRIMARY_FIELDS,
    ...TUNNEL_SECONDARY_FIELDS
].map(([key, label]) => [key, label]));

export function formatAssetFieldValue(key, value) {
    if (value == null || value === '') return '--';
    if (key === 'has_restrainer' || typeof value === 'boolean') {
        return value === true || value === 1 || value === '1' || value === 'true' ? '是' : '否';
    }
    return String(value);
}

export const DS_TEXT = ['DS0 基本完好', 'DS1 轻微损伤', 'DS2 中等损伤', 'DS3 严重损伤', 'DS4 毁坏'];
export const DS_COLORS = ['#829BAA', '#668AA0', '#52768F', '#405D79', '#314760'];
