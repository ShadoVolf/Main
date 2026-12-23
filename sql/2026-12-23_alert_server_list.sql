-- ============================================================================
-- Alert-сервер RoketBot в ServerList (Main, ветка filearchive-remote-restore)
-- Дата: 2026-12-23
--
-- Настройки сервера для отправки сообщений от установок (события ПСИ
-- Start/Stop, InstallationStateLog / AlertSender) берутся из ServerList,
-- ТИП СЕРВЕРА 'Alert' — по аналогии с почтовым сервером (Type='Mail').
--
-- Как читает AlertSender ( servlets.service.AlertSender.loadFromDB ):
--   SELECT ... FROM ServerList WHERE Type='Alert' AND Online='1' AND Active='1'
--   ORDER BY ID ASC  ->  первая найденная строка.
--
-- Назначение колонок для Type='Alert':
--   IP     - адрес машины RoketBot (alert-сервер);
--   Port   - ALERT_HTTP_PORT alert-сервера (по умолчанию 8085);
--   Login  - X-Alert-Token (токен авторизации alert-сервера; пусто = без токена);
--   Domain - путь проксирования (не используется, пусто).
--
-- Пока строки Type='Alert' нет (или Online/Active='0'), дублирование событий
-- ПСИ в Rocket.Chat тихо отключено - события пишутся только в таблицу
-- installation_state_log. После появления строки включается автоматически
-- (периодическая перепроверка, интервал 60 с); удалять/деактивировать строку
-- для отключения дублирования тоже можно на живом сервере.
--
-- Кэш: при первом успешном чтении БД настройки сохраняются в файл
-- alert_server.config рядом с приложением (как mail_server.config у
-- MailServerConfig) - при недоступной БД отправка работает по файлу.
--
-- Скрипт идемпотентный: повторный запуск ничего не меняет.
-- ЗАМЕНИТЕ IP/Port/Login на реальные значения вашего стенда
-- (8085 - значение по умолчанию ALERT_HTTP_PORT RoketBot).
-- ============================================================================

INSERT INTO `ServerList`
    (`Type`, `Name`, `IP`, `Port`, `Online`, `Active`, `Login`, `Password`, `Role`, `ServerN`)
SELECT 'Alert', 'RoketBot alert', '172.16.20.30', '8085', '1', '1', '', '', 'Alert', '1'
  WHERE NOT EXISTS (SELECT 1 FROM `ServerList` WHERE `Type` = 'Alert');

-- Проверка после выполнения:
SELECT `ID`, `Type`, `Name`, `IP`, `Port`, `Online`, `Active`, `Login`
  FROM `ServerList` WHERE `Type` = 'Alert';
