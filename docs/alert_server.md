# Дублирование событий установок (ПСИ) в Rocket.Chat через alert-сервер RoketBot

Документация интеграции Main с alert-сервером RoketBot (ветка
`filearchive-remote-restore`). **Настройки сервера для отправки сообщений
от установок берутся из таблицы `ServerList`, тип сервера `Alert`** — по
аналогии с почтовым сервером (`Type='Mail'`, см. `docs/mail_server.md`).

## 1. Состав

| Компонент | Назначение |
| --- | --- |
| `servlets.service.AlertSender` | Отправка сообщений в Rocket.Chat через alert-сервер RoketBot (HTTP POST `/psi`) |
| `servlets.service.InstallationStateLog` | Журнал состояния установок `installation_state_log` + вызов `AlertSender.sendPsiEvent` после записи события |
| `servlets.programs.Servlet.Ajax.Programs` (команда `StateEvent`) | Приём события от клиентa JavaSync_New: `Event`, `Message`, `DateTime`, `Serial`, `IP`, `ID` |
| `sql/2026-12-23_alert_server_list.sql` | Строка alert-сервера в ServerList (`Type='Alert'`), идемпотентная |
| `sql/2026-12-22_installation_state_log.sql` | Таблица журнала `installation_state_log` (создаётся и автоматически при первом событии) |
| `alert_server.config` | Кэш настроек рядом с приложением (как `mail_server.config` у MailServerConfig) |
| `web/servercheck.jsp` + `servlets.service.Servlet.ServerCheck` | Страница «Проверка серверов»: TCP-порт alert-сервера + тестовое сообщение (см. раздел 7) |

