# Техническая документация. Проект Main — портал НПК-2

Документ для разработчиков и администраторов. Пользовательское описание
портала — в [user_guide.md](user_guide.md). Индекс всей документации —
в [README.md](README.md).

## 1. Назначение системы

Main — информационный портал производственного участка НПК-2 (АО «Морион»,
Санкт-Петербург). Объединяет:

- журналы измерений ПСИ (пси-установки, Stat_Numbers) и поиск данных по
  резонаторам;
- маркировку изделий (журнал, скрипты, картинки МиниМаркер-М10);
- номенклатуру резонаторов, ТУ, спецификации;
- файловый архив (ZIP-архивы измерений с установок) и файлы установки;
- синхронизацию баз данных установок с центральной MySQL (mySql ↔ MSSQL ↔ 1C);
- монитор установок и экраны состояния W2200 (скриншоты);
- статистику по изделиям с рассылкой ботом в Rocket.Chat и PDF-отчётами;
- журнал операций и ошибок портала (локальная SQLite).

Клиенты портала — браузеры работников; измерительные установки
взаимодействуют со своими сервисами (JavaSync, MeasureJ2, DashBoard_New).

## 2. Технологический стек

| Слой | Технология |
|---|---|
| Язык | **Java 7** (source/target 1.7; Java 8 API запрещены — ни лямбд, ни streams, ни java.time; try-with-resources можно) |
| Web | Servlet 3.0 (javax), JSP со скриптлетами, Ajax (jQuery в страницах) |
| Сборка | NetBeans 8.2 + Ant (nbproject/project.xml, build-impl.xml) |
| Контейнер | Tomcat 8.0.27 ( боевая платформа — Windows) |
| БД | MySQL/MariaDB — центральная; MSSQL и 1C — источник синхронизации; SQLite (JDBC 3.32.3.2) — локальный журнал |
| Кодировка | UTF-8 везде (JSP `pageEncoding="UTF-8"`, БД utf8) |
| Тесты | JUnit 4.13.2 + TestNG 6.14.3 (запуск JDK 7) |

Сторонние jar: только `web/WEB-INF/lib/sqlite-jdbc-3.32.3.2.jar`
(журнал oplog) и системные jar Tomcat. Всё остальное — код проекта:
генерация PDF со встроенными шрифтами, DBF-запись, JSON — вручную,
без внешних библиотек.

## 3. Структура репозитория

```
Main/
├── src/java/         Java-код (см. пакеты ниже)
├── web/              JSP-страницы, CSS, fonts/ (DejaVu для PDF), WEB-INF/
├── web/WEB-INF/      web.xml (сервлеты, слушатели), lib/ (sqlite-jdbc)
├── test/             тесты JUnit/TestNG (запускаются без БД и с БД*)
├── sql/              SQL-миграции по датам (2026-12-xx_*.sql …)
├── docs/             документация (этот каталог)
├── nbproject/        конфигурация NetBeans/Ant
├── build/            ant build (build/web — разворачиваемое дерево)
└── dist/Main.war     артефакт сборки (после Clean and Build)
```

## 4. Сборка и развертывание

1. Открыть проект в NetBeans 8.2 (JDK 7) → **Clean and Build** →
   `dist/Main.war`.
2. Tomcat 8.0.27: скопировать WAR в `webapps` (контекст `/Main`) либо
   deploy через менеджер. Требуется JDK 7 на сервере.
3. Применить к MySQL необходимые миграции из `sql/` (по датам, если ещё
   не применены; скрипты идемпотентные — повторный запуск безопасен).
4. Проверить строку `ServerList` (Type='Aplication') для данного хоста —
   от неё зависят директории синхронизации (docs/servers.md).
5. Сборка/запуск из консоли в песочнице: скрипты `scripts/build_check.sh`
   и `scripts/run_tests.sh` (JDK 7, Ant, Jasper JSPC) — вне репозитория.

Требования к контейнеру: выделяемой памяти достаточно -Xmx1g для тестов;
пул соединений не используется — соединения открываются на запрос
(`Admin.DB.Connect.Connect.getConnection("mySql")`) и закрываются.

