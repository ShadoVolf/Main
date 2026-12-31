/*
 * Проект Main (портал НПК-2). Отправка сообщений и файлов в Rocket.Chat.
 */
package servlets.stats;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Минимальный клиент Rocket.Chat REST API (как RoketBot/rc_client.py):
 *   POST /api/v1/login                      — вход бота (userId + authToken);
 *   GET  /api/v1/users.info?username=...     — проверка логина получателя;
 *   POST /api/v1/im.create                   — личный чат с пользователем;
 *   POST /api/v1/chat.postMessage            — сообщение в чат;
 *   POST /api/v1/rooms.media/<room>          — загрузка файла (шаг 1);
 *   POST /api/v1/rooms.mediaConfirm/<room>/<file> — подтверждение (шаг 2, RC 6.10+/8.x).
 *
 * Настройки — ServerList, Type='RocketChat' (IP, Port, Login=бот, Password, Domain='https'|'http');
 * кэшируются на 60 с. Все вызовы — с таймаутами; ошибки — RocketChatException.
 */
public final class RocketChat {

    public static final class RocketChatException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public RocketChatException(String message) {
            super(message);
        }

        public RocketChatException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final long CONFIG_TTL_MS = 60000L;

    /** Конфигурация из ServerList. */
    public static final class Config {
        public String url;       // например https://rc.morion.com.ru
        public String botUser;
        public String botPassword;

        public boolean valid() {
            return url != null && url.length() > 0 && botUser != null && botUser.length() > 0
                    && botPassword != null && botPassword.length() > 0;
        }
    }

    private static volatile Config cached;
    private static volatile long cachedAt;
    private static final AtomicLong lastAttempt = new AtomicLong();

    /** Активный конфиг (ServerList, Type='RocketChat'); null — не настроен. */
    public static Config config() throws SQLException {
        long now = System.currentTimeMillis();
        if (cached != null && now - cachedAt < CONFIG_TTL_MS) {
            return cached;
        }
        if (now - lastAttempt.get() < 15000L) {
            return cached;     // не дёргаем БД чаще раза в 15 с при отсутствии строки
        }
        lastAttempt.set(now);
        try {
            List<Map<String, Object>> rows = Db.query("SELECT IP, Port, Login, Password, Domain"
                    + " FROM ServerList WHERE Type = 'RocketChat' AND Online = '1' AND Active = '1'"
                    + " ORDER BY ID ASC");
            if (rows.isEmpty()) {
                cached = null;
                cachedAt = now;
                return null;
            }
            Map<String, Object> row = rows.get(0);
            Config c = new Config();
            String ip = str(row.get("IP"));
            String port = str(row.get("Port"));
            String scheme = str(row.get("Domain"));
            if (scheme.length() == 0) {
                scheme = "443".equals(port) ? "https" : "http";
            }
            c.url = scheme + "://" + ip + (port.length() > 0 && !"443".equals(port) && !"80".equals(port)
                    ? ":" + port : "");
            c.url = c.url.replaceAll("/+$", "");
            c.botUser = str(row.get("Login"));
            c.botPassword = str(row.get("Password"));
            cached = c.valid() ? c : null;
            cachedAt = now;
            return cached;
        } catch (SQLException ex) {
            return cached;     // БД недоступна — используем прошлый конфиг, если был
        }
    }

    // ------------------------------------------------------------------ сессия

    private final Config cfg;
    private String userId;
    private String authToken;

    public RocketChat(Config cfg) {
        this.cfg = cfg;
        if (cfg == null || !cfg.valid()) {
            throw new RocketChatException("Rocket.Chat не настроен (ServerList, Type='RocketChat')");
        }
        login();
    }

    private void login() {
        HttpCall call = post("api/v1/login", null,
                form("user", cfg.botUser, "password", cfg.botPassword));
        String body = call.body;
        if (!call.ok() || body == null || !body.contains("\"success\"")) {
            throw new RocketChatException("login: HTTP " + call.status + ": " + cut(body));
        }
        this.userId = extract(body, "userId");
        this.authToken = extract(body, "authToken");
        if (userId == null || authToken == null) {
            throw new RocketChatException("login: нет userId/authToken в ответе: " + cut(body));
        }
    }

    /** Проверка логина пользователя Rocket.Chat (users.info). */
    public boolean userExists(String username) {
        HttpCall call = get("api/v1/users.info?username=" + urlEncode(username));
        return call.ok() && call.body != null && call.body.contains("\"success\"");
    }

