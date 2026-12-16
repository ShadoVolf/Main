-- ============================================================================
-- Интеграция Main с P Mail Server (ветка Main_mail_server_integration)
-- Дата: 2026-12-12
--
-- Состав:
--   1) Колонка Domain в таблице ServerList (домен почты; для остальных
--      типов серверов не используется)
--   2) Строка почтового сервера в ServerList (Type='Mail' - та же таблица,
--      что и для mySql/Aplication серверов; MailServerConfig читает её
--      первой и кэширует результат в файл mail_server.config)
--   3) Таблица mail_server_mailboxes - хранение всех ящиков почтового
--      сервера (структура совпадает с tools/create_tables.sql проекта
--      P_Mail_Server_console; сервер создаёт её автоматически, здесь -
--      для явности и идемпотентности)
--   4) Ящики Main: main (отправитель, SMTP AUTH), main_log / main_warning /
--      main_error (сообщения от самого сервера), app_log / app_warning /
--      app_error (сообщения от приложений-клиентов)
--
-- P Mail Server при старте читает mail_server_mailboxes
-- (sync_mailboxes_from_db) и создаёт отсутствующие ящики локально,
-- поэтому после выполнения этого скрипта достаточно перезапустить
-- почтовый сервер.
--
-- Скрипт идемпотентный: повторный запуск ничего не меняет.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1) Колонка Domain в ServerList (добавляется только если ещё нет)
-- ----------------------------------------------------------------------------
SET @col_exists = (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'ServerList'
                      AND COLUMN_NAME = 'Domain');
SET @ddl = IF(@col_exists = 0,
    'ALTER TABLE `ServerList` ADD COLUMN `Domain` VARCHAR(100) NULL DEFAULT NULL COMMENT ''Почтовый домен (для Type=Mail)'''
    , 'SELECT ''ServerList.Domain already exists''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ----------------------------------------------------------------------------
-- 2) Почтовый сервер в ServerList.
--    Type='Mail', Online='1', Active='1' - так его находит MailServerConfig
--    (выборка как у mySql/Aplication серверов, Active приоритетнее).
--    ЗАМЕНИТЕ Name/IP/Port/Login/Password/Domain на реальные значения
--    вашего стенда. Port 8010 и Domain morion.npk2 - значения по умолчанию
--    P Mail Server (config.example.json).
-- ----------------------------------------------------------------------------
INSERT INTO `ServerList` (`Name`, `IP`, `Port`, `Online`, `Active`, `Type`, `Role`, `Login`, `Password`, `Sort`, `Domain`)
SELECT 'MAILSRV', '172.16.20.20', '8010', '1', '1', 'Mail', 'Master', 'main', 'Qwerty10', '0', 'morion.npk2'
 WHERE NOT EXISTS (SELECT 1 FROM `ServerList` WHERE `Type` = 'Mail');

-- ----------------------------------------------------------------------------
-- 3) Таблица ящиков почтового сервера (создаётся и самим P Mail Server;
--    здесь - CREATE TABLE IF NOT EXISTS, конфликтов нет)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `mail_server_mailboxes` (
    `id`          INT AUTO_INCREMENT PRIMARY KEY,
    `login`       VARCHAR(64)  NOT NULL,
    `func`        VARCHAR(100) NULL,
    `domain`      VARCHAR(100) NOT NULL DEFAULT 'example.local',
    `password`    VARCHAR(64)  NULL,
    `description` VARCHAR(255) NULL,
    `email`       VARCHAR(150) NULL,
    `enabled`     TINYINT(1)   NOT NULL DEFAULT 1,
    `created_at`  DATETIME     NULL,
    `source`      VARCHAR(16)  NULL DEFAULT 'web',
    UNIQUE KEY `uq_msbox_login` (`login`)
) ENGINE=MyISAM DEFAULT CHARSET=cp1251;

-- ----------------------------------------------------------------------------
-- 4) Ящики Main.
--    main         - ящик-отправитель сервера Main (SMTP AUTH на P Mail Server);
--    main_*       - сообщения от САМОГО СЕРВЕРА Main (обработка/синхронизация):
--                   категории log/warning/error по логике системных ящиков
--                   почтового сервера (log/warnings/errors);
--    app_*        - сообщения от ПРИЛОЖЕНИЙ-клиентов (сервлеты Log_Servlet /
--                   ErrorLog_Servlet, письма установок).
--    Пароли получателей пустые (открытые ящики, как системные log/warnings/
--    errors самого почтового сервера); пароль main используется для SMTP AUTH.
-- ----------------------------------------------------------------------------
INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'main', 'sender', 'morion.npk2', 'Qwerty10', 'Ящик-отправитель сервера Main. Используется для SMTP AUTH при отправке писем через P Mail Server.', 'main@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'main');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'main_log', 'log', 'morion.npk2', '', 'Штатные отчёты и лог работы сервера Main (сообщения от самого сервера). Аналог системного ящика log почтового сервера.', 'main_log@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'main_log');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'main_warning', 'warning', 'morion.npk2', '', 'Предупреждения сервера Main (сообщения от самого сервера). Аналог системного ящика warnings почтового сервера.', 'main_warning@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'main_warning');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'main_error', 'error', 'morion.npk2', '', 'Ошибки сервера Main (сообщения от самого сервера). Аналог системного ящика errors почтового сервера.', 'main_error@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'main_error');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'app_log', 'app_log', 'morion.npk2', '', 'Штатные отчёты и логи клиентских приложений (сервлеты Log_Servlet, письма установок).', 'app_log@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'app_log');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'app_warning', 'app_warning', 'morion.npk2', '', 'Предупреждения клиентских приложений (сервлеты Log_Servlet, письма установок).', 'app_warning@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'app_warning');

INSERT INTO `mail_server_mailboxes` (`login`, `func`, `domain`, `password`, `description`, `email`, `enabled`, `created_at`, `source`)
SELECT 'app_error', 'app_error', 'morion.npk2', '', 'Ошибки клиентских приложений (сервлеты ErrorLog_Servlet, письма установок).', 'app_error@morion.npk2', 1, NOW(), 'import'
 WHERE NOT EXISTS (SELECT 1 FROM `mail_server_mailboxes` WHERE `login` = 'app_error');