## 5. Архитектура

### 5.1 Общий поток

JSP-страница (представление) → Ajax к сервлету или JSP-данным
(`*Data.jsp`) → `Admin.DB.Connect` (MySQL) → JSON/HTML-фрагмент →
обновление страницы. Сессия хранит `loginuser` (Login.User): имя,
допуск (AccessLevel), postId. Часть старых страниц использует `Dispatcher`
(сервлет-роутер с `forward`).

### 5.2 Пакеты src/java

| Пакет | Назначение |
|---|---|
| `Login`, `servlets.Login` | пользователь, вход/регистрация/eKey, WebAuthCheck (docs/web_auth.md) |
| `Admin.DB` | соединения с БД (mySql), чтение/запись таблиц |
| `Admin.DB.Sync` | синхронизация mySql ↔ MSSQL/1C (docs/db_sync.md) |
| `Admin.Servers`, `servlets.service` | ServerList, серверы, admin-страницы (docs/servers.md) |
| `Admin.Send`, `servlets.service.Mail` | почта и оповещения (docs/mail_server.md, alert_server.md) |
| `servlets.oplog` | журнал операций/ошибок в SQLite (docs/oplog.md) |
| `servlets.SyncFiles` | файлы установки и синхронизация файлов (docs/sync_files.md) |
| `servlets.marker`, `marker` | маркировка: журнал, скрипты, картинки (docs/marker.md) |
| `servlets.psijournal`, `servlets.Ugol`, `servlets.Statistic` | журналы ПСИ и угла (psi.jsp/psiData.jsp, docs/psi_ugol_journals.md), точность настройки на главной, статистика |
| `servlets.measure`, `Measure`, `MSK` | измерения, МСК, VNA |
| `servlets.nomenklatura`, `RQ`, `Spektr` | номенклатура, РК, спектры |
| `servlets.programs`, `servlets.po` | программы установок, ПО |
| `servlets.search` | поиск данных на резонаторы |
| `servlets.stats` | статистика, спецификации, Rocket.Chat, PDF (docs/stats_specs_rocket.md) |
| `servlets.archive` | файловый архив (docs/file_archive.md) |
| `Utils`, `Data`, `Delivery` | утилиты (DBF, парсеры), доставка РК |

Полный список сервлетов и маппингов — `web/WEB-INF/web.xml`
(около 150 сервлетов, маппинги вида `/GetSpc`, `/Ajax/...`).

### 5.3 Страницы (web/*.jsp)

Основные страницы перечислены в [user_guide.md](user_guide.md) (таблица
разделов). Технически: «толстые» JSP со скриптлетами + парные
`*Data.jsp`/`Ajax`-сервлеты для данных. Старые страницы (psiOld.jsp и др.)
оставлены для истории/совместимости.

### 5.4 Слушатели (web.xml)

- `servlets.oplog.OpLog` — инициализация SQLite-журнала (ветка
  review/sqlite-log-cleanup);
- `servlets.stats.StatsTasks$Listener` — планировщик заданий Rocket.Chat
  и пересчёт снимков статистики (03:00).

## 6. База данных

Центральная MySQL. Ключевые таблицы:

| Таблица | Назначение |
|---|---|
| `ServerList` | реестр серверов: Type = Aplication / mySql / Mail / FTP / Report / Alert / RocketChat; IP, Port, Login, Password, Domain, Online, Active |
| `servers_options` | рабочие директории синхронизации по Server_ID |
| `пользователи` | логины, пароли (хэш), Допуск, AccessLevel, SaundersID, MarkerID, Rocket_Chat (новая) |
| `psidata` | измерения ПСИ: N, Date, DateMarker, Status2, … |
| `Stat_Numbers_<ID>` | номера/колонки измерений конкретной установки (псевдо-динамические таблицы) |
| `psi_codificator` | соответствие колонок/кодов параметров |
| `psi_journal` | журнал ПСИ (годные/брак, типы брака) |
| `marker` | журнал маркировки (марки, изделия, статусы) |
| `specification` | спецификации изделий (NameR — тип, Nominal, Ft/Fmx/Fmn/M — нормы, Tnastr) |
| `item_stats`, `stats_tasks`, `stats_task_runs` | снимки статистики, задания Rocket.Chat и их запуски |
| `w2200_last_screen` | последний скриншот экрана W2200 (оба типа синхронизации) |

