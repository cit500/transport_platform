import { ASSET_DETAIL_LABELS, PASSABILITY_STATUSES, passabilityLabel } from '../constants/assetDictionary.js';

export const PASSABILITY = PASSABILITY_STATUSES;
export const statusLabel = passabilityLabel;
export const assetFieldLabels = ASSET_DETAIL_LABELS;

export const vehicleFields = [
    ['grossWeightTon', '总车重', 't'],
    ['vehicleLengthM', '长度', 'm'],
    ['vehicleWidthM', '宽度', 'm'],
    ['vehicleHeightM', '高度', 'm'],
    ['axleCount', '轴数', '轴'],
    ['plannedSpeedKmh', '计划速度', 'km/h']
];

export function vehicleSnapshot(vehicle) {
    return Object.fromEntries([
        ['profileName', vehicle.profileName],
        ...vehicleFields.map(([key]) => [key, Number(vehicle[key])])
    ]);
}
