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
            return; // alert-сервер не настроен - дублирование отключено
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
     * То же с записью обмена "запрос/ответ" для ЖИВОГО ЛОГА страницы проверки
     * (servercheck.jsp): exchange != null - в HashMap кладутся ключи
     * "request" ("POST http://IP:Port/alert" + тело JSON) и "response"
     * ("HTTP <код> <тело ответа>" либо текст исключения).
     * Токен в обмен НЕ пишется (секретное значение).
     *
     * @param exchange приёмник обмена (HashMap) или null - обмен не нужен
     * @return true - alert-сервер принял сообщение и ответил {"ok": true}
     */
    public static boolean sendTestAlert(String host, String port, String token, HashMap exchange) {
        if (testMode) {
            lastTestRequest = "Test|" + host + "|" + port;
            if (exchange != null) {
                exchange.put("request", "POST http://" + host + ":" + port + ALERT_PATH
                        + "  {\"level\":\"info\",\"source\":\"Тест доступности сервера Main\",...} (testMode)");
                exchange.put("response", "HTTP 200 {\"ok\":true} (testMode)");
            }
            return host != null && host.trim().length() > 0;
        }
        if (host == null || host.trim().length() == 0) {
            return false;
        }
        String p = (port == null || port.trim().length() == 0) ? "8085" : port.trim();
        return post("info", "Тест доступности сервера Main",
                "Проверка связи с alert-сервером " + host + ":" + p
                + " со страницы контроля серверов: сообщение доставлено, канал Rocket.Chat работает",
                "test", host.trim(), p, (token == null ? "" : token.trim()), ALERT_PATH, exchange);
    }

    /**
     * Отправка JSON {"level","source","text"} на путь /psi alert-сервера.
     * Ошибки не бросаются наружу: дублирование в чат не должно ломать приём
     * события - сбой пишется в консоль/журнал ошибок.
     * @return true - alert-сервер ответил {"ok": true}
     */
    private static boolean postPsi(String level, String source, String text) {
        synchronized (SEND_LOCK) {
            return post(level, source, text, "psi", host, port, token, PSI_PATH, null);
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
        return post(level, source, text, type, host, port, token, path, null);
    }

    /**
     * То же с записью обмена "запрос/ответ" (exchange != null) для живого
     * лога страницы проверки. При HTTP >= 400 тело ошибки читается с
     * getErrorStream() - в лог попадает причина сбоя бота (например
     * {"error":"bad token"}), а не пустая строка.
     *
     * @param exchange приёмник обмена (HashMap) или null
     * @return true - alert-сервер ответил {"ok": true}
     */
    private static boolean post(String level, String source, String text, String type,
            String host, String port, String token, String path, HashMap exchange) {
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
                exchange.put("request", "POST http://" + host + ":" + port + path + "  " + body);
            }
            con = (HttpURLConnection) url.openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(5000);
            con.setReadTimeout(10000);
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
                exchange.put("response", "HTTP " + code + (resp.length() > 0 ? " " + resp : " (пустой ответ)"));
            }
            boolean ok = code == 200 && resp.contains("\"ok\"") && resp.contains("true");
            if (!ok) {
                System.err.println("AlertSender: сообщение (" + type + ") не доставлено в Rocket.Chat ("
                        + code + " " + resp + ")");
            }
            return ok;
        } catch (Throwable t) {
            // alert-сервер недоступен - не влияет на основную обработку
            if (exchange != null) {
                exchange.put("response", "ОШИБКА: " + t);
            }
            System.err.println("AlertSender: ошибка доставки сообщения (" + type + ") в Rocket.Chat: " + t);
            return false;
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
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
            java.util.ArrayList rows = t.GetArray(usl, new java.util.ArrayList(), Integer.valueOf(0), Integer.valueOf(0));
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
            }
            enabled = false;
        } catch (Throwable t) {
            // нет соединения с БД или таблицы - остаёмся на config-файле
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
