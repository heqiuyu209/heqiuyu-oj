USE hoj;

-- Wave 3: Admin-editable knowledge learning path config
CREATE TABLE IF NOT EXISTS knowledge_learning_path_config (
  id INT NOT NULL PRIMARY KEY,
  content_json LONGTEXT NOT NULL,
  updated_by VARCHAR(64) DEFAULT '',
  gmt_modified DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
