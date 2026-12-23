# Классы Servers — идентификация сервера и директории синхронизации

Классы `servlets.service.Servers` и `Admin.Servers.Servers` отвечают за
определение текущего сервера приложений (таблица `ServerList`), его рабочих
настроек (таблица `servers_options`) и поиск активных серверов других типов
(mySql, Mail, FTP, Report, Alert). Рабочие директории синхронизации файлов
используются пакетом `servlets.SyncFiles` (см. `docs/sync_files.md`) через
кэш `NPK2ServerConstants.get_SERVER_DIRECTORY()`.
Документация модуля создана по факту изменений 2026-12-15
(ветка `fix_sync_directory_error`) — ранее модуль не был документирован.

## Основные методы

| Метод | Назначение |
| --- | --- |
| `getServerID()` | ID текущего сервера приложений: имя хоста (интерфейс 172.x.x.x) сравнивается с колонкой `Name` таблицы `ServerList` (Type='Aplication') |
| `ApplicationTest()` | Проверка флага `Active` текущего сервера в `ServerList` |
| `getSyncDirectory()` | Рабочие директории сервера из таблицы `servers_options` по `Server_ID` |
| `getHostName()` | Имя текущего компьютера по сетевому интерфейсу с адресом 172.x.x.x |
| `getIPLocal()` | Локальный IP-адрес сервера |
| `getActiveServer(Type)`, `listServers(Type)`, `TestServer()` | Поиск активных/доступных серверов нужного типа в `ServerList` |

`Admin.Servers.Servers` дополнительно содержит проверку скорости mySQL
(`Test_mySQL_Server`, тестовая таблица `test`) и MSSQL (`testMSSQLServer`) —
используется страницей администрирования серверов.

## Как вызываются директории синхронизации

`servlets.Options.NPK2ServerConstants.get_SERVER_DIRECTORY()` кэширует
результат `Admin.Servers.Servers.getSyncDirectory()` в статическом поле;
кэш обновляется `set_SERVER_DIRECTORY()` (страница администрирования при
изменении настроек сервера). Кэш используют: приём файлов измерительных
установок (`servlets.SyncFiles.Files`) и удаление файлов с сервера
(`servlets.SyncFiles.Ajax.DeleteFromServer`).

## Изменение 2026-12-23: настройки alert-сервера — из ServerList (Type='Alert')

**Настройки сервера для отправки сообщений от установок берутся из
`ServerList`, тип сервера `Alert`** (по аналогии с почтовым сервером
`Type='Mail'`, см. `docs/mail_server.md`). Речь о дублировании событий
установок (ПСИ Start/Stop из `InstallationStateLog`) в Rocket.Chat через
alert-сервер RoketBot — см. `docs/alert_server.md`.

| Колонка ServerList (Type='Alert') | Назначение |
| --- | --- |
| `IP` | Адрес машины RoketBot (alert-сервер) |
| `Port` | `ALERT_HTTP_PORT` alert-сервера (по умолчанию `8085`) |
| `Login` | Токен `X-Alert-Token` (пусто = без токена) |
| `Domain` | Путь проксирования (не используется) |

Первая активная строка (`Online='1'`, `Active='1'`, по `ID ASC`) читается
классом `servlets.service.AlertSender.loadFromDB()` и кэшируется в файл
`alert_server.config` рядом с приложением (при недоступной БД — резервный
источник). Пока строки `Type='Alert'` нет, дублирование событий ПСИ тихо
отключено; строка добавляется SQL-скриптом
`sql/2026-12-23_alert_server_list.sql` (идемпотентный).

## Изменение 2026-12-23: страница «Проверка серверов» (servercheck.jsp)

Отдельная страница портала для проверки доступности ВСЕХ серверов из
`ServerList` — в том числе alert-сервера (Type='Alert') и почтового
(Type='Mail'). Доступ — только администраторам (уровень доступа <= 1,
как у monitor.jsp); пункт меню «Проверка серверов» в разделе «Система»
(index/filearchive/monitor/servercheck).