    /** Личный чат с пользователем (im.create) -> room id. */
    public String dmRoomId(String username) {
        if (!userExists(username)) {
            throw new RocketChatException("пользователь Rocket.Chat не найден: " + username);
        }
        HttpCall call = post("api/v1/im.create", jsonHeaders(),
                json("{\"username\":" + jsonString(username) + "}"));
        String body = call.body;
        if (!call.ok() || body == null || !body.contains("\"success\"")) {
            throw new RocketChatException("im.create: HTTP " + call.status + ": " + cut(body));
        }
        String room = extract(body, "_id");
        if (room == null) {
            throw new RocketChatException("im.create: нет room._id: " + cut(body));
        }
        return room;
    }

    /** Сообщение в чат (chat.postMessage). */
    public void sendMessage(String roomId, String text) {
        HttpCall call = post("api/v1/chat.postMessage", jsonHeaders(),
                json("{\"roomId\":" + jsonString(roomId) + ",\"text\":" + jsonString(text) + "}"));
        if (!call.ok() || call.body == null || !call.body.contains("\"success\"")) {
            throw new RocketChatException("chat.postMessage: HTTP " + call.status + ": " + cut(call.body));
        }
    }

    /** Сообщение в канал по имени (без #). */
    public void sendToChannel(String channel, String text) {
        HttpCall call = post("api/v1/chat.postMessage", jsonHeaders(),
                json("{\"channel\":" + jsonString("#" + channel) + ",\"text\":" + jsonString(text) + "}"));
        if (!call.ok() || call.body == null || !call.body.contains("\"success\"")) {
            throw new RocketChatException("chat.postMessage: HTTP " + call.status + ": " + cut(call.body));
        }
    }