Миграции — в `sql/`, имя вида `<дата>_<тема>.sql`, каждая идемпотентна.
Новые таблицы/колонки добавлять только через новый файл миграции.

SQLite (журнал oplog): файл на сервере (см. docs/oplog.md), доступен на
странице logs.jsp; таблицы operations/errors с уровнями и источниками.

## 7. Доступ и безопасность

- уровни допуска (Login.User.AccessLevel): **≤ 1** — администратор,
  **≤ 5** — редактор, **≤ 10** — просмотр (все вошедшие);
- сессия: атрибут `loginuser`; страницы проверяют уровень и имена
  (см. web_auth.md);
- пароли в `пользователи` — по старой схеме проекта (MDQ-хэш, legacy);
  смена/регистрация — registration.jsp, админ;
- `WebAuthCheck` — внешний вход для web-клиента JavaSync;
- SQL-инъекции закрыты PreparedStatement (Db.java модуля stats,
  фильтры журналов); идентификаторы таблиц/колонок — по белым спискам
  (`Db.ident()`).

## 8. Логирование

- журнал операций и ошибок портала — SQLite (servlets.oplog), страница
  «Журнал операций» (logs.jsp), детали в docs/oplog.md;
- SMTP-оповещения сервера — alert_server.md;
- традиционный stdout Tomcat — только аварийные сообщения.

## 9. Тесты

- JUnit 4 / TestNG 6, JDK 7; 26 JUnit-классов и 13 TestNG-классов;
- запуск в песочнице: `scripts/run_tests.sh <repo> <out>` — компилирует
  src и test, прогоняет JUnitCore/TestNG;
- «без БД» тесты (должны быть зелёными всегда): oplog, marker-web, stats
  (11 тестов), DBF/MDT-запись, конвертеры;
- «с БД» тесты (ServersTest, TestNG-прототипы NetBeans, MailTest) красные
  в песочнице по определению: ожидают MySQL/IP предприятия — это норма,
  а не регрессия;
- при изменениях запускать `scripts/build_check.sh` (компиляция Java 7)
  и `scripts/jspc_check.sh` (прекомпиляция JSP Jasper) — 0 ошибок.

## 10. Стиль кода

- Java 7, кириллические комментарии, UTF-8; класс = один файл;
- БД — PreparedStatement с параметрами, закрытие в finally;
- новые JSP: единый preamble (auth-блок из marker.jsp), данные — через
  `*Data.jsp` с JSON (StatsJson: экранирование `</script>`!);
- при добавлении модуля: миграция в sql/, тесты без БД, документ в docs/,
  changes_<дата>.md, issue в GitHub; токены/пароли в код не класть.

## 11. Ветки и поставка

- `work` — рабочая ветка проекта (базовая);
- `review/sqlite-log-cleanup` — ревизия + журнал SQLite (issue #24);
- `feature/marker-web` — маркировка в веб (issue #25);
- `feature/specs-stats-rocket` — статистика/спецификации/Rocket.Chat/PDF,
  удаление всех апплетов (issue #26).

Влить в `work` после проверки на стенде предприятия. Каждая ветка
описана в docs/changes_*.md с шагами развертывания.

## 12. Известные ограничения

- Java 7: при портировании кода из новых проектов (MeasureJ2, DashBoard_New,
  RoketBot — Python/новый Java) API адаптируется вручную;
- rocket.chat REST-клиент реализован по RoketBot/rc_client.py, требует
  RC 6.10+ (rooms.media/mediaConfirm), на живом сервере не проверялся;
- запросы статистики/спецификаций сверены с существующим кодом statistik,
  но на боевой БД не проверялись (нет доступа);
- NetBeans-прототипы тестов (ServersTest и TestNG) остаются красными
  вне предприятия — переделаны не были (не входят в scope изменений).