| Компонент | Назначение |
| --- | --- |
| `web/servercheck.jsp` | Страница: таблица ServerList, кнопка «Проверить все», автозапуск проверки при открытии |
| `servlets.service.Servlet.ServerCheck` | Сервлет проверки: читает ServerList и параллельно опрашивает серверы, ответ JSON |
| `servlets.service.AlertSender.sendTestAlert` | Тестовое сообщение на alert-сервер (POST /alert, общий канал ALERT_CHANNEL) |

Проверка по типам серверов:

| Тип | Проверка |
| --- | --- |
| `Aplication` | TCP-порт + HTTP GET `/Main/` (живой ли Tomcat и приложение; редирект на login тоже успех) |
| `mySql`, `MariaDB`, `MSSql` | JDBC-подключение (Server_Options: логин/пароль/база из строки ServerList) + `SELECT 1` |
| `Mail` | TCP-порт почтового сервера (SMTP) |
| `Alert` | TCP-порт + **тестовое сообщение** в Rocket.Chat: сервер считается доступным, только если бот RoketBot принял сообщение (`{"ok": true}`) |
| прочие | TCP-порт |

Особенности: строки с `Online='0'` не проверяются (статус «пропущен»);
проверки выполняются параллельно (недоступный сервер не задерживает
страницу дольше 4–6 с таймаута); при проверке alert-сервера в общий канал
Rocket.Chat реально уходит короткое тестовое сообщение (не только TCP).

## Изменение 2026-12-15: исправлена ложная ошибка getSyncDirectory

* **Симптом.** В журнале ошибок Application Server #13 (MES1/172.16.60.141)
  регулярно появляется запись «Ошибка получения директорий для синхронизации
  файлов» (например, 2026-12-14 16:22:54), при том что директории фактически
  получены и синхронизация файлов работает. Каждая запись дублируется
  письмом (`LogError.ErrorMail`).
* **Причина.** В `getSyncDirectory()` обоих классов условие было
  инвертировано: ошибка писалась при `!temp.isEmpty()`, т.е. при **успешном**
  чтении `servers_options`. В `Admin.Servers.Servers` дополнительно остались
  отладочные вызовы `Error("Options size ...")` и `Error(" " + result...)`,
  которые при каждом обновлении кэша писали в ErrorLog и отправляли письма.
  При реально пустом результате запроса `temp.get(0)` бросал необработанный
  `IndexOutOfBoundsException` уже без записи в журнал.
* **Правка кода.**
  * `src/java/Admin/Servers/Servers.java` — условие заменено на
    `temp.isEmpty()` (ошибка только когда записей нет), чтение `temp.get(0)`
    выполняется только при непустом результате, в сообщение добавлен ID
    сервера; отладочные вызовы `Error(...)` удалены.
  * `src/java/servlets/service/Servers.java` — то же исправление условия.
* **Поведение после правки.** При наличии записей в `servers_options`
  ошибки и письма не формируются; при их отсутствии — запись в ErrorLog
  с ID сервера и пустой HashMap в качестве результата (как раньше на
  ошибочном пути). Диагностика ошибки доступа к БД не изменилась.

### Сопутствующее наблюдение

`getServerID()` при отсутствии совпадения имени в `ServerList` оставлял
`ID = null`, и `Integer.parseInt(null)` бросал `NumberFormatException` —
исправлено 2026-12-19 (см. следующий раздел).

## Изменение 2026-12-18: убрана проверка наличия серверов типа FTP

* **Симптом.** В журнале ошибок Application Server регулярно появляется
  запись «Внимание Не обнаружено серверов типа ftp» (каждая дублируется
  письмом через `LogError.ErrorMail`), например:
  «Application Server #13 IP MES1/172.16.60.141 DATE …».
* **Причина.** Сервера FTP из системы убраны, но клиент JavaSync по-прежнему
  запрашивает список серверов типа ftp через Ajax-сервлет
  `servlets.service.Servlet.Ajax.ListServers` (тип сервера передаётся
  клиентом и подставляется в `Servers.listServers(Type)`), а проверка
  пустого результата писала ошибку для любого типа серверов.
