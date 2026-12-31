# Изменения 01.01.2027 — статистика, спецификации, задания Rocket.Chat (ветка feature/specs-stats-rocket)

Продолжение веток `review/sqlite-log-cleanup` (журнал SQLite) и
`feature/marker-web` (веб-маркировка). Третий шаг отказа от апплетов и
автоматизации статистики.

## Удалено

- апплеты и сборки: `build/web/JavaMeasureApplet.jar`,
  `JavaNomenklatura.jar`, `JavaOld.jar`, `JavaSearch.jar`,
  `JavaSpecification.jar`;
- `<applet>`-теги из `psi.jsp`, `psiOld.jsp`, `search.jsp`,
  `nomenklatura.jsp` (вместо них — блок-заглушка со ссылками на новые
  страницы);
- ссылки на апплеты из `nbproject/project.properties`, `project.xml`,
  `build-impl.xml` (файлы после правки валидны, сборка Ant проходит).

## Добавлено

- пакет `src/java/servlets/stats/` (7 классов): `SpecWeb`, `StatsWeb`,
  `StatsCalc`, `SpecNorms`, `StatsJson`, `RocketChat`, `StatsMessage`,
  `StatsTasks`, `StatsReportPdf`, `Db`;
- страницы `web/specs.jsp` (спецификации: каскад, редактирование, нормы),
  `web/sbor.jsp` (сбор: изделия → партии → измерения), `web/stats.jsp`
  (статистика, задания Rocket.Chat, снимки), `web/statsData.jsp`
  (единый JSON/PDF-эндпоинт; PDF — кнопка «Скачать PDF»);
- планировщик `servlets.stats.StatsTasks$Listener` в `web.xml`: запуск
  заданий по расписанию, ежедневный пересчёт снимков `item_stats` (03:00);
- шрифты `web/fonts/DejaVuSans*.ttf` для PDF-отчёта;
- миграция `sql/2026-12-31_stats_specs_rocket.sql`: колонка
  `пользователи.Rocket_Chat`, таблицы `item_stats`, `stats_tasks`,
  `stats_task_runs`, строка `ServerList` (Type='RocketChat');
- тесты `test/servlets/stats/StatsModuleTest.java` — 11 тестов JUnit;
- документация `docs/stats_specs_rocket.md`.

## Изменено

- меню всех основных страниц портала (index, marker, monitor, servercheck,
  filearchive, setupFiles, logs) — добавлены пункты «Спецификации», «Сбор»,
  «Статистика»;
- `web.xml` — слушатель планировщика.

## Как устроено (коротко)

- статистика считается по `psidata` + `Stat_Numbers_<ID>` (как statistik),
  нормы — из `specification` (как DashBoard_New/specs.py);
- сообщение статистики шлёт бот Rocket.Chat (REST, как RoketBot/rc_client.py)
  в личный чат пользователю; PDF прикладывается файлом;
- логин получателя Rocket.Chat хранится в `пользователи.Rocket_Chat`; если
  пуст — при создании задания страница спрашивает его и сохраняет;
- PDF-отчёт: таблица, гистограмма, график, встроенные кириллические шрифты,
  ToUnicode (текст копируется), структура проверена qpdf.

## Развертывание

1. `sql/2026-12-31_stats_specs_rocket.sql` на боевой MySQL;
2. `ServerList` (Type='RocketChat') — логин/пароль бота, IP, порт 443;
3. Clean and Build + деплой (dist/Main.war в репозитории не пересобран).

## Ограничения

- структуры таблиц и запросы взяты из существующего кода (statistik,
  specification, psi_journal) — на боевой базе не проверялись;
- клиент Rocket.Chat реализован по rc_client.py (RoketBot) — на живом
  сервере не проверялся; `rooms.media/mediaConfirm` требует RC 6.10+;
- полный прогон тестов: 26 JUnit-классов, из них красный только
  `servlets.service.ServersTest` — генерированные NetBeans «prototype»-тесты
  плюс привязка к IP машины (существовали и до изменений); TestNG-классы
  требуют БД, в песочнице её нет.
