-- Apply to the selected HOJ database before updating the application instances.
-- All instances of the new version require a JWT with the account credential version.
SET @hoj_credential_version_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'user_info' AND column_name = 'credential_version'
    ),
    'SELECT 1',
    'ALTER TABLE user_info ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 0'
);
PREPARE hoj_credential_version_stmt FROM @hoj_credential_version_ddl;
EXECUTE hoj_credential_version_stmt;
DEALLOCATE PREPARE hoj_credential_version_stmt;
SET @hoj_credential_version_ddl = NULL;
