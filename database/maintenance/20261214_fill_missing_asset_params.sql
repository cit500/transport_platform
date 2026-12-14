-- 2026-12-14：补齐 3 处缺参桥隧的核心参数（仅补充缺失列，不覆盖已有非空值）。
-- 可重复执行；公开资料口径附于各条注释中。
SET NAMES utf8mb4;
USE transport_platform;

START TRANSACTION;

-- 1. id=10 BRIDGE-CQ-007 鹅公岩大桥
-- 公开资料：2000年12月通车；三跨连续加筋钢箱梁悬索桥；正桥长 1,412 m（211+600+211 m）；桥面宽 35.5 m；
-- 设计荷载为汽车-超20级/挂车-120，限载按库内同级城市长江大桥（公路-Ⅰ级口径）取 55.00 t。
UPDATE transport_asset
SET construction_year = COALESCE(construction_year, 2000)
WHERE id = 10;

INSERT IGNORE INTO bridge_detail (asset_id) VALUES (10);

UPDATE bridge_detail
SET bridge_type = COALESCE(bridge_type, '悬索桥'),
    total_length_m = COALESCE(total_length_m, 1412.00),
    deck_width_m = COALESCE(deck_width_m, 35.50),
    design_load_ton = COALESCE(design_load_ton, 55.00)
WHERE asset_id = 10;

-- 2. id=11 TUNNEL-CQ-004 双碑隧道
-- 公开资料：2015年2月13日通车；分离式双洞六车道；全长约 4,373 m；单洞净宽 13.0 m、净高 5.0 m。
UPDATE transport_asset
SET construction_year = COALESCE(construction_year, 2015)
WHERE id = 11;

INSERT IGNORE INTO tunnel_detail (asset_id) VALUES (11);

UPDATE tunnel_detail
SET tunnel_type = COALESCE(tunnel_type, '分离式'),
    total_length_m = COALESCE(total_length_m, 4373.00),
    vertical_clearance_m = COALESCE(vertical_clearance_m, 5.00),
    horizontal_clearance_m = COALESCE(horizontal_clearance_m, 13.00)
WHERE asset_id = 11;

-- 3. id=12 TUNNEL-CQ-005 万开隧道（万开快速通道铁峰山隧道）
-- 公开资料：2019年全线贯通通车；分离式特长隧道（左线约 9,228 m、右线约 9,215 m）；城市快速路双向四车道建筑限界净高 5.0 m、净宽 10.5 m。
UPDATE transport_asset
SET construction_year = COALESCE(construction_year, 2019)
WHERE id = 12;

INSERT IGNORE INTO tunnel_detail (asset_id) VALUES (12);

UPDATE tunnel_detail
SET tunnel_type = COALESCE(tunnel_type, '分离式'),
    total_length_m = COALESCE(total_length_m, 9228.00),
    vertical_clearance_m = COALESCE(vertical_clearance_m, 5.00),
    horizontal_clearance_m = COALESCE(horizontal_clearance_m, 10.50)
WHERE asset_id = 12;

COMMIT;
