-- ============================================================================
-- Исправление SMTP-авторизации Main на P Mail Server (Ошибка авторизации)
-- Дата: 2026-12-14
--
-- Причина ошибки авторизации ("AUTH failed: login=main", SMTP 535
-- Authentication credentials invalid в журнале почтового сервера):
--   в рабочей базе ServerList строка почтового сервера (ID=36,
--   Type='Mail') содержит пароль '9910', а ящик main на почтовом сервере
--   (mail_server_mailboxes, см. 2026-12-12_mail_server_integration.sql)
--   имеет пароль 'Qwerty10'. P Mail Server сравнивает пароль AUTH с
--   паролем ящика (mail_server/smtp_server.py: mailbox.password ==
--   password), поэтому любая отправка с сервера Main отклоняется по
--   авторизации.
--
-- Скрипт выравнивает ServerList с состоянием ящиков почтового сервера
-- (mailbox main / Qwerty10 / morion.npk2) и приводит строку почтового
-- сервера к виду, который ожидает MailServerConfig (Type='Mail',
-- Online='1', Active='1').
--
-- Пароль здесь ДОЛЖЕН совпадать с паролем ящика main на почтовом сервере.
-- Если на вашем стенде пароль ящика main другой - замените 'Qwerty10'
-- ниже на фактический пароль ящика (или поменяйте пароль ящика на
-- почтовом сервере, см. комментарий в конце файла).
--
-- Скрипт идемпотентный: повторный запуск ничего не ломает.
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
-- 2) Строка почтового сервера: Login/Password/Domain/Port как у ящика main
--    на P Mail Server. Name/IP стенда не трогаем ( остаются как есть,
--    например 'D-0215'/'D-0215' у строки ID=36).
--    Port 8010 - порт SMTP P Mail Server (config.example.json).
-- ----------------------------------------------------------------------------
UPDATE `ServerList`
SET `Login`     = 'main',
    `Password`  = 'Qwerty10',
    `Domain`    = 'morion.npk2',
    `Port`      = '8010',
    `Online`    = '1',
    `Active`    = '1',
    `Type`      = 'Mail'
WHERE `Type` = 'Mail';

-- ----------------------------------------------------------------------------
-- 3) Если строки Type='Mail' нет (например, её удалили) - добавить:
--    значения Name/IP как в дампе стенда (ID=36: 'D-0215'/'D-0215'),
--    Login/Password - ящик-отправитель main.
-- ----------------------------------------------------------------------------
INSERT INTO `ServerList` (`Name`, `IP`, `Port`, `Online`, `Active`, `Type`, `ServerN`, `Role`, `Login`, `Password`, `Driver`, `Domain`)
SELECT 'D-0215', 'D-0215', '8010', '1', '1', 'Mail', 1, 'Work', 'main', 'Qwerty10', 'Mail', 'morion.npk2'
 WHERE NOT EXISTS (SELECT 1 FROM `ServerList` WHERE `Type` = 'Mail');

-- ----------------------------------------------------------------------------
-- 4) Ящик-отправитель main на ПОЧТОВОМ сервере должен существовать и быть
--    включён (mail_server_mailboxes в БД почтового сервера; после правки
--    достаточно перезапустить P Mail Server - sync_mailboxes_from_db).
--    Выполнять на БД почтового сервера. Обычно не требуется: ящик создан
--    скриптом 2026-12-12_mail_server_integration.sql.
-- ----------------------------------------------------------------------------
-- UPDATE `mail_server_mailboxes`
-- SET `password` = 'Qwerty10', `enabled` = 1, `domain` = 'morion.npk2'
-- WHERE `login` = 'main';

-- Если фактический пароль ящика main на вашем стенде НЕ 'Qwerty10'
-- (например, '9910') и менять ServerList нельзя, то вместо пункта 2
-- выполните на БД ПОЧТОВОГО СЕРВЕРА:
-- UPDATE `mail_server_mailboxes` SET `password` = '9910' WHERE `login` = 'main';
-- и укажите тот же пароль в ServerList (Password) - главное, чтобы
-- пароль в ServerList Type='Mail' совпадал с паролем ящика main
-- на почтовом сервере.

-- ----------------------------------------------------------------------------
-- 5) Проверка результата (нажать после выполнения):
-- ----------------------------------------------------------------------------
-- SELECT ID, Name, IP, Port, Online, Active, Type, Role, Login, Password, Domain
--   FROM ServerList WHERE Type = 'Mail';
-- Ожидаемо: Port=8010, Online=1, Active=1, Login='main',
--           Password=пароль ящика main, Domain='morion.npk2'.
