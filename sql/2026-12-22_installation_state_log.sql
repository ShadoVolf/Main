-- ============================================================================
-- Журнал состояния установок (Start/Stop) — Main, ветка w2200-screens-serial-email
-- Клиент JavaSync_New при запуске/остановке шлёт событие на сервлет Programs
-- (команда StateEvent): Event, Message, DateTime, Serial, IP, ID.
--
-- Таблица создаётся АВТОМАТИЧЕСКИ при первом событии (InstallationStateLog.
-- ensureTable); этот скрипт - для ручного создания/проверки на существующих БД.
--
-- ДУБЛИРОВАНИЕ событий ПСИ в Rocket.Chat (Main, ветка db-sync-admin-remove-lotrk-fixes):
-- каждое событие Start/Stop ДОПОЛНИТЕЛЬНО отправляется на alert-сервер RoketBot
-- (HTTP POST /psi) и попадает в ОТДЕЛЬНЫЙ канал ПСИ (PSI_CHANNEL бота).
-- Настройки alert-сервера - строка в ServerList Type='Alert', Active='1', Online='1':
--   IP   - машина RoketBot (alert-сервер);
--   Port - ALERT_HTTP_PORT (по умолчанию 8085);
--   Login - X-Alert-Token (латиница/цифры; пусто = без токена).
-- Пока строки Type='Alert' нет, дублирование отключено (события пишутся только
-- в installation_state_log). Пример строки (IP/Port/Login подставьте под свою
-- сеть, вставлять один раз):
--
-- INSERT INTO `ServerList`
--   (`Type`,`Name`,`IP`,`Port`,`Online`,`Active`,`Login`,`Password`,`Role`,`ServerN`)
-- VALUES
--   ('Alert','RoketBot alert','172.16.20.30','8085','1','1','','','Alert','1');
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
