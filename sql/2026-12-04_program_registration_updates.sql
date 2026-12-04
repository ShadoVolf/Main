-- Миграция БД для ветки Main_test_program_registration_fix
-- Дата: 2026-12-04
--
-- 1) Добавляется колонка с датой регистрации установки в таблицу Program_Options_ID.
--    Колонка заполняется программно при регистрации (servlets/programs/programs.java,
--    методы regProgram / regUserProgram, формат yyyy-MM-dd HH:mm:ss).
--
ALTER TABLE `Program_Options_ID`
    ADD COLUMN `Date_Registration` VARCHAR(19) NULL DEFAULT NULL
    COMMENT 'Дата регистрации установки (yyyy-MM-dd HH:mm:ss)';

-- 2) Формат даты в Program_Status.Date и ErrorLog.Date изменен на сортируемый
--    yyyy-MM-dd HH:mm:ss (см. Utils/ServerDate.java). Новые записи пишутся в новом формате.
--    Старые записи (формат dd.MM.yy hh:mm:ss, например 04.12.26 09:15:00) при
--    необходимости можно привести к новому формату следующими запросами:
--
-- UPDATE `Program_Status`
--    SET `Date` = CONCAT('20', SUBSTRING(`Date`, 7, 2), '-',
--                        SUBSTRING(`Date`, 4, 2), '-',
--                        SUBSTRING(`Date`, 1, 2), ' ',
--                        SUBSTRING(`Date`, 10, 8))
--  WHERE `Date` REGEXP '^[0-9]{2}\\.[0-9]{2}\\.[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}$';
--
-- UPDATE `ErrorLog`
--    SET `Date` = CONCAT('20', SUBSTRING(`Date`, 7, 2), '-',
--                        SUBSTRING(`Date`, 4, 2), '-',
--                        SUBSTRING(`Date`, 1, 2), ' ',
--                        SUBSTRING(`Date`, 10, 8))
--  WHERE `Date` REGEXP '^[0-9]{2}\\.[0-9]{2}\\.[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}$';