Alert-сервер — [ShadoVolf/RoketBot](https://github.com/ShadoVolf/RoketBot)
(HTTP API, порт `ALERT_HTTP_PORT` = 8085 по умолчанию).

## 2. Цепочка события

**А. События StateEvent (Start/Stop):** клиент JavaSync_New при
запуске/остановке программы установки отправляет на сервер Main событие
(сервлет `Programs`, команда `StateEvent`): `Event=Start|Stop`, `Message`,
`DateTime`, `Serial`, `IP`, `ID`. `InstallationStateLog.receive` записывает
строку в `installation_state_log` (таблица создаётся автоматически при
отсутствии) и асинхронно вызывает `AlertSender.sendPsiEvent(...)`.
Уровень: `Stop` → `warning`, `Start` → `info`.

**Б. Сообщения установок (основной поток).** Рабочие сообщения клиентов —
запуск/остановка синхронизации, ошибки отправки файлов, температурные
предупреждения и аварии, `Run Finished` / `Run Stopped by Operator` —
клиент JavaSync_New шлёт НЕ через StateEvent, а через `Log_Servlet`
(`utyl.SendLOG`) и `ErrorLog_Servlet` (`utyl.SendError`); по этим же
записям идёт почта (ящики `app_*`). Теперь эти записи дублируются
и в Rocket.Chat: оба сервлета после записи журнала/почты вызывают
`AlertSender.sendLogMessage(echo)`:

- источник — `Установка <серийный> (ID <n>)`, серийный из `FROM`
  (клиент шлёт `Serial@домен`); сообщения самого сервера — `Сервер Main`;
- уровень — по категории записи (`MailBoxes.category`, той же, что
  сортирует почту): `LogType=ErrorLog` → `error`, текст с
  «предупрежд/warning/Внимание» → `warning`, остальное → `info`;
- английские статусы переводятся для оператора: `Run Finished` →
  «Установка завершила работу», `Run Stopped by Operator` → «Установка
  остановлена оператором», `Run Started` → «Установка запущена», …
  (полный список — `AlertSender.STATUS_RU`).

**В. Состояние камер W2200.** Цикл ScreenShotSync клиента каждые
`ScreenShotIntervalMin` минут присылает статусы камер (`Status` RUN/STOP,
`Alarm` OK/WARNING/ERROR, уставка/факт температуры) на сервлет
`UploadScreenShot` → `W2200Status`. При записи строки `w2200_status`
сервер сравнивает статус камеры с последней записью (кэш, при старте
заполняется из БД — иначе каждое первое состояние выглядело бы событием):

- смена STOP→RUN → «Установка запущена (камера N, было stop)», `info`;
- смена RUN→STOP → «Установка остановлена (камера N, было run)», `warning`;
- `Alarm=WARNING` → «Предупреждение температуры (камера N, уставка …,
  факт …)», `warning`; `Alarm=ERROR` → «Ошибка температуры …», `error`.

Все события одной отправки объединяются в одно сообщение
(`; ` между камерами), источник — `W2200 (серийный N)`.

**Доставка (общая):** `AlertSender` отправляет HTTP POST `/psi` JSON
`{"level","source","text","type":"psi"}` на alert-сервер RoketBot; бот
кладёт сообщение в **отдельный канал ПСИ** (`PSI_CHANNEL`, не общий
`ALERT_CHANNEL`).

Отправка **асинхронная** (поток-демон): приём события установки не ждёт
сетевого запроса и не падает, если alert-сервер недоступен — сбой доставки
пишется только в консоль/журнал ошибок.

**Видимость в консоли сервера (catalina.out).** По каждой отправке события
печатаются строки запроса и ответа (как на странице проверки серверов;
токен в лог НЕ пишется — он только в заголовке):

```
[AlertSender] >> POST http://172.16.20.50:8085/psi  {"level":"warning","source":"W2200 (серийный 76648)","text":"Установка остановлена (камера 1, было run)","type":"psi"}
[AlertSender] << HTTP 200 {"ok": true} (доставлено в Rocket.Chat)
```

При сбое: `[AlertSender] << HTTP <код> <тело ответа бота> - сообщение
НЕ доставлено в Rocket.Chat` либо `[AlertSender] << ОШИБКА СОЕДИНЕНИЯ:
<исключение> - ...`. Если alert-сервер не настроен (нет активной строки
`Type='Alert'`), событие не пропадает молча — в консоль пишется
`[AlertSender] alert-сервер не настроен ... - сообщение НЕ отправлено: <текст>`.
По этим строкам в catalina.out сразу видно, уходит ли вообще событие на
alert-сервер и каким ответом бот его принял.

## 3. Настройки: ServerList, Type='Alert'

`AlertSender` читает первую активную строку из `ServerList`
(`Type='Alert'`, `Online='1'`, `Active='1'`, сортировка по `ID ASC`).

| Колонка ServerList | Назначение |
| --- | --- |
| `IP` | Адрес машины RoketBot (alert-сервер) |
| `Port` | Порт alert-сервера (`ALERT_HTTP_PORT`, по умолчанию `8085`) |
| `Login` | Токен `X-Alert-Token` (заголовок авторизации alert-сервера; пусто = без токена) |
| `Domain` | Путь проксирования (не используется, пусто) |

Поведение при отсутствии настройки:

* **Строки `Type='Alert'` нет** → дублирование отключено; причина видна в
  консоли сервера (catalina.out): `[AlertSender] alert-сервер не настроен ... -
  сообщение НЕ отправлено: <текст>`; событие остаётся в журналах/почте.
* **Периодическая перепроверка** каждые 60 с: если строка появилась,
  отправка включается без перезапуска сервера.
* **БД недоступна** → настройки берутся из кэш-файла `alert_server.config`
  (записывается при первом успешном чтении БД).

SQL для добавления строки — `sql/2026-12-23_alert_server_list.sql`
(идемпотентный, значения IP/Port/Login замените на реальные для вашего стенда).

## 4. Протокол /psi

```http
POST /psi HTTP/1.1
Host: <IP>:<Port>
Content-Type: application/json; charset=utf-8
X-Alert-Token: <Login из ServerList>   (если не пуст)

{"level":"info|warning|error|critical","source":"Установка 1234 (ID 8)","text":"Установка запущена ...","type":"psi"}
```

Уровни (алиасы ru/en — `_LEVEL_ALIASES` в `alert_server.py`): `info`
(ℹ️ ИНФО), `warning` (⚠️ ВНИМАНИЕ), `error` (❌ ОШИБКА), `critical`
(🚨 АВАРИЯ). Ветка RoketBot до фикса 2026-12-23 не знала алиас `warning`
(только `warn`/`внимание`) — все предупреждения Main/P Mail Server
превращались в ℹ️ ИНФО; при обновлении бота нужен коммит с добавлением
`"warning": "warning"` и `"info": "info"`.

Ответ: `200 {"ok": true}`. Иначе событие считается не доставленным — в
консоль сервера пишется `[AlertSender] << HTTP <код> <ответ> - сообщение
НЕ доставлено в Rocket.Chat` (повторной отправки нет — событие уже
записано в журнал; см. раздел 2, «Видимость в консоли»).

## 5. Юнит-тесты

`test/servlets/service/AlertSenderTest.java` (JUnit 4, без сети и БД):

* `testPsiEventInTestMode` — testMode подменяет отправку и фиксирует событие;
* `testSendTestAlertInTestMode` — тестовое сообщение: непустой host → true, фиксация `Test|IP|Port`;
* `testSendTestAlertExchange` — обмен для живого лога: request/response + reason/channel заполнены, повтора на канал ПСИ в testMode нет (`request2` отсутствует), токен в обмен не пишется, null-обмен не ломает вызов;
* `testNonAsciiTokenBlocked` — кириллический токен: запрос НЕ отправляется вовсе, причина «не-ASCII» + подсказка; без обмена не падает;
* `testJsonField` — разбор коротких ответов бота (`ok`/`error`, экранированные кавычки, отсутствующее поле, null);
* `testIsAscii` — ASCII-проверка токена (HTTP-заголовок);
* `testDisabledSenderIsSilent` — без настроек отправка тихо отключена;
* `testJsonEscaping` — экранирование JSON (`"`, `\`, `\n`, null).

См. также `test/servlets/service/Servlet/ServerCheckTest.java` — тесты
сервлета проверки серверов (JSON-экранирование, логика skip, nvl).


## 6. Тестовое сообщение со страницы «Проверка серверов»

Страница `servercheck.jsp` (см. `docs/servers.md`) при проверке alert-сервера
проходит цепочку шагов, повторяющую диагностику РАБОЧИХ отправок
P Mail Server (`mail_server/alerts.py`, см. также docs/ALERTS.md того
проекта — «Диагностика ошибок проверки»):

1. TCP-порт `IP:Port` (пустой Port → `8085` — `ALERT_HTTP_PORT` RoketBot);
2. **GET `/health`** — живость HTTP-сервера бота, БЕЗ токена. Ключевое
   наблюдение P Mail Server: `GET /alert` и `GET /health` не проверяют
   авторизацию, а `POST /alert` проверяет `X-Alert-Token` — поэтому
   «в браузере сервер виден», а POST падает; любой HTTP-ответ = бот жив;
3. **POST `/alert`** — тестовое сообщение в общий канал `ALERT_CHANNEL`:
   `AlertSender.sendTestAlert(IP, Port, Login)` — адрес/порт/токен напрямую
   из проверяемой строки ServerList (не из кэша), отправка синхронная;
4. если бот не смог доставить в общий канал (HTTP 5xx: `ALERT_CHANNEL не
   задан (.env)`, Rocket.Chat отклонил `#alerts`) — **повтор POST `/psi`**
   на канал ПСИ (`PSI_CHANNEL`): на стенде рабочие отправки идут в ДРУГОЙ
   канал, поэтому доставка любым каналом считается успехом; сервер
   помечается доступным, в `details` указано, каким каналом доставлено.

Диагностика (как в консоли P Mail Server — «настоящая причина вместо
обобщённого недоступен»):

* тело ответа бота разбирается ДО вынесения вердикта: причина
  `{"ok": false, "error": ...}` (401 `неверный X-Alert-Token`, 502
  `ALERT_CHANNEL не задан (.env)`, 502 `chat.postMessage: ...`) попадает
  в `details` строки таблицы + подсказка оператору (что и где сверить);
* не-ASCII токен (кириллица в `Login`) не отправляется вовсе: такой токен
  нельзя передать в HTTP-заголовке `X-Alert-Token` (Java отправит его
  искажённым, httpx в P Mail Server падает с UnicodeEncodeError) — страница
  сразу показывает причину и подсказку, а бот не отвечает 401 «без
  объяснений»;
* чтение ответа — 20 с (бот сам отправляет в Rocket.Chat с таймаутом 15 с:
  медленный чат не должен выглядеть как «сервер не отвечает»);
* при HTTP >= 400 тело ошибки читается с `getErrorStream()`.

Обмен «запрос/ответ» для ЖИВОГО ЛОГА страницы: перегрузка
`sendTestAlert(host, port, token, exchange)` при `exchange != null` кладёт
в HashMap ключи `request`/`response` (первая попытка POST `/alert`),
`request2`/`response2` (повтор POST `/psi`, если выполнялся), `reason`
(причина на русском), `hint` (подсказка оператору), `channel`
(`alert`|`psi` — каким каналом доставлено). Токен в обмен НЕ пишется.

## 7. Ограничения

* Один alert-сервер: используется первая активная строка `Type='Alert'`
  (нет перебора нескольких alert-серверов, в отличие от файлового архива).
* Повторной доставки нет: событие записывается в журнал один раз, при сбое
  доставки в чат сообщение теряется (свидетельство — запись в консоли).
* Token в `Login` хранится открытым текстом (как и SMTP-пароль почтового
  сервера в `mail_server.config`); канал между серверами — http (без TLS).
