# Модуль «Состояние установки W2200»: статусы камер и скриншоты

Ветка: `fix/w2200-last-screen-from-db` (от `fix/setup-table-oom-w2200-serial`)
Дата: 2026-12-28

Приём и хранение состояния установок (камеры: статус RUN/STOP, температуры
Set/Actual, тревоги OK/WARNING/ERROR) и аннотированных скриншотов их экранов.
Класс `servlets.service.W2200Status`, приём — сервлет
`servlets.service.Servlet.Ajax.UploadScreenShot`; просмотр —
`web/w2200.jsp` (модуль портала) + `web/w2200Data.jsp` (JSON-эндпоинт,
его же читает дашборд `psiInstallations.jsp`) + `web/w2200Shot.jsp`
(отдача PNG). Миграции: `sql/2026-12-21_w2200_status_screens.sql`,
`sql/2026-12-28_w2200_last_screen.sql`.

## Оба типа синхронизации пишут в одни таблицы

| Тип синхронизации | Как пишет |
|---|---|
| **Клиент JavaSync_New** (W2200 / KH7700 / TTS-100; цикл `ScreenShotSync`) | скрин и статусы камер присылаются на сервлет `UploadScreenShot` (HTTP POST, java-сериализованный HashMap) → `W2200Status.receive()` пишет в MySQL |
| **TCH2200** (установка ТЧХ2200, ветка `feat/w2200-status-screens-tables`) | пишет в MySQL **напрямую** (у этого клиента нет сервлета — прямое соединение с БД `coordinator`): `screen_sync.py` пишет в те же таблицы с теми же полями |

Ключ записей — `Program_ID`: ID из справочника `Program_Options_ID`
(заполняется при регистрации установки по IP+Type+Serial). Серийный номер
установки в таблице `w2200_last_screen` (колонка `Serial`), на страницах —
из справочника (`w2200Data.jsp readSerials`).

## Таблицы MySQL

### `w2200_status` — журнал состояний камер

По строке на камеру на каждую отправку клиента.

| Колонка | Назначение |
|---|---|
| `ID` | PK, автоинкремент |
| `Program_ID` | ID установки (справочник `Program_Options_ID`) |
| `IP` | IP клиента |
| `Camera` | № камеры (у W2200 1–2, у TCH2200 всегда 1) |
| `Status` | RUN / STOP (у TCH2200 также NO DATA — ПО станции не запущено) |
| `Set`, `Actual` | текст полей уставки/факта («-40.00») |
| `SetTemp`, `ActualTemp` | числовые температуры (DOUBLE) |
| `Alarm` | OK / WARNING / ERROR (температурные контроль клиента) |
| `DateTime` | время клиента; `ServerTime` — время сервера («ГГГГ-ММ-ДД ЧЧ:ММ:СС») |

### `w2200_screens` — журнал скриншотов (метаданные)

По строке на каждый полученный скриншот.

| Колонка | Назначение |
|---|---|
| `ID` | PK — по нему `w2200Shot.jsp?ID=…` отдаёт PNG |
| `Program_ID`, `IP` | установка и клиент |
| `FileName` | имя файла скриншота (`W2200_<серийный>_<дата>_<время>.png`, у TCH2200 — `TCH2200_…`) |
| `Size` | размер PNG, байт |
| `HasWarning`, `HasError` | «1»/«0» — были ли тревоги в цикле |
| `DateTime`, `ServerTime` | время клиента / сервера |

Картинки хранятся файлами на диске сервера: папка `W2200_screens` в КОРНЕ
веб-приложения (Tomcat отдаёт их по HTTP напрямую, без входа на портал —
`http://сервер:порт/W2200_screens/<имя>.png`, так последний скрин забирает
бот RoketBot); при недоступности корня (запакованный WAR) — прежняя цепочка
каталогов из `servers_options` (`W2200_SCREENS_DIRECTORY`, затем
`SYNC_FILES_DIRECTORY/W2200_screens`) — см. `W2200Status.screensDirectory()`.

### `w2200_last_screen` — НОВАЯ: последний текущий скрин в БД

Миграция `sql/2026-12-28_w2200_last_screen.sql`. **Один скрин на установку**
(`PRIMARY KEY Program_ID`), перезапись при каждом новом скрине
(`INSERT … ON DUPLICATE KEY UPDATE`) — в БД всегда последний текущий:

