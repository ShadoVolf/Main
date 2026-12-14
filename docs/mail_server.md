# Отправка почты сервером Main через P Mail Server

Документация интеграции и SMTP-авторизации (ветка `mail_server_integration`).

## 1. Состав

| Компонент | Назначение |
| --- | --- |
| `servlets.service.Mail` | Отправка писем (текст и с вложением) через P Mail Server |
| `servlets.service.MailServerConfig` | Настройки почтового сервера: БД (ServerList) → config-файл → резерв в `NPK2ServerConstants` |
| `servlets.service.MailBoxes` | Маршрутизация писем по ящикам: `main_log/main_warning/main_error` (от сервера), `app_log/app_warning/app_error` (от приложений) |
| `servlets.service.LogError`, `Loging` | Запись ошибок в БД и отправка писем об ошибках |
| `sql/2026-12-12_mail_server_integration.sql` | Ящики и строка почтового сервера в ServerList |
| `sql/2026-12-14_mail_server_fix_auth.sql` | Исправление ошибки SMTP-авторизации (выравнивание пароля ServerList с ящиком `main`) |

Почтовый сервер - [ShadoVolf/P_Mail_Server_console](https://github.com/ShadoVolf/P_Mail_Server_console) (SMTP 8010, POP3 8110 по умолчанию), клиент-эталон - [ShadoVolf/P_mail_client](https://github.com/ShadoVolf/P_mail_client) (`p_mail_client/net/smtp_client.py`).

## 2. SMTP-авторизация (как в клиенте P_mail_client)

Клиент `P_mail_client` выполняет:

1. `EHLO`;
2. `AUTH PLAIN` с initial-response: base64(`\0login\0password`);
3. если сервер отклонил механизм - `AUTH LOGIN` (последовательно base64-логин, затем base64-пароль);
4. после `235` - `MAIL FROM`/`RCPT TO`/`DATA`.

`Mail.java` делает то же самое: `sendWithAuth()` выполняет попытку `AUTH PLAIN`
(`mail.smtp.auth.mechanisms="PLAIN LOGIN"`; JavaMail разделяет список
**пробелами**, не запятыми), а при `AuthenticationFailedException` (535 bad
credentials, 504 unsupported mechanism, ...) выполняет вторую попытку с
`mail.smtp.auth.mechanisms="LOGIN"`. Явный fallback нужен потому, что JavaMail
1.6 **сам не переключается** на следующий механизм после отказа первого.

Условия AUTH (как в `smtp_client.send_message`):

- логин задан (ServerList `Type='Mail'`, колонка `Login`) - AUTH выполняется;
- пароль может быть пустым (открытый ящик почтового сервера);
- логин не задан - AUTH не выполняется, сервер с `smtp_auth_required=true`
  ответит `530 5.7.0 Authentication required`.

Сервер принимает авторизацию, если ящик существует и
`mailbox.password == ""` **или** пароль совпадает с паролем ящика
(`mail_server/smtp_server.py`). Отправитель письма (`From`) может отличаться
от логина AUTH (например `serial@morion.npk2` от установок) - сервер
проверяет только получателя (`RCPT TO`).

## 3. Причина ошибки авторизации со стороны Main и её устранение

Симптом в журнале почтового сервера: `AUTH failed: login=main mech=PLAIN`,
клиенту возвращается `535 5.7.8 Authentication credentials invalid`; в
ServerList при этом строка (ID=36) содержит `Login='main', Password='9910'`,
а ящик `main` на почтовом сервере имеет другой пароль (`Qwerty10`, см.
`sql/2026-12-12_mail_server_integration.sql`).

До исправления `Mail.java` молча возвращал `false` (`catch (MessagingException)
{ t = false; }`) - в логах Tomcat ничего не было.

Устранение:

1. выполнить `sql/2026-12-14_mail_server_fix_auth.sql` на БД координатора
   (ServerList): пароль строки `Type='Mail'` = пароль ящика `main`;
   скрипт идемпотентный; если на стенде пароль ящика другой - заменить
   значение в скрипте (вариант правки ящика на почтовом сервере -
   в комментарии внутри скрипта);
2. перезапустить Tomcat (или подождать `MailServerConfig.RETRY_INTERVAL_MS`,
   см. ниже) - настройки перечитаются из БД.

Кэш настроек `mail_server.config` (каталог приложения) обновляется
автоматически после успешного чтения БД; при недоступной БД `MailServerConfig`
повторяет попытку раз в 60 секунд.

## 4. Диагностика

- `Mail.getLastError()` - текст последней ошибки отправки (ответ SMTP-сервера
  без пароля; `""` - ошибок не было);
- журнал приложений Tomcat: `SEVERE servlets.service.Mail fail` с полным
  SMTP-ответом и стеком;
- `ErrorLog` в БД (запись без почтового уведомления, чтобы не зациклиться);
- журнал почтового сервера: `AUTH ok/failed: login=... mech=...`,
  `MAIL FROM`, `RCPT TO`, `message accepted`.

Типовые коды:

| Код | Причина | Что делать |
| --- | --- | --- |
| `530 5.7.0 Authentication required` | AUTH не выполнялся (Login пуст в ServerList) | заполнить Login в ServerList `Type='Mail'` |
| `535 5.7.8 Authentication credentials invalid` | пароль ServerList ≠ пароль ящика на почтовом сервере | `sql/2026-12-14_mail_server_fix_auth.sql` |
| `550 5.1.1 No such user` | получателя нет среди ящиков почтового сервера | создать ящик (см. SQL интеграции), проверить `MailBoxes.getAddress` |
| `504 5.5.4 Unrecognized authentication type` | сервер не поддерживает AUTH PLAIN | исправление делает fallback на AUTH LOGIN автоматически |

## 5. Тесты

- `MailTest.testBuildSmtpProperties` / `...DefaultPort` - офлайн-проверка
  SMTP-свойств (порядок механизмов `PLAIN LOGIN`, порт по умолчанию 8010,
  таймауты, кодировка) - выполняются без сети;
- `MailTest.testSendText` - интеграционный: письмо в ящик `main_log`
  через `MailServerConfig`; при отказе печатает `Mail.getLastError()`.

Проверка сквозного сценария (выполнено при интеграции): mock-сервер с
логикой AUTH P Mail Server - AUTH PLAIN `main`/пароль ящика → `235` → письмо
принято; при отказе PLAIN (504) - fallback на AUTH LOGIN → `235`; при
несовпадении пароля - `535` в `Mail.getLastError()`, отправка `false`.

## 6. Маршрутизация писем

- от самого сервера Main (обработка, синхронизация) - `main_log`,
  `main_warning`, `main_error`;
- от приложений-клиентов (сервлеты `Log_Servlet`/`ErrorLog_Servlet`,
  письма установок) - `app_log`, `app_warning`, `app_error`;
- категория: `ErrorLog` → error, текст с "предупрежд"/"warning"/"Внимание" →
  warning, остальное → log (`MailBoxes.category`);
- ящик-отправитель SMTP AUTH - `main` (ServerList `Type='Mail'`, колонки
  `Login`/`Password`).
