-- 用户算法方向称号表（每周一凌晨 2:00 定时任务全量重建）
-- group_code='PRIMARY' 的行是用户最终展示称号（含多称号收敛结果）
-- 其余行是各算法方向的明细（方向 code、名次、独立解题数）
-- 可重复执行；已有库升级时同样执行本文件，再更新业务后端
USE `hoj`;
CREATE TABLE IF NOT EXISTS user_algorithm_title (
  id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  uid VARCHAR(32) NOT NULL,
  group_code VARCHAR(64) NOT NULL COMMENT 'PRIMARY=展示称号，其余=方向明细',
  rank_no INT NOT NULL DEFAULT 0,
  solved INT NOT NULL DEFAULT 0,
  title VARCHAR(128) NOT NULL,
  school VARCHAR(200) DEFAULT NULL COMMENT '生成时的学校快照',
  gmt_create DATETIME DEFAULT CURRENT_TIMESTAMP,
  gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_uid_group (uid, group_code),
  KEY idx_group_rank (group_code, rank_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户算法方向称号';
