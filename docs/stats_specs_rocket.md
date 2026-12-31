# Модуль статистики изделий, спецификаций и заданий Rocket.Chat

Появился в ветке `feature/specs-stats-rocket` (сборка от 01.01.2027). Портал
отказывается от апплетов: просмотр спецификаций, сбор данных и статистика по
изделиям теперь работают в обычных JSP-страницах, а рассылка статистики
выполняется ботом в Rocket.Chat — по кнопке или по расписанию.

## Из чего состоит модуль

| Часть | Файлы | Назначение |
|---|---|---|
| Спецификации | `web/specs.jsp`, `SpecWeb.java` | каскад «тип → изделие», просмотр/редактирование спецификаций, нормы |
| Сбор данных | `web/sbor.jsp`, `StatsWeb.java` | выбор изделия и партии, таблица измерений (динамические колонки) |
| Статистика | `web/stats.jsp`, `StatsCalc.java`, `SpecNorms.java` | расчёт (n/min/max/ср/медиана/СКО/вне норм), графики SVG, PDF |
| Задания Rocket.Chat | `StatsTasks.java`, `RocketChat.java`, `StatsMessage.java` | задания «изделие+параметр+период → сообщение ботом пользователю», расписание |
| PDF-отчёт | `StatsReportPdf.java` | отчёт по изделию: таблица, гистограмма, график значений |
| Точка входа данных | `web/statsData.jsp` | единый JSON/PDF-эндпоинт всех страниц модуля |
| Планировщик | `StatsTasks$Listener` (`web.xml`) | фоновый поток: запуск заданий по расписанию, пересчёт снимков |

Пакет `servlets.stats` (7 классов), Java 7, без сторонних библиотек.

## Страницы и права

- `specs.jsp` — спецификации: просмотр всем вошедшим (уровень ≤ 10),
  редактирование и удаление — уровень ≤ 5;
- `sbor.jsp` — сбор: просмотр всем вошедшим;
- `stats.jsp` — статистика: просмотр всем, задания и запуски — ≤ 5.

Вход в меню всех страниц портала (index, marker, monitor, servercheck,
filearchive, setupFiles, logs).

## База данных (миграция `sql/2026-12-31_stats_specs_rocket.sql`)

- `пользователи.Rocket_Chat` — логин пользователя в Rocket.Chat (новая
  колонка; если пуст, страница задания предложит ввести и сохранить его);
- `item_stats` — снимки статистики по изделиям (уникальность Item+Param+Period),
  заполняются при каждом запуске задания и ночным пересчётом;
- `stats_tasks` — задания: изделие, параметр, период, получатель (UserID,
  UserName, RocketUser), расписание (`manual`/`hourly`/`daily`/`weekly`/
  `monthly`, RunAt, WeekDay, DayOfMonth), флаг PDF, состояние (LastRun,
  NextRun, LastStatus, LastResult);
- `stats_task_runs` — журнал запусков;
- `ServerList`, `Type='RocketChat'` — бот: IP/Port/Login/Password
  (порт 443 → `https`), заведённый скриптом. Кэш настроек — 60 с.

Скрипт идемпотентный: повторный запуск ничего не портит.

## Спецификации (SpecWeb, порт DashBoard_New/specs.py)

- каскад: `types` — типы из `specification.NameR`, `list` — изделия типа;
- `norms` — нормы изделия: `accuracy_25` при `Tnastr=25` из `Fmin..Fmax`,
  `fmax` из `Fmaxmin..Fmaxmax` (при `Fmx=0` — из `Fmax_int_Min..Max`),
  `fmin`, `mono` (флаги Ft/Fmx/Fmn/M);
- номинал из `Nominal` («10М» → 10000 кГц, «360К» → 360 кГц, «32.768К»);
- `save`/`delete` — только существующие колонки таблицы `specification`
  (список берётся из information_schema), UPDATE или INSERT.

## Сбор и статистика (StatsWeb)

Партии и измерения берутся как в старом `statistik`: `psidata` +
`Stat_Numbers_<ID>` по `Status2='Good'`, колонки кодируются через
`psi_codificator`. Периоды — день/неделя/месяц/всё по `Date` (или `Year`,
когда дата не заполнена). По каждой партии — `DateMarker`, количество и
массив значений выбранного параметра; статистика по всем значениям.

## Задания и Rocket.Chat

- задание = изделие + параметр + период + получатель + расписание + флаг PDF;
- отправка: `RocketChat` логинится ботом (`/api/v1/login`), создаёт личный
  чат (`users.info` + `im.create`) и шлёт текст (`chat.postMessage`); при
  флаге PDF дополнительно файл (`rooms.media` + `rooms.mediaConfirm`, как в
  RoketBot/rc_client.py). Таймауты: 8 с соединение / 30 с чтение;
- расписание: поток-планировщик «stats-scheduler» (демон, 30 с тик) —
  NextRun из RunAt/WeekDay/DayOfMonth (часы/дни/недели/месяцы), ручные
  задания — по кнопке; каждый запуск пишется в `stats_task_runs`;
- снимки: ежедневно в 03:00 `item_stats` пересчитывается по всем изделиям
  `marker.Name` (день/неделя/месяц) — «автоматизация сбора статистики»;
- сообщение: `StatsMessage.format` — изделие, период, годные/брак, партии,
  параметры со статистикой и нормами.

## PDF-отчёт (StatsReportPdf)

PDF 1.4 без библиотек: шрифты DejaVu (обычный + жирный) полностью
встраиваются (Type0/Identity-H, CIDFontType2, FontFile2, W-массив),
таблица статистики, гистограмма (20 корзин), график значений с пунктиром
среднего. ToUnicode-карта добавлена, поэтому текст выделяется и копируется
(проверено pdftotext; структура — qpdf --check). Скачивается кнопкой на
странице статистики (`statsData.jsp?action=pdf&item=...&period=...`).

## Тесты

`test/servlets/stats/StatsModuleTest.java` — 11 тестов JUnit 4 (Java 7,
без БД): разбор номиналов и норм, расчёты (медиана, СКО, вне норм),
гистограммы, расписание, формат сообщения, структура PDF (xref, startxref,
смещения объектов). Запуск — `scripts/run_tests.sh` (все тесты проекта).

## Удаление апплетов

Вместе с модулем удалены оставшиеся апплеты: `JavaMeasureApplet.jar`,
`JavaNomenklatura.jar`, `JavaOld.jar`, `JavaSearch.jar`,
`JavaSpecification.jar` (и `<applet>`-теги из psi.jsp, psiOld.jsp,
search.jsp, nomenklatura.jsp со ссылками на новые страницы), ссылки убраны
из nbproject. Просмотр маркировки остаётся из ветки `feature/marker-web`
(marker.jsp), спецификации/сбор/статистика — из этого модуля.

## Что проверить на стенде

1. применить `sql/2026-12-31_stats_specs_rocket.sql`;
2. заполнить `ServerList` (Type='RocketChat') логином/паролем бота;
3. собрать проект (Clean and Build в NetBeans) и задеплоить;
4. страницы specs/sbor/stats проверить на реальной БД (структуры таблиц
   взяты из существующего кода statistik/specification и в бою не
   проверялись).
