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

1. Клиент JavaSync_New при запуске/остановке программы установки отправляет
   на сервер Main событие (сервлет `Programs`, команда `StateEvent`):
   `Event=Start|Stop`, `Message`, `DateTime`, `Serial`, `IP`, `ID`.
2. `InstallationStateLog.receive` записывает строку в `installation_state_log`
   (таблица создаётся автоматически при отсутствии) и асинхронно вызывает
   `AlertSender.sendPsiEvent(...)`.
3. `AlertSender` отправляет HTTP POST `/psi` JSON
   `{"level","source","text","type":"psi"}` на alert-сервер RoketBot; бот
   кладёт сообщение в **отдельный канал ПСИ** (`PSI_CHANNEL`, не общий
   `ALERT_CHANNEL`).
4. Уровень: `Stop` → `warning` (установка завершила работу — внимание),
   `Start` → `info`.

Отправка **асинхронная** (поток-демон `psi-alert-sender`): приём события
установки не ждёт сетевого запроса и не падает, если alert-сервер недоступен —
сбой доставки пишется только в консоль/журнал ошибок.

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

* **Строки `Type='Alert'` нет** → дублирование тихо отключено, события
  пишутся только в `installation_state_log`.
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

{"level":"info|warning","source":"ПСИ 1234","text":"Start: Программа 100 (172.16.20.5): ...","type":"psi"}
```

Ответ: `200 {"ok": true}`. Иначе событие считается не доставленным (запись
в консоль ошибок, повторной отправки нет — событие уже записано в журнал).

## 5. Юнит-тесты

`test/servlets/service/AlertSenderTest.java` (JUnit 4, без сети и БД):

* `testPsiEventInTestMode` — testMode подменяет отправку и фиксирует событие;
* `testSendTestAlertInTestMode` — тестовое сообщение: непустой host → true, фиксация `Test|IP|Port`;
* `testSendTestAlertExchange` — обмен для живого лога: ключи request/response заполнены, токен в обмен не пишется, null-обмен не ломает вызов;
* `testDisabledSenderIsSilent` — без настроек отправка тихо отключена;
* `testJsonEscaping` — экранирование JSON (`"`, `\`, `\n`, null).

См. также `test/servlets/service/Servlet/ServerCheckTest.java` — тесты
сервлета проверки серверов (JSON-экранирование, логика skip, nvl).


## 6. Тестовое сообщение со страницы «Проверка серверов»

Страница `servercheck.jsp` (см. `docs/servers.md`) при проверке alert-сервера
отправляет на него **тестовое сообщение**: `AlertSender.sendTestAlert(IP, Port, Login)` —
POST `/alert` (ОБЩИЙ канал `ALERT_CHANNEL`, не ПСИ), JSON
`{"level":"info","source":"Тест доступности сервера Main","text":"Проверка связи ...","type":"test"}`.

Отличия от событий ПСИ:

* адрес/порт/токен берутся напрямую из проверяемой строки ServerList
  (не из кэша AlertSender) — страница проверяет строку как есть;
* отправка синхронная: страница ждёт ответ бота (не дольше 6 с);
* сервер считается доступным, только если бот ответил `{"ok": true}` —
  открытого TCP-порта недостаточно.

Обмен «запрос/ответ» для ЖИВОГО ЛОГА страницы: перегрузка
`sendTestAlert(host, port, token, exchange)` при `exchange != null` кладёт
в HashMap ключи `request` (`POST http://IP:Port/alert` + тело JSON) и
`response` (`HTTP <код> <тело ответа>` либо текст исключения) — страницы
выводит их в живой лог проверки. При HTTP >= 400 тело ошибки читается с
`getErrorStream()` — в лог попадает причина сбоя бота (например
`{"error":"bad token"}`), а не пустая строка. Токен в обмен НЕ пишется.

## 7. Ограничения

* Один alert-сервер: используется первая активная строка `Type='Alert'`
  (нет перебора нескольких alert-серверов, в отличие от файлового архива).
* Повторной доставки нет: событие записывается в журнал один раз, при сбое
  доставки в чат сообщение теряется (свидетельство — запись в консоли).
* Token в `Login` хранится открытым текстом (как и SMTP-пароль почтового
  сервера в `mail_server.config`); канал между серверами — http (без TLS).
