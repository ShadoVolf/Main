/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;

/**
 * Отправка сообщений в Rocket.Chat через alert-сервер RoketBot
 * (HTTP POST /psi или /alert, ветка feat/psi-alert-channel).
 *
 * События ПСИ (Start/Stop программ установок, StateEvent из InstallationStateLog)
 * дублируются в ОТДЕЛЬНЫЙ канал ПСИ: запрос идёт на путь /psi, и alert-сервер
 * кладёт сообщение в канал PSI_CHANNEL (не в общий ALERT_CHANNEL).
 *
 * Настройки хранятся в таблице ServerList (Type='Alert', Active='1', Online='1')
 * по аналогии с почтовым сервером (Type='Mail'):
 *   IP     - адрес машины RoketBot;
 *   Port   - порт alert-сервера (ALERT_HTTP_PORT, по умолчанию 8085);
 *   Login  - не используется (заголовок X-Alert-Token: если Login не пуст,
 *            передаётся как токен авторизации alert-сервера);
 *   Domain - путь проксирования (не используется, пусто).
 * При отсутствии строки в ServerList отправка отключена (тихо, без ошибок БД).
 * Кэш настроек - файл alert_server.config рядом с приложением (как
 * mail_server.config у MailServerConfig): при недоступной БД настройки
 * берутся из файла; при первом успешном чтении БД - файл обновляется.
 *
 * Отправка АСИНХРОННАЯ (отдельный поток-демон): приём события установки
 * (сервлет Programs) не ждёт сетевого запроса и не падает, если alert-сервер
 * недоступен - сообщение просто фиксируется в журнале ошибок консоли.
 *
 * ТЕСТОВОЕ сообщение (sendTestAlert, страница проверки серверов) повторяет
 * диагностику РАБОЧИХ отправок P Mail Server (mail_server/alerts.py):
 * не-ASCII токен не отправляется вовсе; тело ответа разбирается ДО вердикта
 * (причина {"ok":false,"error":...} не теряется); при отказе общего канала
 * (HTTP 5xx: ALERT_CHANNEL не задан / Rocket.Chat отклонил #alerts) тест
 * повторяется на канал ПСИ POST /psi - тем маршрутом, которым на стенде
 * идут рабочие отправки; доставка любым каналом считается успехом.
 *
 * Java 1.7 (сервер), без внешних библиотек.
 */
public class AlertSender {

    //Ключи config-файла
    public static final String KEY_IP = "IP";
    public static final String KEY_PORT = "Port";
    public static final String KEY_TOKEN = "Token";
    public static final String[] CONFIG_KEYS = {KEY_IP, KEY_PORT, KEY_TOKEN};

    /** Путь alert-сервиса для событий ПСИ (отдельный канал PSI_CHANNEL). */
    public static final String PSI_PATH = "/psi";
    /** Путь общего alert-канала (ALERT_CHANNEL) - на будущее. */
    public static final String ALERT_PATH = "/alert";

    /** Состояние: адрес alert-сервера настроен (не пустой IP). */
    private static volatile boolean enabled = false;
    private static String host = "";
    private static String port = "8085";
    private static String token = "";
    private static boolean loaded = false;
    private static final long RETRY_INTERVAL_MS = 60000;
    private static long lastAttempt = 0;
    private static final Object LOCK = new Object();
    /** Одиночный поток отправки: события ПСИ редкие, гонка отправки не нужна. */
    private static final Object SEND_LOCK = new Object();

    /** Тестовый режим: отправка подменяется (используется юнит-тестами). */
    static volatile boolean testMode = false;
    static volatile String lastTestRequest = null;

