-- ============================================================================
-- Журнал состояния установок (Start/Stop) — Main, ветка w2200-screens-serial-email
-- Клиент JavaSync_New при запуске/остановке шлёт событие на сервлет Programs
-- (команда StateEvent): Event, Message, DateTime, Serial, IP, ID.
--
-- Таблица создаётся АВТОМАТИЧЕСКИ при первом событии (InstallationStateLog.
-- ensureTable); этот скрипт - для ручного создания/проверки на существующих БД.
--
-- Выполнять в БД coordinator (MySQL), кодировка cp1251 — как у соседних таблиц.
-- Идемпотентно: при наличии таблицы ничего не делает.
-- ============================================================================
SET @dbname = DATABASE();
SET @tname = 'installation_state_log';
SET @exists := (SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = @tname);
SET @sql := IF(@exists = 0,
  'CREATE TABLE `installation_state_log` (
     `ID` INTEGER(11) NOT NULL AUTO_INCREMENT,
     `Event` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Serial` VARCHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `Message` VARCHAR(500) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     `ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,
     PRIMARY KEY (`ID`)
   ) ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci',
  'SELECT ''installation_state_log: already exists''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
