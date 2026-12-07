-- 2026-12-07：清洗重复桥梁数据、精简桥隧字段、收窄服务状态为两态、删除预置假重车任务。
-- 可重复执行；建议执行前先用 mysqldump 备份。
SET NAMES utf8mb4;
USE transport_platform;

DROP PROCEDURE IF EXISTS sp_drop_col_if_exists;
DROP PROCEDURE IF EXISTS sp_asset_cleanup_20261207;

DELIMITER $$

CREATE PROCEDURE sp_drop_col_if_exists(IN tbl VARCHAR(64), IN col VARCHAR(64))
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col
    ) THEN
        SET @sql_stmt = CONCAT('ALTER TABLE `', tbl, '` DROP COLUMN `', col, '`');
        PREPARE stmt FROM @sql_stmt;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$

CREATE PROCEDURE sp_asset_cleanup_20261207()
BEGIN
    START TRANSACTION;

    -- 1. 修正菜园坝长江大桥建成年份
    UPDATE transport_asset SET construction_year = 2007 WHERE id = 4;

    -- 2. 合并重复桥梁：id=1（重庆石板坡长江大桥）→ id=9（重庆长江大桥）
    IF EXISTS (SELECT 1 FROM transport_asset WHERE id = 1)
       AND EXISTS (SELECT 1 FROM transport_asset WHERE id = 9) THEN

        UPDATE transport_asset a9
        JOIN transport_asset a1 ON a1.id = 1
        SET a9.construction_year = COALESCE(a9.construction_year, a1.construction_year)
        WHERE a9.id = 9;

        INSERT IGNORE INTO bridge_detail (asset_id) VALUES (9);

        UPDATE bridge_detail b9
        LEFT JOIN bridge_detail b1 ON b1.asset_id = 1
        SET b9.bridge_type = COALESCE(b9.bridge_type, b1.bridge_type),
            b9.total_length_m = COALESCE(b9.total_length_m, b1.total_length_m),
            b9.deck_width_m = COALESCE(b9.deck_width_m, b1.deck_width_m),
            b9.span_count = COALESCE(b9.span_count, b1.span_count),
            b9.max_span_m = COALESCE(b9.max_span_m, b1.max_span_m),
            b9.pier_count = COALESCE(b9.pier_count, b1.pier_count),
            b9.representative_pier_height_m = COALESCE(b9.representative_pier_height_m, b1.representative_pier_height_m),
            b9.pier_section_type = COALESCE(b9.pier_section_type, b1.pier_section_type),
            b9.pier_section_width_m = COALESCE(b9.pier_section_width_m, b1.pier_section_width_m),
            b9.pier_section_height_m = COALESCE(b9.pier_section_height_m, b1.pier_section_height_m),
            b9.concrete_strength_mpa = COALESCE(b9.concrete_strength_mpa, b1.concrete_strength_mpa),
            b9.steel_strength_mpa = COALESCE(b9.steel_strength_mpa, b1.steel_strength_mpa),
            b9.reinforcement_ratio = COALESCE(b9.reinforcement_ratio, b1.reinforcement_ratio),
            b9.bearing_type = COALESCE(b9.bearing_type, b1.bearing_type),
            b9.bearing_count = COALESCE(b9.bearing_count, b1.bearing_count),
            b9.bearing_stiffness_kn_m = COALESCE(b9.bearing_stiffness_kn_m, b1.bearing_stiffness_kn_m),
            b9.has_restrainer = COALESCE(b9.has_restrainer, b1.has_restrainer),
            b9.design_load_ton = COALESCE(b9.design_load_ton, b1.design_load_ton)
        WHERE b9.asset_id = 9;

        DELETE r1 FROM asset_road_relation r1
        JOIN asset_road_relation r9 ON r9.asset_id = 9 AND r9.road_edge_id = r1.road_edge_id
        WHERE r1.asset_id = 1;

        UPDATE asset_road_relation
        SET asset_id = 9,
            relation_type = 'ADJACENT',
            sequence_no = 2
        WHERE asset_id = 1;

        UPDATE transport_asset a
        JOIN (
            SELECT ROUND(AVG(ST_X(ST_Centroid(ST_SRID(e.geom, 0)))), 7) AS lon,
                   ROUND(AVG(ST_Y(ST_Centroid(ST_SRID(e.geom, 0)))), 7) AS lat
            FROM asset_road_relation ar
            JOIN road_edge e ON e.id = ar.road_edge_id
            WHERE ar.asset_id = 9
        ) c ON 1 = 1
        SET a.longitude = c.lon,
            a.latitude = c.lat,
            a.geom = CASE WHEN c.lon IS NULL OR c.lat IS NULL THEN a.geom ELSE ST_SRID(Point(c.lon, c.lat), 4326) END
        WHERE a.id = 9;

        UPDATE fragility_model SET platform_asset_id = 9 WHERE platform_asset_id = 1;
        DELETE FROM analysis_result WHERE result_scope = 'ASSET' AND target_key = '1' COLLATE utf8mb4_unicode_ci;
        DELETE FROM transport_asset WHERE id = 1;
    END IF;

    -- 3. 收窄 service_status 历史数据并删除 SYSTEM_SEED 假重车任务
    UPDATE transport_asset SET service_status = 'IN_SERVICE' WHERE service_status = 'MAINTENANCE';
    DELETE FROM analysis_task
    WHERE task_type = 'HEAVY'
      AND JSON_UNQUOTE(JSON_EXTRACT(input_json, '$.source')) = 'SYSTEM_SEED';

    COMMIT;

    -- 4. 精简字段与约束
    CALL sp_drop_col_if_exists('transport_asset', 'design_grade');
    CALL sp_drop_col_if_exists('transport_asset', 'design_speed_kmh');
    CALL sp_drop_col_if_exists('bridge_detail', 'design_load_grade');
    CALL sp_drop_col_if_exists('bridge_detail', 'vertical_clearance_m');
    CALL sp_drop_col_if_exists('bridge_detail', 'horizontal_clearance_m');
    CALL sp_drop_col_if_exists('tunnel_detail', 'section_type');
    CALL sp_drop_col_if_exists('tunnel_detail', 'lane_count');

    ALTER TABLE bridge_detail
        MODIFY COLUMN design_load_ton DECIMAL(10,2) NULL COMMENT '限载/允许通行总重（t）';

    IF EXISTS (
        SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
        WHERE CONSTRAINT_SCHEMA = DATABASE()
          AND TABLE_NAME = 'transport_asset'
          AND CONSTRAINT_NAME = 'ck_transport_asset_status'
          AND CONSTRAINT_TYPE = 'CHECK'
    ) THEN
        ALTER TABLE transport_asset DROP CHECK ck_transport_asset_status;
    END IF;

    ALTER TABLE transport_asset
        ADD CONSTRAINT ck_transport_asset_status CHECK (service_status IN ('IN_SERVICE', 'CLOSED'));
END$$

DELIMITER ;

CALL sp_asset_cleanup_20261207();

DROP PROCEDURE IF EXISTS sp_asset_cleanup_20261207;
DROP PROCEDURE IF EXISTS sp_drop_col_if_exists;
