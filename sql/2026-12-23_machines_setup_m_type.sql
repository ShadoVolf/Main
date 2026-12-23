-- ============================================================================
-- Раздельная синхронизация Setup-файлов установок Saunders (старый / новый тип)
-- Ветка: fix/saunders-setup-m-type
-- Дата: 2026-12-23
--
-- Setup-файлы Saunders СТАРОГО и НОВОГО формата несовместимы, а сервер ведёт
-- файлы установки по коду machines.M_Type (servlets.SyncFiles.Files:
-- testSetupFiles / Write_Setup_Files; клиент запрашивает тип через
-- getMachineServlet). МЕНЯТЬ M_Type НЕЛЬЗЯ: код типа уходит в данные
-- измерений (MeasureSQL пишет его в psi_data / SetupData / PostProcessData),
-- DashBoard_New выбирает по нему конфигурации протоколов
-- (ms_table_headers.Machine_Type) и ветвится по кодам (Machine_Type == 25
-- и т.п.).
--
-- Решение: НОВАЯ колонка machines.Setup_M_Type — код набора файлов
-- установки. NULL/пусто → файлы установки ведутся по M_Type, как раньше
-- (сервер читает колонку с fallback'ом, поэтому миграцию можно применять
-- ПОСЛЕ обновления сервера — до ALTER TABLE всё продолжает работать).
--
--    W2200(72739)  — Saunders СТАРОГО типа, Setup-файлы старого формата
--                    → отдельный набор с кодом 27;
--    остальные Saunders (73179, 76648, 87560, Admin) и все прочие машины
--                    → Setup_M_Type = NULL, работают по M_Type (Saunders=1).
--
-- machines.Type остаётся 'Saunders' — имя используется как ключ в других
-- проектах; M_Type остаётся 1 — данные измерений не затрагиваются.
-- Поле Name/IP/Serial не меняются. Новым установкам старого типа указывайте
-- Setup_M_Type = 27.
--
-- Повторный запуск: ALTER TABLE при уже существующей колонке вернёт ошибку
-- «Duplicate column name» — просто пропустите этот оператор.
-- ============================================================================

ALTER TABLE `machines` ADD COLUMN `Setup_M_Type` int(11) DEFAULT NULL;

UPDATE `machines` SET `Setup_M_Type` = 27 WHERE `ID` = 1;
