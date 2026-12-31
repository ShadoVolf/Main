# Документация проекта Main (портал НПК-2)

Информационный портал НПК-2 (АО «Морион»): журналы измерений ПСИ,
маркировка, номенклатура и спецификации, файловый архив, синхронизация
баз данных установок и статистика изделий с рассылкой в Rocket.Chat.

Документация разделена на **техническую** (для разработчиков и
администраторов) и **пользовательскую** (для работников, пользующихся
порталом).

## Общие документы

| Документ | Для кого | О чём |
|---|---|---|
| [technical.md](technical.md) | разработчики, администраторы | техническая документация: стек, архитектура, сборка, БД, доступ, тесты |
| [user_guide.md](user_guide.md) | все пользователи портала | руководство пользователя: вход, разделы, типовые задачи |

## Документация модулей

| Модуль | Документ |
|---|---|
| Авторизация (WebAuthCheck, сессии) | [web_auth.md](web_auth.md) |
| Журнал операций и ошибок (SQLite) | [oplog.md](oplog.md) |
| Маркировка (веб-просмотр вместо апплета) | [marker.md](marker.md) |
| Журналы ПСИ и угла + точность настройки | [psi_ugol_journals.md](psi_ugol_journals.md) |
| Статистика, спецификации, задания Rocket.Chat | [stats_specs_rocket.md](stats_specs_rocket.md) |
| Файловый архив установок | [file_archive.md](file_archive.md) |
| Синхронизация файлов установки | [sync_files.md](sync_files.md) |
| Синхронизация БД (mySql/MSSQL/1C) | [db_sync.md](db_sync.md), [db_sync_changes.md](db_sync_changes.md) |
| Почтовый сервер | [mail_server.md](mail_server.md) |
| Оповещения (Alert) | [alert_server.md](alert_server.md) |
| Серверы и директории синхронизации | [servers.md](servers.md) |
| Экраны состояния W2200 | [w2200_status_screens.md](w2200_status_screens.md) |

## Журналы изменений

- [changes_2026-12-31_review.md](changes_2026-12-31_review.md) — ревизия кода, логирование SQLite (ветка `review/sqlite-log-cleanup`, issue #24)
- [changes_2026-12-31_marker_web.md](changes_2026-12-31_marker_web.md) — маркировка в веб, апплет JavaMarker.jar удалён (ветка `feature/marker-web`, issue #25)
- [changes_2027-01-01_stats_rocket.md](changes_2027-01-01_stats_rocket.md) — статистика, спецификации, задания Rocket.Chat, PDF; удалены остальные апплеты (ветка `feature/specs-stats-rocket`, issue #26)
- [changes_2027-01-01_psi_ugol_journals.md](changes_2027-01-01_psi_ugol_journals.md) — журналы ПСИ и угла, точность настройки на главной (ветка `feature/psi-ugol-journals`, issue #28)

## Ревизия кода (2026-12)

Подробные отчёты по итогам проверки логики — в [review/](review/):
A_admin (служба и БД), B_syncfiles (синхронизация файлов), C_service
(сервлеты), D1_jsp_main (страницы портала).

## История работы с Git

Рабочая ветка проекта — `work`. Изменения оформляются отдельными ветками
и отмечаются issues репозитория:
`review/sqlite-log-cleanup` (#24) → `feature/marker-web` (#25) →
`feature/specs-stats-rocket` (#26) → `feature/psi-ugol-journals` (#28).
