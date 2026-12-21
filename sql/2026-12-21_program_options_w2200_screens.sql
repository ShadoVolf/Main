-- ============================================================================
-- Миграция БД для ветки:
--   Main/w2200-status-screens
-- Дата: 2026-12-21
--
-- Скрипт идемпотентный: можно запускать повторно, ошибки не возникнет.
-- Рекомендуется выполнять по одному оператору за раз.
--
-- Состав:
--   1) Новые параметры программы синхронизации (клиент JavaSync_New,
--      ветка web8-w2200-screens) — управление циклом скриншотов W2200
--      и контролем выхода камеры на температуру:
--        ScreenShotSyncronization — 1 = цикл включён (0 = выключен);
--        ScreenShotIntervalMin   — период скриншотов, минут (по умолчанию 5);
--        W2200TempDT             — допуск dt, десятых °C (30 = 3.0 °C):
--                                   |Set − Actual| > dt → отклонение;
--        W2200WarnTimeMin        — deltaTime, минут: отклонение дольше
--                                   этого → warning «Проблема с установкой
--                                   температуры в камере» (по умолчанию 10);
--        W2200ErrorTimeMin       — ErrorTime, минут: отклонение дольше
--                                   этого → ошибка выхода камеры на
--                                   температуру (по умолчанию 30).
--
-- Параметры видны и редактируются в web-интерфейсе клиента на странице
-- «Настройки» (форма строится по всем ключам LoadOptions).
-- Значения читает клиент: SyncController.start() (интервалы),
-- ScreenShotSync.doCycle() (dt/deltaTime/ErrorTime).
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) ScreenShotSyncronization: включение цикла скриншотов (1 = включён)
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'ScreenShotSyncronization'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'ScreenShotSyncronization');

-- Значение по умолчанию '1' для всех зарегистрированных программ,
-- у которых этот параметр еще не задан.
INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '1'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'ScreenShotSyncronization'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ----------------------------------------------------------------------------
-- 2) ScreenShotIntervalMin: период скриншотов, минут (по умолчанию 5)
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'ScreenShotIntervalMin'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'ScreenShotIntervalMin');

INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '5'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'ScreenShotIntervalMin'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ----------------------------------------------------------------------------
-- 3) W2200TempDT: допуск dt в десятых градуса (30 = 3.0 °C)
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'W2200TempDT'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'W2200TempDT');

INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '30'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'W2200TempDT'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ----------------------------------------------------------------------------
-- 4) W2200WarnTimeMin: deltaTime, минут (по умолчанию 10) — порог warning
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'W2200WarnTimeMin'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'W2200WarnTimeMin');

INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '10'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'W2200WarnTimeMin'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;

-- ----------------------------------------------------------------------------
-- 5) W2200ErrorTimeMin: ErrorTime, минут (по умолчанию 30) — порог ошибки
-- ----------------------------------------------------------------------------
INSERT INTO `Program_Options_Parameters` (`Name`)
SELECT 'W2200ErrorTimeMin'
 WHERE NOT EXISTS (SELECT 1 FROM `Program_Options_Parameters` WHERE `Name` = 'W2200ErrorTimeMin');

INSERT INTO `Program_Options_Service` (`ID`, `Parametr`, `Value`)
SELECT t.`ID`, p.`ID`, '30'
  FROM `Program_Options_ID` t
  JOIN `Program_Options_Parameters` p ON p.`Name` = 'W2200ErrorTimeMin'
  LEFT JOIN `Program_Options_Service` s
         ON s.`ID` = t.`ID` AND s.`Parametr` = p.`ID`
 WHERE s.`ID` IS NULL;
