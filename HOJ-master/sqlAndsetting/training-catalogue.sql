USE hoj;
SET NAMES utf8mb4;

SET @hoj_training_source_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'training' AND column_name = 'source_platform'
);
SET @hoj_training_source_sql = IF(
    @hoj_training_source_exists = 0,
    'ALTER TABLE training ADD COLUMN source_platform VARCHAR(24) DEFAULT NULL',
    'SELECT 1'
);
PREPARE hoj_training_source_upgrade FROM @hoj_training_source_sql;
EXECUTE hoj_training_source_upgrade;
DEALLOCATE PREPARE hoj_training_source_upgrade;

INSERT INTO training_category (name, color)
SELECT '基础语法', '#217e9d' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM training_category WHERE name = '基础语法' AND gid IS NULL);

INSERT INTO training_category (name, color)
SELECT '综合训练', '#217e9d' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM training_category WHERE name = '综合训练' AND gid IS NULL);

SET @hoj_cf_import_available = (
    SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'codeforces_training_import'
);
SET @hoj_training_source_sql = IF(
    @hoj_cf_import_available = 1,
    'UPDATE training t JOIN codeforces_training_import c ON c.training_id = t.id
     SET t.source_platform = ''CODEFORCES'', t.gmt_modified = t.gmt_modified
     WHERE t.source_platform IS NULL AND t.is_group = false',
    'SELECT 1'
);
PREPARE hoj_training_source_upgrade FROM @hoj_training_source_sql;
EXECUTE hoj_training_source_upgrade;
DEALLOCATE PREPARE hoj_training_source_upgrade;

-- 识别关联表启用前的整场训练：题目必须同属一场，简介必须包含该场官方题单链接。
UPDATE training t
INNER JOIN (
    SELECT tid, MIN(REGEXP_SUBSTR(display_id, '^CF-[1-9][0-9]*')) AS contest_key
    FROM training_problem
    GROUP BY tid
    HAVING COUNT(*) = COUNT(CASE WHEN display_id REGEXP '^CF-[1-9][0-9]*[A-Z][A-Z0-9]*$' THEN 1 END)
       AND COUNT(DISTINCT REGEXP_SUBSTR(display_id, '^CF-[1-9][0-9]*')) = 1
) single_contest ON single_contest.tid = t.id
SET t.source_platform = 'CODEFORCES', t.gmt_modified = t.gmt_modified
WHERE t.source_platform IS NULL AND t.is_group = false
  AND LOCATE(CONCAT('https://codeforces.com/contest/',
                    SUBSTRING(single_contest.contest_key, 4), '/problems'), t.description) > 0;