| Колонка | Назначение |
|---|---|
| `Program_ID` | PK — ID установки |
| `Serial` | серийный номер установки |
| `IP` | IP клиента |
| `FileName` | **название файла** скриншота |
| `Size` | размер PNG, байт |
| `ScreenShot` | **картинка**: аннотированный PNG, `MEDIUMBLOB` |
| `DateTime`, `ServerTime` | время клиента / сервера |

Пишут ОБА типа синхронизации:

* **JavaSync**: `W2200Status.storeScreen` после записи файла на диск и
  строки `w2200_screens` вызывает `storeLastScreen` — upsert с blob
  (PreparedStatement, `setBytes`);
* **TCH2200**: `screen_sync._send_shot` — тот же upsert напрямую в MySQL
  (у TCH2200 файлов на сервере нет — скрин доступен только из таблицы).

Зачем: прежде последний скрин W2200 хранился только файлом на диске
сервера — при утере файла (очистка каталога, переезд, запакованный WAR без
`getRealPath`) скрин пропадал; у TCH2200 файлов на сервере не было вовсе.
Теперь последний текущий скрин всегда есть в БД (история скринов —
по-прежнему `w2200_screens` + файлы на диске).

## Чтение скринов: из таблицы, а не с сервера

`web/w2200Shot.jsp` (отдача PNG по `ID` из `w2200_screens`):

1. читает запись `w2200_screens` (ID, **Program_ID**, FileName);
2. **ПЕРВЫМ делом берёт картинку из таблицы** —
   `W2200Status.findScreenBytes(Program_ID, FileName)`: SELECT
   `ScreenShot` из `w2200_last_screen` по установке и имени файла;
   найдено — отдаёт байты из БД (полный размер и миниатюра `thumb=1`
   декодируются из байтов, а не из файла);
3. строки нет (запрошен скрин из ИСТОРИИ, а не последний; таблица ещё не
   создана миграцией) — fallback: файл с диска, как раньше
   (`W2200Status.findScreenFile`, поиск по всем местам — и корень сервера,
   и прежние каталоги; старые скриншоты остаются доступны).

Так скрин доступен и когда файла на сервере нет (TCH2200, потеря файла),
а прежние скрины из истории продолжают отдаваться с диска.

## Протокол клиента (UploadScreenShot)

HTTP POST, тело — java-сериализованный HashMap
(`application/x-java-serialized-object`), ответ — HashMap
`{Status: True/False, Message}`:

* состояние (без ключа `ScreenShot`): `ID`, `IP`, `Serial`, `Type`,
  `DateTime`, `ScreenW`, `ScreenH`, `HasWarning`, `HasError`,
  `Chambers` = ArrayList<HashMap>{Camera, Status(RUN/STOP), Set, Actual,
  SetTemp, ActualTemp, Alarm(OK/WARNING/ERROR), DateTime} — по строке на
  камеру в `w2200_status`;
* скриншот (с ключом `ScreenShot`, byte[] PNG): `ID`, `IP`, `Serial`,
  `DateTime`, `FileName` — файл на диск, строка в `w2200_screens`,
  последний скрин в `w2200_last_screen`.

TCH2200 (Python) пишет в те же таблицы напрямую, формат DateTime —
«ГГГГ-ММ-ДД ЧЧ:ММ:СС» (сортируемый, читается парсером `w2200Data.jsp`).

## Дашборд и события

* `w2200Data.jsp`: последние записи каждой камеры (`w2200_status`, 600
  строк) + последние скриншоты (`w2200_screens`, 60 строк) + серийные
  номера из справочника; `w2200.jsp` перерисовывает карточки установок,
  галерею и журнал каждые 15 с; `psiInstallations.jsp` — блок W2200
  в дашборде установок.
* Смена статуса камеры (STOP→RUN / RUN→STOP) и аварийные сигналы
  (Alarm WARNING/ERROR) уходят в Rocket.Chat (канал ПСИ, alert-сервер
  RoketBot) — см. [alert_server.md](alert_server.md), раздел «Состояние
  камер W2200»: кэш последних статусов (`W2200Status.LAST_STATUS`)
  заполняется из `w2200_status` при первом запросе после старта сервера.