    /** Загрузка файла в чат: rooms.media + rooms.mediaConfirm (RC 6.10+/8.x). */
    public void uploadFile(String roomId, String fileName, String mime, byte[] data, String message) {
        String boundary = "----mainstats" + Long.toHexString(System.nanoTime());
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 512);
        try {
            write(out, "--" + boundary + "\r\n");
            write(out, "Content-Disposition: form-data; name=\"content\"\r\n\r\n");
            write(out, "{\"name\":" + jsonString(fileName) + ",\"type\":" + jsonString(mime)
                    + ",\"size\":" + data.length + "}\r\n");
            write(out, "--" + boundary + "\r\n");
            write(out, "Content-Disposition: form-data; name=\"file\"; filename=\""
                    + fileName.replace('"', '_') + "\"\r\n");
            write(out, "Content-Type: " + mime + "\r\n\r\n");
            out.write(data);
            write(out, "\r\n--" + boundary + "--\r\n");
        } catch (IOException ex) {
            throw new RocketChatException("rooms.media: сборка multipart: " + ex, ex);
        }
        HttpCall call = post("api/v1/rooms.media/" + roomId, multipartHeaders(boundary), out.toByteArray());
        String body = call.body;
        if (!call.ok() || body == null || !body.contains("\"success\"")) {
            throw new RocketChatException("rooms.media: HTTP " + call.status + ": " + cut(body));
        }
        String fileId = extract(body, "\"file\":{\"_id\":\"", '"');
        if (fileId == null) {
            fileId = extract(body, "_id");
        }
        if (fileId == null) {
            throw new RocketChatException("rooms.media: нет file._id: " + cut(body));
        }
        HttpCall confirm = post("api/v1/rooms.mediaConfirm/" + roomId + "/" + fileId, jsonHeaders(),
                json("{\"fileName\":" + jsonString(fileName)
                        + (message != null && message.length() > 0
                        ? ",\"msg\":" + jsonString(message) : "") + "}"));
        if (!confirm.ok() || confirm.body == null || !confirm.body.contains("\"success\"")) {
            throw new RocketChatException("rooms.mediaConfirm: HTTP " + confirm.status + ": "
                    + cut(confirm.body));
        }
    }

    /** Отправка текста пользователю (личный чат). */
    public void dm(String username, String text) {
        sendMessage(dmRoomId(username), text);
    }

    /** Отправка текста и файла пользователю (личный чат). */
    public void dmWithFile(String username, String text, String fileName, String mime, byte[] data) {
        String room = dmRoomId(username);
        if (text != null && text.length() > 0) {
            sendMessage(room, text);
        }
        uploadFile(room, fileName, mime, data, text == null ? "" : cut(text, 200));
    }

    // ------------------------------------------------------------------ HTTP

    private static final class HttpCall {
        int status;
        String body;
        java.io.ByteArrayOutputStream debug;

        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private HttpCall get(String path) {
        return http("GET", path, null, null, null);
    }

    private HttpCall post(String path, Map<String, String> headers, byte[] body) {
        return http("POST", path, headers, body, "application/x-www-form-urlencoded");
    }

    private HttpCall post(String path, Map<String, String> headers, String body) {
        return http("POST", path, headers, body == null ? null : body.getBytes(UTF8),
                "application/x-www-form-urlencoded");
    }

    private HttpCall http(String method, String path, Map<String, String> headers, byte[] body,
                          String defaultType) {
        HttpURLConnection con = null;
        try {
            URL url = new URL(cfg.url + "/" + path);
            con = (HttpURLConnection) url.openConnection();
            con.setConnectTimeout(CONNECT_TIMEOUT_MS);
            con.setReadTimeout(READ_TIMEOUT_MS);
            con.setRequestMethod(method);
            if (userId != null && authToken != null) {
                con.setRequestProperty("X-User-Id", userId);
                con.setRequestProperty("X-Auth-Token", authToken);
            }
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    con.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            if (body != null || "POST".equals(method)) {
                con.setDoOutput(true);
                if (con.getRequestProperty("Content-Type") == null && defaultType != null) {
                    con.setRequestProperty("Content-Type", defaultType);
                }
                con.setFixedLengthStreamingMode(body == null ? 0 : body.length);
                OutputStream os = con.getOutputStream();
                try {
                    if (body != null) {
                        os.write(body);
                    }
                    os.flush();
                } finally {
                    os.close();
                }
            }
            HttpCall call = new HttpCall();
            call.status = con.getResponseCode();
            call.body = readAll(con);
            return call;
        } catch (IOException ex) {
            throw new RocketChatException(path + ": сеть: " + ex, ex);
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
    }

    private static String readAll(HttpURLConnection con) throws IOException {
        InputStream in = con.getErrorStream();
        if (in == null) {
            in = con.getInputStream();
        }
        if (in == null) {
            return null;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), UTF8);
        } finally {
            in.close();
        }
    }

    private Map<String, String> jsonHeaders() {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", "application/json");
        return h;
    }

    private Map<String, String> multipartHeaders(String boundary) {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", "multipart/form-data; boundary=" + boundary);
        return h;
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static void write(ByteArrayOutputStream out, String s) {
        try {
            out.write(s.getBytes(UTF8));
        } catch (IOException ex) {
            throw new RocketChatException("multipart: " + ex, ex);
        }
    }

    private static String form(String... kv) {
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (i > 0) {
                sb.append('&');
            }
            sb.append(urlEncode(kv[i])).append('=').append(urlEncode(kv[i + 1]));
        }
        return sb.toString();
    }

    private static String json(String s) {
        return s == null ? null : new String(s.getBytes(UTF8), UTF8);
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException ex) {
            return s;
        }
    }

    /** JSON-строка (без экранирования не-ASCII — Rocket.Chat принимает UTF-8). */
    static String jsonString(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** Значение ключа из простого ответа Rocket.Chat: "userId":"AbC". */
    static String extract(String body, String key) {
        return extract(body, "\"" + key + "\":\"", '"');
    }

    static String extract(String body, String prefix, char quote) {
        if (body == null) {
            return null;
        }
        int i = body.indexOf(prefix);
        if (i < 0) {
            return null;
        }
        int start = i + prefix.length();
        int end = body.indexOf(quote, start);
        if (end < 0) {
            return null;
        }
        return body.substring(start, end);
    }

    private static String cut(String s) {
        return cut(s, 200);
    }

    static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String flat = s.replace('\n', ' ').replace('\r', ' ');
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** Диагностика конфигурации (для страницы заданий). */
    public static Map<String, Object> describe() throws SQLException {
        Config c = config();
        Map<String, Object> m = new HashMap<String, Object>();
        m.put("configured", Boolean.valueOf(c != null && c.valid()));
        if (c != null) {
            m.put("url", c.url);
            m.put("botUser", c.botUser);
        }
        return m;
    }
}
