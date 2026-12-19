-- ============================================================================
-- Миграция БД для ветки:
--   Main/program_options_id_registration_defaults
-- Дата: 2026-12-19
--
-- Скрипт идемпотентный: можно запускать повторно, ошибки не возникнет.
-- Рекомендуется выполнять по одному оператору за раз.
--
-- Состав:
--   1) Колонка WEB в таблице Program_Options_ID
--      (тип клиента, работающего с этой записью; клиент JavaSync_New
--       обращается к серверу по HTTP и помечается значением 'JavaHTTP').
--
-- Заполнение Date_Registration (для записей, где она пуста) и WEB
-- выполняется ПРОГРАММНО на сервере: при получении текущим клиентом своего
-- ID программы (servlets/programs/programs.java: getProgramID ->
-- fillRegistrationDefaults). Массовый UPDATE в этой миграции сознательно
-- не делается, чтобы не фиксировать ложную дату регистрации для давно
-- существующих установок - дата проставляется при первом обращении
-- клиента после развертывания.
--
-- Справочно - полное текущее описание таблицы:
--   CREATE TABLE `Program_Options_ID` (
--     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
--     `Type` INTEGER(11) DEFAULT NULL,
--     `IP` CHAR(100) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Serial` CHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Machine_Type` INTEGER(11) DEFAULT NULL,
--     `Date_Registration` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL
--       COMMENT 'Дата регистрации установки (yyyy-MM-dd HH:mm:ss)',
--     `WEB` VARCHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     PRIMARY KEY USING BTREE (`ID`),
--     UNIQUE KEY `ID` USING BTREE (`ID`)
--   ) ENGINE=MyISAM
--   AUTO_INCREMENT=283 ROW_FORMAT=FIXED CHARACTER SET 'cp1251'
--   COLLATE 'cp1251_bulgarian_ci';
-- ============================================================================

-- ----------------------------------------------------------------------------
-- Колонка WEB в таблице Program_Options_ID. Заполняется программно на
-- сервере значением 'JavaHTTP' для записей, у которых она пуста
-- (servlets/programs/programs.java: fillRegistrationDefaults).
-- Добавляется только если еще не существует.
-- ----------------------------------------------------------------------------
SET @col_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'Program_Options_ID'
                      AND COLUMN_NAME = 'WEB');
SET @ddl = IF(@col_exists = 0,
    'ALTER TABLE `Program_Options_ID` ADD COLUMN `WEB` VARCHAR(30) NULL DEFAULT NULL'
    , 'SELECT ''WEB already exists''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ----------------------------------------------------------------------------
-- Справочно: колонка Date_Registration уже добавлена миграцией
-- sql/2026-12-04_program_registration_updates.sql. Ниже проверка на случай,
-- если база-получатель миграцию 2026-12-04 не получала.
-- ----------------------------------------------------------------------------
SET @col_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'Program_Options_ID'
                      AND COLUMN_NAME = 'Date_Registration');
SET @ddl = IF(@col_exists = 0,
    'ALTER TABLE `Program_Options_ID` ADD COLUMN `Date_Registration` VARCHAR(19) NULL DEFAULT NULL COMMENT ''Дата регистрации установки (yyyy-MM-dd HH:mm:ss)'''
    , 'SELECT ''Date_Registration already exists''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
