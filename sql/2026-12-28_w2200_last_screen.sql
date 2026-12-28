-- ============================================================================
-- Миграция БД для ветки:
--   Main/fix/w2200-last-screen-from-db
-- Дата: 2026-12-28
--
-- Скрипт идемпотентный: можно запускать повторно, ошибки не возникнет.
-- Рекомендуется выполнять по одному оператору за раз.
--
-- Состав:
--   1) НОВАЯ таблица w2200_last_screen — ПОСЛЕДНИЙ ТЕКУЩИЙ скрин экрана
--      установки: название файла (FileName) и картинка (ScreenShot,
--      аннотированный PNG в MEDIUMBLOB), одна строка на установку
--      (PRIMARY KEY Program_ID), перезапись при каждом новом скрине
--      (INSERT ... ON DUPLICATE KEY UPDATE — в БД всегда последний).
--
--      Пишут ОБА типа синхронизации:
--        - клиент JavaSync_New (цикл ScreenShotSync): скрин присылается на
--          сервлет UploadScreenShot, сервер пишет строку в
--          W2200Status.storeScreen (JavaSync — через сервлет на сервере);
--        - TCH2200 (ветка feat/w2200-status-screens-tables): пишет строку
--          напрямую в MySQL (у TCH2200 нет сервлета — прямое соединение),
--          статусы/метаданные скринов при этом пишутся в общие таблицы
--          w2200_status / w2200_screens (миграция 2026-12-21), поэтому
--          установка TCH2200 видна в модуле «Состояние установки W2200»
--          вместе с установками W2200.
--
--      Зачем: прежде последний скрин W2200 хранился только ФАЙЛОМ на диске
--      сервера (папка W2200_screens в корне веб-приложения) — при утере
--      файла (очистка каталога, переезд, запакованный WAR без getRealPath)
--      скрин пропадал; у TCH2200 файлов на сервере нет вовсе (клиент
--      пишет в MySQL напрямую). Теперь последний текущий скрин всегда
--      есть в БД. История скринов (w2200_screens + файлы на диске)
--      не меняется.
--
--   2) ЧТЕНИЕ СКРИНОВ ИЗ ТАБЛИЦЫ (ветка fix/w2200-last-screen-from-db):
--      w2200Shot.jsp (отдача PNG по ID из w2200_screens) сначала ищет
--      картинку в w2200_last_screen (по Program_ID + FileName), и только
--      если строки там нет — читает файл с диска сервера (преждешие
--      места: корень сервера/W2200_screens, каталоги из servers_options).
--      Так скрин доступен и когда файла на сервере нет (TCH2200, потеря
--      файла), а прежние скрины из истории продолжают отдаваться с диска.
--
-- Справочно — CREATE TABLE как он выполняется ниже:
--   CREATE TABLE `w2200_last_screen` (
--     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci NOT NULL,
--     `Serial` VARCHAR(50) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `FileName` VARCHAR(100) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Size` INTEGER(11) DEFAULT NULL,
--     `ScreenShot` MEDIUMBLOB,
--     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     PRIMARY KEY (`Program_ID`)
--   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci;
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) Таблица w2200_last_screen (создаётся только при отсутствии)
-- ----------------------------------------------------------------------------
SET @dbname = DATABASE();
SET @tname = 'w2200_last_screen';
SET @exists := (SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = @tname);
SET @sql := IF(@exists = 0,
  'CREATE TABLE `w2200_last_screen` (
     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci NOT NULL,
     `Serial` VARCHAR(50) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `FileName` VARCHAR(100) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Size` INTEGER(11) DEFAULT NULL,
     `ScreenShot` MEDIUMBLOB,
     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     PRIMARY KEY (`Program_ID`)
   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci',
  'SELECT "w2200_last_screen already exists"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