    /**
     * Дублирование события ПСИ (Start/Stop программы установки) в отдельный
     * канал Rocket.Chat через alert-сервер RoketBot.
     *
     * @param event Start/Stop
     * @param source кто сообщает ("ПСИ-3 (серийный 1234)")
     * @param message текст события (Message клиента)
     */
    public static void sendPsiEvent(final String event, final String source, final String message) {
        if (testMode) {
            lastTestRequest = event + "|" + source + "|" + message;
            return;
        }
        // Настройки читаются лениво; при недоступной БД - повтор с интервалом
        if (!ensureLoaded()) {
            // alert-сервер не настроен - дублирование отключено; причина видна
            // в catalina.out (иначе «почта уходит, а в чат ничего» необъяснима)
            System.err.println("[AlertSender] alert-сервер не настроен (нет активной строки "
                    + "Type='Alert' в ServerList) - сообщение НЕ отправлено: "
                    + shortMsg(event + ": " + message));
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                psiEvent(event, source, message);
            }
        }, "psi-alert-sender");
        t.setDaemon(true);
        t.start();
    }

    /** HTTP POST /psi на alert-сервер (в отдельном потоке). */
    private static void psiEvent(String event, String source, String message) {
        // уровень: Stop - внимание (установка завершила работу), Start - инфо
        String level = "Stop".equalsIgnoreCase(event) ? "warning" : "info";
        String text = event + ": " + (message == null || message.length() == 0
                ? "программа установки" : message);
        postPsi(level, source, text);
    }

    /**
     * Дублирование сообщения от установки (не только StateEvent: логи,
     * ошибки, температура, статусы) в канал ПСИ Rocket.Chat через
     * alert-сервер RoketBot. Именно этим путём на стенде идут РАБОЧИЕ
     * отправки (POST /psi -> PSI_CHANNEL), поэтому все события установок
     * шлются туда же - общий канал ALERT_CHANNEL не используется.
     *
     * Асинхронно (отдельный поток-демон): приём сообщения сервлетом
     * (Log_Servlet/ErrorLog_Servlet/W2200Status) не ждёт сети и не падает
     * при недоступном alert-сервере.
     *
     * @param level уровень alert-сервера: info / warning / error / critical
     *              (алиасы ru/en - см. _LEVELS alert_server.py)
     * @param source кто сообщает ("Установка 1234", "W2200 (серийный 76648)")
     * @param text  текст сообщения
     */
    public static void sendInstallationMessage(final String level, final String source, final String text) {
        if (testMode) {
            lastTestRequest = level + "|" + source + "|" + text;
            return;
        }
        // Настройки читаются лениво; при недоступной БД - повтор с интервалом
        if (!ensureLoaded()) {
            // причина молчания видна в catalina.out (>>/<< по каждому событию)
            System.err.println("[AlertSender] alert-сервер не настроен (нет активной строки "
                    + "Type='Alert' в ServerList) - сообщение НЕ отправлено: ["
                    + level + "] " + source + ": " + shortMsg(text));
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                postPsi(level, source, text);
            }
        }, "psi-alert-msg");
        t.setDaemon(true);
        t.start();
    }

    /**
     * ТЕСТОВОЕ сообщение для страницы проверки доступности серверов
     * (servercheck.jsp): синхронная отправка POST /alert на ОБЩИЙ канал
     * ALERT_CHANNEL (не ПСИ), чтобы проверка не смешивалась с событиями
     * установок. Использует переданные адрес/порт/токен из ServerList,
     * НЕ кэш AlertSender - страница проверяет строку ServerList как есть.
     *
     * @param host адрес alert-сервера (IP из ServerList, Type='Alert')
     * @param port порт alert-сервера (Port из ServerList)
     * @param token токен X-Alert-Token (Login из ServerList, может быть пуст)
     * @return true - alert-сервер принял сообщение и ответил {"ok": true}
     */
    public static boolean sendTestAlert(String host, String port, String token) {
        return sendTestAlert(host, port, token, null);
    }

    /**
     * ТЕСТОВОЕ сообщение для страницы проверки доступности серверов
     * (servercheck.jsp): синхронная отправка на alert-сервер. Использует
     * переданные адрес/порт/токен из ServerList, НЕ кэш AlertSender -
     * страница проверяет строку ServerList как есть.
     *
     * Диагностика как у РАБОЧИХ отправок P Mail Server (alerts.py):
     *  - токен проверяется на ASCII ДО отправки (не-ASCII токен нельзя
     *    передать в HTTP-заголовке - запрос не отправляется);
     *  - тело ответа разбирается ДО вынесения вердикта: причина
     *    {"ok": false, "error": ...} попадает в reason, а не теряется;
     *  - если общий канал не настроен/не принят (HTTP 5xx: ALERT_CHANNEL
     *    не задан, Rocket.Chat отклонил #alerts), тест повторяется на
     *    канал ПСИ POST /psi - тот же маршрут, которым на стенде идут
     *    рабочие отправки (PSI_CHANNEL); доставка любым каналом = успех.
     *
     * @param host адрес alert-сервера (IP из ServerList, Type='Alert')
     * @param port порт alert-сервера (Port из ServerList, пусто = 8085)
     * @param token токен X-Alert-Token (Login из ServerList, может быть пуст)
     * @param exchange приёмник обмена для ЖИВОГО ЛОГА страницы: ключи
     *        request/response (первая попытка), request2/response2
     *        (повтор на канал ПСИ, если был), reason (причина на русском),
     *        hint (подсказка оператору), channel (alert|psi - чем доставлено).
     *        Токен в обмен НЕ пишется.
     * @return true - alert-сервер принял сообщение и ответил {"ok": true}
     */
    public static boolean sendTestAlert(String host, String port, String token, HashMap exchange) {
        /* Токен идёт в HTTP-заголовок X-Alert-Token: только ASCII
           (латиница/цифры). Кириллический токен Java передаст искажённым,
           httpx (P Mail Server) падает с UnicodeEncodeError ещё до отправки -
           в обоих случаях бот ответит 401 без понятной причины. Поэтому
           не-ASCII токен не отправляем вовсе, сразу причина и подсказка. */
        if (token != null && !isAscii(token)) {
            if (exchange != null) {
                exchange.put("request", "POST http://" + nvl(host) + ":" + nvl(port) + ALERT_PATH
                        + "  (запрос НЕ отправлен: токен содержит не-ASCII символы)");
                exchange.put("response", "нет ответа - запрос не отправлялся");
                exchange.put("reason", "токен X-Alert-Token содержит не-ASCII символы ("
                        + countNonAscii(token) + " шт.) - такой токен нельзя передать в HTTP-заголовке");
                exchange.put("hint", "задайте токен латиницей/цифрами в Login строки ServerList "
                        + "и тот же ALERT_HTTP_TOKEN в .env RoketBot (GET /health работает без токена, "
                        + "поэтому «в браузере сервер виден», а POST - нет)");
                exchange.put("channel", "");
            }
            return false;
        }
        if (testMode) {
            lastTestRequest = "Test|" + host + "|" + port;
            if (exchange != null) {
                exchange.put("request", "POST http://" + host + ":" + port + ALERT_PATH
                        + "  {\"level\":\"info\",\"source\":\"Тест доступности сервера Main\",...} (testMode)");
                exchange.put("response", "HTTP 200 {\"ok\":true} (testMode)");
                exchange.put("reason", "тестовый режим (testMode)");
                exchange.put("channel", "alert");
            }
            return host != null && host.trim().length() > 0;
        }
        if (host == null || host.trim().length() == 0) {
            return false;
        }
        String p = (port == null || port.trim().length() == 0) ? "8085" : port.trim();
        String text = "Проверка связи с alert-сервером " + host.trim() + ":" + p
                + " со страницы контроля серверов: сообщение доставлено, канал Rocket.Chat работает";
        /* 1. Основная попытка: POST /alert -> общий канал ALERT_CHANNEL */
        AlertResult r = postOnce("info", "Тест доступности сервера Main", text, "test",
                host.trim(), p, token == null ? "" : token.trim(), ALERT_PATH, exchange);
        if (r.delivered) {
            putIf(exchange, "reason", "тестовое сообщение доставлено (HTTP 200 {\"ok\":true})");
            putIf(exchange, "channel", "alert");
            return true;
        }
        String reason;
        String hint;
        if (r.code == 401) {
            reason = "токен отклонён (HTTP 401)" + (r.error.length() > 0 ? ": " + r.error : "")
                    + " - GET /health работает без токена, поэтому «в браузере сервер виден», а POST - нет";
            hint = "сравните Login строки ServerList (X-Alert-Token) с ALERT_HTTP_TOKEN в .env RoketBot: "
                    + "они должны совпадать (латиница/цифры); если токен на боте не задан - очистите Login";
        } else if (r.code == 404) {
            reason = "путь не найден (HTTP 404)" + (r.error.length() > 0 ? ": " + r.error : "")
                    + " - alert-сервер должен принимать POST /alert";
            hint = "проверьте версию RoketBot на стенде: HTTP-сервер оповещений есть "
                    + "в ветке feat/psi-channel-webui-startup-notify (python alert_server.py)";
        } else if (r.code == 0) {
            reason = "alert-сервер не ответил: " + (r.t == null ? "нет соединения" : String.valueOf(r.t));
            hint = "проверьте, что alert-сервер запущен (python alert_server.py или кнопка «Alert-сервер» "
                    + "в веб-консоли бота), и что порт " + p + " открыт между машинами "
                    + "(GET http://" + host.trim() + ":" + p + "/health в браузере должен отвечать {\"ok\":true})";
        } else if (r.code == 400 || (r.code == 200 && !r.delivered)) {
            reason = "запрос отклонён (HTTP " + r.code + ")"
                    + (r.error.length() > 0 ? ": " + r.error : "")
                    + (r.body.length() > 0 ? " | ответ: " + r.body : "");
            hint = "проверьте версию alert-сервера RoketBot и его лог (component rocketbot.alert)";
        } else {
            /* HTTP 5xx: сервер жив, но не смог доставить в ОБЩИЙ канал
               (ALERT_CHANNEL не задан в .env бота, или Rocket.Chat отклонил
               #alerts, или канал не существует). На стенде рабочие отправки
               идут в ДРУГОЙ канал - ПСИ (PSI_CHANNEL): повторяем туда. */
            reason = "общий канал не принял сообщение (HTTP " + r.code + ")"
                    + (r.error.length() > 0 ? ": " + r.error : "");
            AlertResult r2 = postOnce("info", "Тест доступности сервера Main", text, "test",
                    host.trim(), p, token == null ? "" : token.trim(), PSI_PATH, exchange, "2");
            if (r2.delivered) {
                putIf(exchange, "reason", reason
                        + "; доставлено в канал ПСИ (POST /psi -> PSI_CHANNEL) - "
                        + "этим же маршрутом идут рабочие события установок");
                putIf(exchange, "hint", "общий канал ALERT_CHANNEL не используется: сообщения уходят "
                        + "в канал ПСИ PSI_CHANNEL; если нужен отдельный общий канал - задайте "
                        + "ALERT_CHANNEL в .env RoketBot");
                putIf(exchange, "channel", "psi");
                return true;
            }
            reason = reason + "; канал ПСИ тоже не принял (HTTP " + r2.code + ")"
                    + (r2.error.length() > 0 ? ": " + r2.error : "")
                    + (r2.t != null ? " " + r2.t : "");
            hint = "проверьте на стороне RoketBot: каналы ALERT_CHANNEL/PSI_CHANNEL в .env, "
                    + "доступность Rocket.Chat (RC_URL), логин бота RC_BOT_USER/RC_BOT_PASSWORD "
                    + "и участие бота в каналах (лог бота, component rocketbot.alert)";
        }
        putIf(exchange, "reason", reason);
        putIf(exchange, "hint", hint);
        putIf(exchange, "channel", "");
        System.err.println("AlertSender: тестовое сообщение не доставлено (" + reason + ")");
        return false;
    }

    /** put в exchange, если exchange != null (живой лог необязателен). */
    private static void putIf(HashMap exchange, String key, String value) {
        if (exchange != null) {
            exchange.put(key, value);
        }
    }

    /**
     * Дублирование записи журнала/ошибки установки (сервлеты Log_Servlet /
     * ErrorLog_Servlet, структура HashMap как у Loging.LogMail) в канал ПСИ.
     * Серийный номер берётся из FROM (клиент шлёт Serial@домен), уровень -
     * по категории записи (LogType=ErrorLog -> ошибка, предупреждения по
     * тексту -> внимание, остальное -> инфо) - той же логикой, что и
     * маршрутизация писем по ящикам app_* (MailBoxes.category).
     */
    public static void sendLogMessage(HashMap temp) {
        if (temp == null) {
            return;
        }
        String message = temp.get("Message") == null ? "" : temp.get("Message").toString().trim();
        if (message.length() == 0) {
            return;
        }
        String logType = temp.get("LogType") == null ? "" : temp.get("LogType").toString().trim();
        String category = MailBoxes.category(logType, message);
        // уровень alert-сервера: ошибка -> error, предупреждение -> warning,
        // информационное -> info (алиасы см. _LEVELS alert_server.py)
        String level = MailBoxes.CATEGORY_ERROR.equals(category) ? "error"
                : (MailBoxes.CATEGORY_WARNING.equals(category) ? "warning" : "info");
        sendInstallationMessage(level, installationSource(temp), translateStatuses(message));
    }

    /**
     * Источник сообщения установки для alert: "Установка <серийный> (ID)",
     * серийный из FROM (клиент JavaSync шлёт Serial@домен); при отсутствии
     * FROM - "Сервер Main" (сообщение формирует сам сервер).
     */
    private static String installationSource(HashMap temp) {
        String serial = serialFrom(temp.get("FROM"));
        String id = temp.get("ID") == null ? "" : temp.get("ID").toString().trim();
        if (serial.length() > 0) {
            return id.length() > 0
                    ? "Установка " + serial + " (ID " + id + ")"
                    : "Установка " + serial;
        }
        return id.length() > 0 ? "Сервер Main (ID " + id + ")" : "Сервер Main";
    }

    /**
     * Серийный номер из адреса FROM (Serial@домен): часть до "@", без
     * не-цифро-буквенных краёв (клиент шлёт "1234@npk2.morion").
     */
    static String serialFrom(Object from) {
        if (from == null) {
            return "";
        }
        String s = from.toString().trim();
        int at = s.indexOf('@');
        if (at >= 0) {
            s = s.substring(0, at);
        }
        s = s.trim();
        if (s.length() == 0) {
            return "";
        }
        // ящики сервера (main_*/app_*, main/app) и технические адреса
        // серийником не являются (Log_Servlet подставляет app@домен при
        // отсутствии FROM у клиента)
        if (s.startsWith("main_") || s.startsWith("app_") || s.equals("main") || s.equals("app")) {
            return "";
        }
        return s;
    }

    /**
     * Перевод английских статусов клиента в тексты для оператора:
     * "Run Finished" -> "Установка завершила работу",
     * "Run Stopped by Operator" -> "Установка остановлена оператором" и др.
     * Статус ищется в начале/середине сообщения (клиент пишет их в Message
     * вместе с подробностями).
     */
    static String translateStatuses(String message) {
        if (message == null || message.length() == 0) {
            return message;
        }
        String out = message;
        for (int i = 0; i < STATUS_RU.length; i++) {
            String en = STATUS_RU[i][0];
            String ru = STATUS_RU[i][1];
            int idx = out.toLowerCase().indexOf(en);
            if (idx >= 0) {
                out = out.substring(0, idx) + ru + out.substring(idx + en.length());
                // после замены длина изменилась - продолжаем с обновлённой строки
            }
        }
        return out;
    }

    /** Пары "английский статус (lowercase)" -> "русский текст" (без точки!). */
    private static final String[][] STATUS_RU = {
        {"run finished", "Установка завершила работу"},
        {"run stopped by operator", "Установка остановлена оператором"},
        {"run stopped", "Установка остановлена"},
        {"run started", "Установка запущена"},
        {"run start", "Установка запущена"},
        {"installation stopped", "Установка остановлена"},
        {"installation started", "Установка запущена"},
        {"waiting for end temperature run", "Ожидание завершения температурного режима"},
        {"temperature warning", "Предупреждение температуры"},
        {"temperature error", "Ошибка температуры"},
    };

    /** true - строка состоит только из ASCII (HTTP-заголовок). */
    static boolean isAscii(String s) {
        if (s == null) {
            return true;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    /** Количество не-ASCII символов (для сообщения причины). */
    private static int countNonAscii(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 0x7F) {
                n++;
            }
        }
        return n;
    }

    /** null -> "" (строковое значение). */
    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    /**
     * Краткая версия сообщения для консольного лога (catalina.out):
     * длинные тексты обрезаются, чтобы одна строка оставалась читаемой.
     * Тело POST-запроса пишется целиком - в консоль уходит "как есть".
     */
    static String shortMsg(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= 160 ? t : t.substring(0, 160) + "...";
    }

    /** Результат одной попытки POST (разбор ДО вердикта - как P Mail Server). */
    private static class AlertResult {
        /** HTTP 200 и {"ok": true} - сообщение принято ботом. */
        boolean delivered;
        /** HTTP-код; 0 - соединения нет (исключение t). */
        int code;
        /** Тело ответа (обрезано). */
        String body = "";
        /** Поле error из JSON ответа (причина от alert-сервера). */
        String error = "";
        /** Исключение соединения (если запрос не дошёл). */
        Throwable t;
    }

    /**
     * Отправка JSON {"level","source","text"} на путь /psi alert-сервера.
     * Ошибки не бросаются наружу: дублирование в чат не должно ломать приём
     * события - сбой пишется в консоль/журнал ошибок.
     * @return true - alert-сервер ответил {"ok": true}
     */
    private static boolean postPsi(String level, String source, String text) {
        synchronized (SEND_LOCK) {
            return postOnce(level, source, text, "psi", host, port, token, PSI_PATH, null).delivered;
        }
    }

    /**
     * Отправка JSON {"level","source","text","type"} на alert-сервер.
     * @param type тип сообщения: "psi" - события установок, "test" - проверка
     * @param host адрес alert-сервера
     * @param port порт alert-сервера
     * @param token токен X-Alert-Token (пусто - без заголовка)
     * @param path путь сервиса (/psi или /alert)
     * @return true - alert-сервер ответил {"ok": true}
     */
    private static boolean post(String level, String source, String text, String type,
            String host, String port, String token, String path) {
        return postOnce(level, source, text, type, host, port, token, path, null).delivered;
    }

    /**
     * Одна попытка POST с разбором ответа (как рабочие отправки P Mail
     * Server, alerts.py: тело ответа читается ДО вынесения вердикта -
     * alert-сервер RoketBot возвращает причину в JSON
     * {"ok": false, "error": ...} и при 401/502, и именно её должен
     * видеть оператор).
     *
     * exchange != null - для живого лога: ключи request"+suffix/response"+suffix
     * ("HTTP <код> <тело>" либо текст исключения). Токен в обмен НЕ пишется.
     * При HTTP >= 400 тело ошибки читается с getErrorStream() - в лог
     * попадает причина сбоя бота, а не пустая строка.
     */
    private static AlertResult postOnce(String level, String source, String text, String type,
            String host, String port, String token, String path, HashMap exchange, String suffix) {
        AlertResult r = new AlertResult();
        HttpURLConnection con = null;
        try {
            StringBuilder body = new StringBuilder(256);
            body.append("{")
                    .append("\"level\":\"").append(jsonEsc(level)).append("\",")
                    .append("\"source\":\"").append(jsonEsc(source)).append("\",")
                    .append("\"text\":\"").append(jsonEsc(text)).append("\",")
                    .append("\"type\":\"").append(jsonEsc(type)).append("\"")
                    .append("}");
            URL url = new URL("http://" + host + ":" + port + path);
            if (exchange != null) {
                exchange.put("request" + suffix,
                        "POST http://" + host + ":" + port + path + "  " + body);
            }
            // События установок (exchange=null) идут без живого лога страницы:
            // сам запрос выводим в консоль сервера (catalina.out) - "сколько
            // сообщений реально уходит на alert-сервер" видно сразу. Токен
            // в заголовке и в лог НЕ пишется.
            if (exchange == null) {
                System.err.println("[AlertSender] >> POST http://" + host + ":" + port + path
                        + "  " + body);
            }
            con = (HttpURLConnection) url.openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(5000);
            /* bot RoketBot отправляет в Rocket.Chat с таймаутом 15 с:
               чтение ответа ждём чуть дольше, чтобы медленный Rocket.Chat
               не выглядел как «сервер не отвечает» */
            con.setReadTimeout(20000);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (token != null && token.length() > 0) {
                con.setRequestProperty("X-Alert-Token", token);
            }
            OutputStream os = con.getOutputStream();
            Writer w = new OutputStreamWriter(os, "UTF-8");
            w.write(body.toString());
            w.flush();
            w.close();
            int code = con.getResponseCode();
            /* При ошибке сервера тело ответа идёт в errorStream - читаем его */
            String resp;
            if (code >= 400) {
                InputStream err = con.getErrorStream();
                resp = err == null ? "" : readAll(err);
            } else {
                resp = readAll(con.getInputStream());
            }
            if (exchange != null) {
                exchange.put("response" + suffix,
                        "HTTP " + code + (resp.length() > 0 ? " " + resp : " (пустой ответ)"));
            }
            r.code = code;
            r.body = resp;
            r.error = jsonField(resp, "error");
            /* Вердикт: 200 и {"ok": true} (поле ok из ответа бота,
               не просто «строка содержит true») */
            r.delivered = code == 200 && "true".equalsIgnoreCase(jsonField(resp, "ok"));
            if (exchange == null) {
                // событие установки: итог доставки в catalina.out (>> уже есть)
                System.err.println(r.delivered
                        ? "[AlertSender] << HTTP " + code
                                + (resp.length() > 0 ? " " + resp : "") + " (доставлено в Rocket.Chat)"
                        : "[AlertSender] << HTTP " + code
                                + (resp.length() > 0 ? " " + resp : " (пустой ответ)")
                                + " - сообщение (" + type + ") НЕ доставлено в Rocket.Chat");
            } else if (!r.delivered) {
                System.err.println("AlertSender: сообщение (" + type + ") не доставлено в Rocket.Chat ("
                        + code + " " + resp + ")");
            }
        } catch (Throwable t) {
            // alert-сервер недоступен - не влияет на основную обработку
            r.t = t;
            if (exchange != null) {
                exchange.put("response" + suffix, "ОШИБКА СОЕДИНЕНИЯ: " + t);
            }
            if (exchange == null) {
                System.err.println("[AlertSender] << ОШИБКА СОЕДИНЕНИЯ: " + t
                        + " - сообщение (" + type + ") НЕ доставлено в Rocket.Chat");
            } else {
                System.err.println("AlertSender: ошибка доставки сообщения (" + type + ") в Rocket.Chat: " + t);
            }
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
        return r;
    }

    /** Перегрузка без суффикса ключей обмена (основная попытка). */
    private static AlertResult postOnce(String level, String source, String text, String type,
            String host, String port, String token, String path, HashMap exchange) {
        return postOnce(level, source, text, type, host, port, token, path, exchange, "");
    }

    /**
     * Значение простого строкового/булевого поля из JSON-ответа
     * ("error": "..." / "ok": true) - без внешних библиотек: ответ
     * alert-сервера короткий {"ok": true} или {"ok": false, "error": "..."}.
     * Экранированные кавычки внутри значения не поддерживаются - бот их
     * не присылает; null-ключи/числа не разбираются.
     */
    static String jsonField(String json, String field) {
        if (json == null) {
            return "";
        }
        int i = json.indexOf("\"" + field + "\"");
        if (i < 0) {
            return "";
        }
        i = json.indexOf(':', i + field.length() + 2);
        if (i < 0) {
            return "";
        }
        i++;
        while (i < json.length() && (json.charAt(i) == ' ' || json.charAt(i) == '\t')) {
            i++;
        }
        if (i >= json.length()) {
            return "";
        }
        char c = json.charAt(i);
        if (c == '"') {
            StringBuilder b = new StringBuilder(64);
            for (int j = i + 1; j < json.length(); j++) {
                char cj = json.charAt(j);
                if (cj == '\\' && j + 1 < json.length()) {
                    char next = json.charAt(j + 1);
                    if (next == '"' || next == '\\' || next == '/') {
                        b.append(next);
                    } else if (next == 'n') {
                        b.append('\n');
                    } else if (next == 'r') {
                        b.append('\r');
                    } else if (next == 't') {
                        b.append('\t');
                    } else {
                        b.append(cj).append(next);
                    }
                    j++;
                    continue;
                }
                if (cj == '"') {
                    break;
                }
                b.append(cj);
            }
            return b.toString();
        }
        /* не-строковое значение до , или }: true/false/число */
        int j = i;
        while (j < json.length() && json.charAt(j) != ',' && json.charAt(j) != '}') {
            j++;
        }
        return json.substring(i, j).trim();
    }

    /** Чтение ответа (ограничение 4 КБ - ответ короткий {"ok":true}). */
    private static String readAll(InputStream in) {
        StringBuilder sb = new StringBuilder(128);
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            char[] buf = new char[512];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < 4096) {
                sb.append(buf, 0, n);
            }
            r.close();
        } catch (Throwable ignore) {
        }
        return sb.toString();
    }

    /** Экранирование JSON-строки (UTF-8 отдаётся как есть, только \ и "). */
    private static String jsonEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n");  break;
                case '\r': b.append("\\r");  break;
                case '\t': b.append("\\t");  break;
                default:
                    if (c < 0x20) {
                        b.append(' ');
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.toString();
    }

    // -----------------------------------------------------------------
    //                          Настройки (ServerList Type='Alert')
    // -----------------------------------------------------------------

    /** Загрузка настроек при первом обращении; false - сервис не настроен. */
    private static boolean ensureLoaded() {
        synchronized (LOCK) {
            if (!loaded) {
                loadFromDB();
                if (!enabled) {
                    loadFromFile();
                }
                loaded = true;
                lastAttempt = System.currentTimeMillis();
                return enabled;
            }
            if (!enabled && System.currentTimeMillis() - lastAttempt >= RETRY_INTERVAL_MS) {
                // alert-сервер мог появиться в ServerList - периодическая перепроверка
                loadFromDB();
                lastAttempt = System.currentTimeMillis();
                if (enabled) {
                    saveToFile();
                }
            }
            return enabled;
        }
    }

    /** Активный сервер Type='Alert' из ServerList (Online='1', Active='1'). */
    private static void loadFromDB() {
        try {
            Admin.DB.Read.GetElementsArray t = new Admin.DB.Read.GetElementsArray("mySql", "ServerList");
            HashMap usl = new HashMap();
            usl.put("Type", "Alert");
            usl.put("Online", "1");
            usl.put("Active", "1");
            usl.put("Sort", "ID");
            usl.put("SortWay", "ASC");
            // ИСПРАВЛЕНО: Fields = null (как в MailServerConfig/Servers).
            // Раньше передавался new ArrayList() - ПУСТОЙ, но не null список:
            // GetArray тогда НЕ подставлял " * " после Select и выполнял
            // builder.delete(length-1), съедавший пробел -> SQL
            // "Select  from `ServerList` where ..." - синтаксическая ошибка
            // MySQL, exception -> enabled=false -> "alert-сервер не настроен",
            // хотя строка Type='Alert' (ID 38) есть и активна.
            java.util.ArrayList rows = t.GetArray(usl, null, Integer.valueOf(0), Integer.valueOf(0));
            if (!rows.isEmpty()) {
                HashMap row = (HashMap) rows.get(0);
                String ip = row.get("IP") == null ? "" : row.get("IP").toString().trim();
                if (ip.length() > 0) {
                    host = ip;
                    String p = row.get("Port") == null ? "" : row.get("Port").toString().trim();
                    port = p.length() > 0 ? p : "8085";
                    String login = row.get("Login") == null ? "" : row.get("Login").toString().trim();
                    token = login; // Login в ServerList reused как X-Alert-Token
                    enabled = true;
                    saveToFile();
                    return;
                }
                System.err.println("[AlertSender] строка Type='Alert' найдена (ID="
                        + row.get("ID") + "), но поле IP пустое - заполните IP в ServerList");
            } else {
                // ДИАГНОСТИКА: почему активная строка не выбрана. Повторный
                // запрос БЕЗ фильтров Online/Active - в лог попадает конкретная
                // причина (нет строки вовсе / Online=0 / Active=0), а не только
                // "alert-сервер не настроен".
                try {
                    HashMap usl2 = new HashMap();
                    usl2.put("Type", "Alert");
                    usl2.put("Sort", "ID");
                    usl2.put("SortWay", "ASC");
                    java.util.ArrayList all = t.GetArray(usl2, null, Integer.valueOf(0), Integer.valueOf(0));
                    if (all.isEmpty()) {
                        System.err.println("[AlertSender] в ServerList нет ни одной строки Type='Alert'");
                    } else {
                        for (Object o : all) {
                            HashMap r = (HashMap) o;
                            System.err.println("[AlertSender] строка Type='Alert': ID=" + r.get("ID")
                                    + ", IP='" + r.get("IP") + "', Port='" + r.get("Port")
                                    + "', Online='" + r.get("Online") + "', Active='" + r.get("Active") + "'");
                        }
                        System.err.println("[AlertSender] активная строка не выбрана: требуется Online='1' И Active='1' И непустой IP");
                    }
                } catch (Throwable ignore) {
                    // диагностика не должна маскировать основной результат
                }
            }
            enabled = false;
        } catch (Throwable t) {
            // нет соединения с БД или таблицы - остаёмся на config-файле
            System.err.println("[AlertSender] loadFromDB: ошибка БД - " + t);
            enabled = false;
        }
    }

    /** Чтение сохранённого config-файла (alert_server.config). */
    private static void loadFromFile() {
        try {
            java.io.File f = new java.io.File("alert_server.config");
            if (!f.exists()) {
                return;
            }
            java.util.Properties props = new java.util.Properties();
            java.io.FileInputStream fis = null;
            try {
                fis = new java.io.FileInputStream(f);
                props.load(new java.io.InputStreamReader(fis, "UTF-8"));
            } finally {
                if (fis != null) {
                    try { fis.close(); } catch (Exception ignore) {}
                }
            }
            String ip = props.getProperty(KEY_IP, "").trim();
            if (ip.length() > 0) {
                host = ip;
                String p = props.getProperty(KEY_PORT, "").trim();
                port = p.length() > 0 ? p : "8085";
                token = props.getProperty(KEY_TOKEN, "").trim();
                enabled = true;
            }
        } catch (Throwable ignore) {
        }
    }

    /** Сохранение настроек в config-файл (кэш при недоступной БД). */
    private static void saveToFile() {
        java.io.FileOutputStream fos = null;
        try {
            java.util.Properties props = new java.util.Properties();
            props.setProperty(KEY_IP, host);
            props.setProperty(KEY_PORT, port);
            props.setProperty(KEY_TOKEN, token);
            fos = new java.io.FileOutputStream("alert_server.config");
            props.store(new java.io.OutputStreamWriter(fos, "UTF-8"),
                    "Alert server (RoketBot) settings (cache of ServerList Type='Alert')");
        } catch (Throwable ignore) {
            // кэш не записался - не критично
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Exception ignore) {}
            }
        }
    }

    /** Текущие настройки для отображения/диагностики. */
    public static HashMap<String, String> settings() {
        HashMap<String, String> out = new HashMap<String, String>();
        out.put(KEY_IP, host);
        out.put(KEY_PORT, port);
        out.put("enabled", String.valueOf(enabled));
        return out;
    }

    /** Принудительная перезагрузка настроек при следующем обращении. */
    public static void reload() {
        synchronized (LOCK) {
            loaded = false;
            enabled = false;
        }
    }
}
