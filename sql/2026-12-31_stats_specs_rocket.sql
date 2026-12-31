-- ============================================================================
-- Спецификации, статистика по изделиям, задания в Rocket.Chat (Main)
-- Дата: 2026-12-31, ветка feature/specs-stats-rocket
--
-- 1) Пользователи: колонка Rocket_Chat — логин в Rocket.Chat (куда бот шлёт
--    сообщения со статистикой по заданию). Если пусто — при создании задания
--    портал спросит логин и сохранит его сюда.
-- 2) Таблицы статистики и заданий:
--    item_stats      — снимки статистики по изделию (автоматизация сбора);
--    stats_tasks     — задания: изделие + пользователь + расписание;
--    stats_task_runs — история выполнений заданий.
-- 3) ServerList: сервер Rocket.Chat (REST API бота) Type='RocketChat'.
--
-- Скрипт идемпотентный: повторный запуск ничего не меняет.
-- ЗАМЕНИТЕ значения Rocket.Chat (IP/Port/Login/Password) на реальные.
-- ============================================================================

-- 1. Колонка Rocket_Chat у пользователей -----------------------------------
SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE()
               AND TABLE_NAME = 'пользователи' AND COLUMN_NAME = 'Rocket_Chat');
SET @sql := IF(@col = 0,
  'ALTER TABLE `пользователи` ADD COLUMN `Rocket_Chat` VARCHAR(64) NULL AFTER `Email`',
  'SELECT "пользователи.Rocket_Chat уже есть"');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. Снимки статистики по изделиям (автоматический сбор) -------------------
CREATE TABLE IF NOT EXISTS `item_stats` (
  `ID`        INT          NOT NULL AUTO_INCREMENT,
  `Item`      VARCHAR(128) NOT NULL,          -- изделие (спецификация, marker.Name)
  `Param`     VARCHAR(64)  NOT NULL DEFAULT '',-- параметр (psi_codificator) или ''
  `Period`    VARCHAR(16)  NOT NULL DEFAULT 'day', -- day|week|month|all
  `N`         INT          NOT NULL DEFAULT 0, -- измерений
  `Good`      INT          NOT NULL DEFAULT 0,
  `Bad`       INT          NOT NULL DEFAULT 0,
  `MinV`      DOUBLE       NULL,
  `MaxV`      DOUBLE       NULL,
  `Avg`       DOUBLE       NULL,
  `Median`    DOUBLE       NULL,
  `StdDev`    DOUBLE       NULL,
  `MskCount`  INT          NOT NULL DEFAULT 0, -- партий МСК в расчёте
  `ComputedAt` DATETIME    NULL,
  PRIMARY KEY (`ID`),
  UNIQUE KEY `uq_item_stats` (`Item`, `Param`, `Period`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

-- 3. Задания: статистика по изделию -> пользователю в Rocket.Chat ----------
CREATE TABLE IF NOT EXISTS `stats_tasks` (
  `ID`         INT          NOT NULL AUTO_INCREMENT,
  `Item`       VARCHAR(128) NOT NULL,          -- изделие (спецификация)
  `Param`      VARCHAR(64)  NOT NULL DEFAULT '',-- параметр или '' (все)
  `Period`     VARCHAR(16)  NOT NULL DEFAULT 'week',
  `UserID`     INT          NOT NULL DEFAULT 0,-- пользователь портала
  `UserName`   VARCHAR(64)  NOT NULL DEFAULT '',
  `RocketUser` VARCHAR(64)  NOT NULL DEFAULT '',-- логин Rocket.Chat
  `Schedule`   VARCHAR(16)  NOT NULL DEFAULT 'daily', -- manual|hourly|daily|weekly|monthly
  `RunAt`      VARCHAR(5)   NOT NULL DEFAULT '08:00', -- время суток ЧЧ:ММ
  `WeekDay`    TINYINT      NOT NULL DEFAULT 1, -- день недели (1=Пн) для weekly
  `DayOfMonth` TINYINT      NOT NULL DEFAULT 1, -- день месяца для monthly
  `WithPdf`    TINYINT      NOT NULL DEFAULT 1, -- прикладывать PDF-отчёт
  `Enabled`    TINYINT      NOT NULL DEFAULT 1,
  `LastRun`    DATETIME     NULL,
  `NextRun`    DATETIME     NULL,
  `LastStatus` VARCHAR(32)  NOT NULL DEFAULT '',
  `LastResult` TEXT         NULL,
  `CreatedBy`  VARCHAR(64)  NOT NULL DEFAULT '',
  `CreatedAt`  DATETIME     NULL,
  PRIMARY KEY (`ID`),
  KEY `idx_stats_tasks_next` (`Enabled`, `NextRun`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

-- История выполнений заданий
CREATE TABLE IF NOT EXISTS `stats_task_runs` (
  `ID`      INT         NOT NULL AUTO_INCREMENT,
  `TaskID`  INT         NOT NULL,
  `RanAt`   DATETIME    NULL,
  `Ok`      TINYINT     NOT NULL DEFAULT 0,
  `Manual`  TINYINT     NOT NULL DEFAULT 0,   -- запущено вручную (не по расписанию)
  `Message` TEXT        NULL,
  PRIMARY KEY (`ID`),
  KEY `idx_stats_task_runs` (`TaskID`, `ID`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

-- 4. Сервер Rocket.Chat (REST API бота) в ServerList ------------------------
-- Как читает servlets.stats.RocketChat:
--   SELECT ... FROM ServerList WHERE Type='RocketChat' AND Online='1' AND Active='1'
--     ORDER BY ID ASC -> первая найденная строка.
-- Назначение колонок для Type='RocketChat':
--   IP       - адрес Rocket.Chat (например rc.morion.com.ru);
--   Port     - порт REST API (443 для https, 3000 по умолчанию);
--   Login    - имя пользователя-бота (с правами login/im.create/chat.postMessage);
--   Password - пароль бота;
--   Domain   - 'https' или 'http' (пусто = http).
INSERT INTO `ServerList`
    (`Type`, `Name`, `IP`, `Port`, `Online`, `Active`, `Login`, `Password`, `Role`, `ServerN`)
SELECT 'RocketChat', 'Rocket.Chat (бот статистики)', 'rc.morion.com.ru', '443', '1', '1',
       '', '', 'RocketChat', '1'
  WHERE NOT EXISTS (SELECT 1 FROM `ServerList` WHERE `Type` = 'RocketChat');

-- Проверка после выполнения:
SELECT `ID`, `Type`, `Name`, `IP`, `Port`, `Login` FROM `ServerList` WHERE `Type`='RocketChat';
SHOW COLUMNS FROM `пользователи` LIKE 'Rocket_Chat';