* **Правка кода.** `src/java/servlets/service/Servers.java`:
  * `listServers(Type)` — ошибка «Не обнаружено серверов типа …» больше не
    пишется для типа `ftp` (сравнение без учёта регистра); для остальных
    типов (mySql, Aplication, Mail, MSSql, …) диагностика сохранена;
  * `getActiveServer(Type)` — та же правка для ошибки «Не обнаружено
    активных серверов типа …» (сервлет `Ajax.ActiveServer` вызывается
    клиентом с типом сервера так же, как `ListServers`).
* **Поведение после правки.** Запрос серверов типа ftp возвращает пустой
  список без записи в ErrorLog и без писем; поведение для остальных типов
  серверов не изменилось.

## Изменение 2026-12-19: «javasync пишет, что сервер недоступен» — исправлено падение/зависание цепочки Error()

* **Симптом.** При соединении клиента JavaSync с обновлённым сервером
  клиент сообщал «сервер недоступен» (варианты: «Apllication servers are
  not in use», «Ошибка регистрации на сервере», «Опции не загружены»);
  сервер при этом работал, БД доступна, web-авторизация проходила.
  Старый вариант сервера до обновления подключался.
* **Причина.** Первый же запрос клиента, попадавший в диагностическую
  цепочку `Error()` (незарегистрированная установка или смена IP в
  `getProgramID`, пустой список серверов и т.п.), ронял или подвешивал
  ответ сервера вместо его отправки:
  * `Admin.Servers.Servers.getServerID()` — `Integer.parseInt(null)` →
    `NumberFormatException` → HTTP 500 (сервер не найден в `ServerList`);
  * `servlets.service.Servers.getActiveServer()` — `res.get(0)` на пустом
    результате → `IndexOutOfBoundsException` → HTTP 500 у Ajax.ActiveServer
    (типы без активных серверов, включая ftp после правки от 2026-12-18);
  * `Loging.LogMail()` — `javax.activation.DataSource`
    `ClassNotFoundException` (на JDK 11+ модуль `java.activation` удалён,
    а jar в `WEB-INF/lib` отсутствовал) → HTTP 500;
  * устаревший скомпилированный `Mail.class` в `build/web/WEB-INF/classes`
    (без SMTP-таймаутов, см. `buildSmtpProperties` в src) — недоступный
    почтовый сервер подвешивал запрос на минуты, клиент разрывал
    соединение по своему таймауту.
* **Правки.**
  * `src/java/Admin/Servers/Servers.java` — `getServerID()` при
    ненайденном сервере возвращает 0 с предупреждением в журнал вместо
    исключения;
  * `src/java/servlets/service/Servers.java` — `getActiveServer()` при
    пустом результате возвращает пустой `HashMap` вместо падения на
    `res.get(0)`;
  * `src/java/servlets/service/Loging.java` — `LogMail()` обёрнут в
    `try/catch (Throwable)`: сбой письма (нет activation, SMTP недоступен)
    пишется в журнал сервера и не отменяет ответ клиенту;
  * `build/web/WEB-INF/lib/activation-1.1.1.jar` — добавлен
    (зависимость `javax.mail-1.6.1.jar`, на JDK 8 входил в состав JDK);
  * `build/web/WEB-INF/classes` — перекомпилированы классы, изменённые в
    этой ветке (`programs`, `Admin.Servers.Servers`, `service.Loging`,
    `service.Servers`, `Mail`/`MailServerConfig`/`MailBoxes` с
    SMTP-таймаутами), чтобы деплой из `build/web` не содержал устаревших
    версий.
* **Проверка.** Живой прогон клиента `javasync2.JavaSync2` против
  собранного из ветки сервера (Tomcat + MariaDB): получение списка
  серверов, `getProgramID` (ответ без 500 и без зависания), регистрация
  (новый ID, `WEB='JavaHTTP'`, `Date_Registration` заполнены),
  `LoadOptions`, `getMachineServlet`, циклы синхронизации без ошибок;
  `ListServers(ftp)`/`ActiveServer(ftp)` — 200 с пустым результатом;
  JUnit `ProgramsFillDefaultsNGTest` — 6/6 OK.
