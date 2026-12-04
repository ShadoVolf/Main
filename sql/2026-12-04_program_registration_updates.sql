-- ============================================================================
-- Миграция БД для веток:
--   Main/Main_test_program_registration_fix
--   JavaSync_New/main_test_local_reg_settings
-- Дата: 2026-12-04
--
-- Скрипт идемпотентный: можно запускать повторно, ошибки не возникнет.
-- Рекомендуется выполнять по одному оператору за раз.
--
-- Состав:
--   1) Колонка Date_Registration в таблице Program_Options_ID
--   2) Параметр AutoUpdate (отключение автообновления программы)
--   3) Параметр Timing_ON (вкл/откл таймингов [TIMING] в консоли клиента)
--
-- Приведение старых дат Program_Status / ErrorLog к сортируемому формату
-- вынесено в отдельный файл: sql/2026-12-04_normalize_old_dates.sql
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) Колонка с датой регистрации установки в таблице Program_Options_ID.
--    Колонка заполняется программно при регистрации
--    (servlets/programs/programs.java: regProgram / regUserProgram).
--    Добавляется только если еще не существует.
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

-- ----------------------------------------------------------------------------
-- 2) Параметр AutoUpdate в списке разрешенных параметров программы.
--    Значение:
--      1 (или отсутствие параметра) - автообновление включено (текущее поведение)
--      0                            - автообновление отключено, программа
--                                     не проверяет и не скачивает обновления
--    Клиент читает параметр при старте (JavaSync2.main).
--    Добавляется только если еще не существует.
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'AutoUpdate'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'AutoUpdate');

-- Значение по умолчанию '1' для всех зарегистрированных программ,
-- у которых этот параметр еще не задан. Чтобы отключить автообновление
-- у конкретной установки, установите Value = '0'.
INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '1'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'AutoUpdate'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ----------------------------------------------------------------------------
-- 3) Параметр Timing_ON - включение/отключение таймингов [TIMING] в консоли
--    клиента. Значение:
--      1 (по умолчанию) - тайминги выводятся
--      0                - тайминги не выводятся
--    Клиент читает параметр при старте; начальное значение до загрузки опций
--    берется из локального файла RegSettings.json.
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'Timing_ON'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'Timing_ON');

-- Значение по умолчанию '1' для всех зарегистрированных программ,
-- у которых этот параметр еще не задан.
INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '1'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'Timing_ON'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ПРИМЕЧАНИЕ: если в таблице Program_Options_Parameters есть другие обязательные
-- (NOT NULL без DEFAULT) колонки, дополните INSERT-ы нужными значениями.
