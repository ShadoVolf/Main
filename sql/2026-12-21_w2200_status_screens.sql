-- ============================================================================
-- Миграция БД для ветки:
--   Main/w2200-status-screens
-- Дата: 2026-12-21
--
-- Скрипт идемпотентный: можно запускать повторно, ошибки не возникнет.
-- Рекомендуется выполнять по одному оператору за раз.
--
-- Состав:
--   1) Таблица w2200_status — журнал состояний камер установки W2200,
--      присылаемых клиентом JavaSync_New (цикл скриншотов ScreenShotSync):
--      статус каждой камеры (RUN/STOP — «Работаем/Стоим»), температуры
--      Set/Actual, признак тревоги (OK/WARNING/ERROR), время с клиента.
--   2) Таблица w2200_screens — журнал полученных скриншотов экрана
--      (аннотированный PNG с рамками и подписями статуса/температур).
--      Скриншоты хранятся на диске в папке W2200_screens КОРНЯ сервера
--      (корня веб-приложения Main; передаётся сервлетом UploadScreenShot
--      из getServletContext().getRealPath("/")). Файлы из корня сервера
--      Tomcat отдаёт по HTTP напрямую, БЕЗ входа на портал:
--        http://<сервер>:<порт>/W2200_screens/<имя>.png
--      — так последний скрин забирает бот RoketBot (ветка
--      feat/w2200-screens-webapp-root; serverlist, перебор серверов).
--      Прежние места (W2200_SCREENS_DIRECTORY из servers_options,
--      SYNC_FILES_DIRECTORY/W2200_screens) при чтении тоже
--      просматриваются — старые скриншоты остаются доступны; в БД —
--      только метаданные (таблица ниже), схема не меняется.
--
-- Читается страницами:
--   web/w2200.jsp + web/w2200Data.jsp (модуль «Состояние установки W2200»),
--   web/w2200Shot.jsp (отдача PNG-скриншота по ID),
--   psiInstallations.jsp (дашборд установок — блок W2200 по последней записи).
--
-- Справочно — CREATE TABLE как он выполняется ниже:
--   CREATE TABLE `w2200_status` (
--     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
--     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Camera` INTEGER(2) DEFAULT NULL,
--     `Status` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Set` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Actual` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `SetTemp` DOUBLE DEFAULT NULL,
--     `ActualTemp` DOUBLE DEFAULT NULL,
--     `Alarm` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     PRIMARY KEY (`ID`)
--   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci;
--   CREATE TABLE `w2200_screens` (
--     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
--     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `FileName` VARCHAR(100) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `Size` INTEGER(11) DEFAULT NULL,
--     `HasWarning` VARCHAR(1) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `HasError` VARCHAR(1) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
--     PRIMARY KEY (`ID`)
--   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci;
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) Таблица w2200_status (создаётся только при отсутствии)
-- ----------------------------------------------------------------------------
SET @dbname = DATABASE();
SET @tname = 'w2200_status';
SET @exists := (SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = @tname);
SET @sql := IF(@exists = 0,
  'CREATE TABLE `w2200_status` (
     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Camera` INTEGER(2) DEFAULT NULL,
     `Status` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Set` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Actual` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `SetTemp` DOUBLE DEFAULT NULL,
     `ActualTemp` DOUBLE DEFAULT NULL,
     `Alarm` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     PRIMARY KEY (`ID`)
   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci',
  'SELECT "w2200_status already exists"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ----------------------------------------------------------------------------
-- 2) Таблица w2200_screens (создаётся только при отсутствии)
-- ----------------------------------------------------------------------------
SET @tname = 'w2200_screens';
SET @exists := (SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = @tname);
SET @sql := IF(@exists = 0,
  'CREATE TABLE `w2200_screens` (
     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `FileName` VARCHAR(100) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Size` INTEGER(11) DEFAULT NULL,
     `HasWarning` VARCHAR(1) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `HasError` VARCHAR(1) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     PRIMARY KEY (`ID`)
   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci',
  'SELECT "w2200_screens already exists"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
