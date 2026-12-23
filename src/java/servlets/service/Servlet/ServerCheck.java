/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools and Templates
 * and open the template file in the editor and open the database.
 */
package servlets.service.Servlet;

import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Vector;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import Login.User;
import servlets.service.AlertSender;
import servlets.service.GetElementsArray;

/**
 * Проверка доступности серверов (страница servercheck.jsp).
 *
 * Читает строки ServerList и проверяет каждый сервер по его типу:
 *   Aplication/Mail/Report/... - TCP-соединение IP:Port
 *     (для серверов приложений дополнительно HTTP GET /Main/ - живой Tomcat);
 *   mySql/MariaDB/MSSql       - JDBC-подключение и тестовый SELECT 1;
 *   Alert - TCP-порт + GET /health (живость, БЕЗ токена) + ТЕСТОВОЕ
 *     СООБЩЕНИЕ (AlertSender.sendTestAlert: POST /alert, при отказе общего
 *     канала HTTP 5xx - повтор POST /psi на канал ПСИ, которым на стенде
 *     идут рабочие отправки): строка Type='Alert' считается доступной,
 *     только если бот RoketBot принял сообщение ({\"ok\": true}); в details
 *     попадают причина и подсказка оператору (как у рабочих отправок
 *     P Mail Server), а не обобщённое «не доставлено».
 *
 * РЕЖИМЫ (параметр ID):
 *   без ID  - ПОСЛЕДОВАТЕЛЬНАЯ проверка всех строк ServerList:
 *             страница показывает живой лог по каждому серверу по мере
 *             выполнения, поэтому параллельные потоки убраны - порядок
 *             проверок в логе совпадает с порядком запросов страницы;
 *   ID=N    - проверка ОДНОГО сервера (кнопка «Проверить» в строке):
 *             та же логика проверок, ответ содержит один элемент.
 *
 * ЖИВОЙ ЛОГ: для каждой проверки собирается список шагов "запрос/ответ"
 * (поле log: массив строк) - какие подключения открывались, какие команды
 * отправлялись и что ответило удалённое устройство. Токены и пароли в лог
 * не пишутся.
 *
 * Ответ - JSON (без внешних библиотек, Java 1.7):
 * {"status":"ok","servers":[{"id","type","name","ip","port","online",
 *   "active","check":"ok|fail|skip","time":ms,"details":"...",
 *   "log":["...","..."]}]}
 *
 * Доступ: только администраторы (уровень доступа <= 1, как monitor.jsp);
 * при отсутствии прав ответ 403.
 */
public class ServerCheck extends HttpServlet {

    /** Таймаут TCP-соединения, мс. */
    private static final int TCP_TIMEOUT = 4000;
    /** Таймаут HTTP-проверки сервера приложений, мс. */
    private static final int HTTP_TIMEOUT = 6000;
    /** Путь приложения на сервере приложений (для HTTP-проверки). */
    private static final String CONTEXT_PATH = "/Main/";

    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        /* Доступ: только администраторы (уровень <= 1, как у monitor.jsp) */
        User loginUser = (User) request.getSession().getAttribute("loginuser");
        if (loginUser == null || loginUser.getName() == null
                || loginUser.getName().trim().length() == 0
                || loginUser.getAccessLevel() > 1) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        /* Режим: ID=N - проверка одного сервера (кнопка в строке),
           иначе - все строки ServerList последовательно */
        String onlyId = parseId(request.getParameter("ID"));
        /* Запрос в консоль сервера (catalina.out): видно, что именно пришло
           от страницы и с какими параметрами */
        System.err.println("[ServerCheck] запрос от " + request.getRemoteAddr()
                + ": GET ServerCheck" + (onlyId == null ? "" : "?ID=" + onlyId));

        ArrayList servers = new ArrayList();
        String dbError = null;
        try {
            GetElementsArray t = new GetElementsArray("mySql", "ServerList");
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            /* ВАЖНО: SortWay в usl НЕ класть! GetElementsHashMap строит WHERE из
               ВСЕХ ключей usl (кроме Sort) - "SortWay='ASC'" попадал в WHERE как
               несуществующая колонка и валил каждый запрос (некорректный ответ).
               Перегрузка без SortWay сортирует по умолчанию ASC. */
            if (onlyId != null) {
                usl.put("ID", onlyId);
            }
            Vector rows = t.GetElementsHashMap(usl, null, 0, 0);
            for (int i = 0; i < rows.size(); i++) {
                HashMap row = (HashMap) rows.get(i);
                /* Двойная страховка: точное совпадение ID с запрошенным
                   (фильтр GetElementsHashMap игнорирует значение "0" и вообще
                   не должен решать, какую строку проверяет страница) */
                if (onlyId != null && !onlyId.equals(parseId(nvl(row.get("ID"))))) {
                    continue;
                }
                HashMap srv = new HashMap();
                srv.put("id", nvl(row.get("ID")));
                srv.put("type", nvl(row.get("Type")));
                srv.put("name", nvl(row.get("Name")));
                srv.put("ip", nvl(row.get("IP")));
                srv.put("port", nvl(row.get("Port")));
                srv.put("online", nvl(row.get("Online")));
                srv.put("active", nvl(row.get("Active")));
                servers.add(srv);
            }
            if (onlyId != null && servers.isEmpty()) {
                dbError = "Строка ServerList #" + onlyId + " не найдена";
            }
        } catch (Exception ex) {
            dbError = String.valueOf(ex);
            /* в консоль сервера (catalina.out): какой запрос выполнялся и что упало */
            System.err.println("[ServerCheck] ID=" + (onlyId == null ? "все" : onlyId)
                    + ", ошибка чтения ServerList: " + ex);
        }

        /* ПОСЛЕДОВАТЕЛЬНАЯ проверка: живой лог страницы должен отражать
           порядок выполнения; ServerList маленький (десятки строк),
           каждый недоступный сервер ждёт не дольше своих таймаутов */
        for (int i = 0; i < servers.size(); i++) {
            HashMap srv = (HashMap) servers.get(i);
            try {
                checkServer(srv);
            } catch (Throwable t) {
                srv.put("check", "fail");
                srv.put("details", String.valueOf(t));
            }
        }

        /* JSON-ответ */
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        PrintWriter out = response.getWriter();
        try {
            StringBuilder sb = new StringBuilder(4096);
            sb.append("{\"status\":\"").append(dbError == null ? "ok" : "dberror").append("\"");
            if (dbError != null) {
                sb.append(",\"dberror\":\"").append(jsonEsc(dbError)).append("\"");
            }
            sb.append(",\"servers\":[");
            for (int i = 0; i < servers.size(); i++) {
                HashMap srv = (HashMap) servers.get(i);
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"id\":").append(jsonEsc((String) srv.get("id")))
                        .append(",\"type\":").append(jsonEsc((String) srv.get("type")))
                        .append(",\"name\":").append(jsonEsc((String) srv.get("name")))
                        .append(",\"ip\":").append(jsonEsc((String) srv.get("ip")))
                        .append(",\"port\":").append(jsonEsc((String) srv.get("port")))
                        .append(",\"online\":").append(jsonEsc((String) srv.get("online")))
                        .append(",\"active\":").append(jsonEsc((String) srv.get("active")))
                        .append(",\"check\":").append(jsonEsc((String) srv.get("check")))
                        .append(",\"time\":").append(String.valueOf(srv.get("time")))
                        .append(",\"details\":").append(jsonEsc((String) srv.get("details")))
                        .append(",\"log\":[");
                Vector log = (Vector) srv.get("log");
                if (log != null) {
                    for (int j = 0; j < log.size(); j++) {
                        if (j > 0) {
                            sb.append(',');
                        }
                        sb.append(jsonEsc((String) log.get(j)));
                    }
                }
                sb.append("]}");
            }
            sb.append("]}");
            out.print(sb.toString());
        } finally {
            out.close();
        }
    }

    /** Добавление строки в лог проверки сервера. */
    private void log(HashMap srv, String line) {
        Vector log = (Vector) srv.get("log");
        if (log == null) {
            log = new Vector();
            srv.put("log", log);
        }
        log.addElement(line);
    }

    /**
     * Проверка одного сервера по типу из ServerList.
     * Результат пишется в поля check (ok/fail/skip), time (мс), details,
     * log (Vector строк "запрос/ответ").
     */
    private void checkServer(HashMap srv) {
        String type = (String) srv.get("type");
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        String online = (String) srv.get("online");
        srv.put("time", "0");
        srv.put("details", "");
        log(srv, "== Проверка сервера #" + srv.get("id") + " [" + type + "] " + nvl(srv.get("name")));
        /* Offline-серверы (Online='0') не проверяются */
        if ("0".equals(online)) {
            srv.put("check", "skip");
            srv.put("details", "Online=0 - не проверяется");
            log(srv, "ЗАПРОС: строка ServerList Online=0 - проверка не выполняется");
            return;
        }
        if (ip.length() == 0) {
            srv.put("check", "skip");
            srv.put("details", "Не задан IP");
            log(srv, "ЗАПРОС: строка ServerList без IP - проверка не выполняется");
            return;
        }
        long t0 = System.currentTimeMillis();
        String typeLow = type.toLowerCase();
        try {
            if (typeLow.equals("alert")) {
                /* Alert-сервер: TCP-порт + ТЕСТОВОЕ СООБЩЕНИЕ (POST /alert) */
                checkAlert(srv);
            } else if (typeLow.equals("mysql") || typeLow.equals("mariadb") || typeLow.equals("mssql")) {
                /* Серверы БД: JDBC-подключение и тестовый SELECT */
                checkDatabase(srv, typeLow);
            } else {
                /* Прочие (Aplication, Mail, Report, ...): TCP-порт;
                   серверы приложений - дополнительно HTTP GET /Main/ */
                checkTcp(srv);
            }
        } catch (Throwable t) {
            srv.put("check", "fail");
            srv.put("details", String.valueOf(t));
            log(srv, "ОТВЕТ: ошибка проверки: " + t);
        }
        srv.put("time", String.valueOf(System.currentTimeMillis() - t0));
        log(srv, "== Готово за " + srv.get("time") + " мс: " + srv.get("check"));
    }

    /** TCP-подключение к IP:Port (Aplication/Mail/Report/прочие типы). */
    private void checkTcp(HashMap srv) throws IOException {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        if (port.length() == 0) {
            srv.put("check", "skip");
            srv.put("details", "Не задан Port");
            log(srv, "ЗАПРОС: строка ServerList без Port - проверка не выполняется");
            return;
        }
        log(srv, "ЗАПРОС: TCP connect " + ip + ":" + port + " (таймаут " + TCP_TIMEOUT + " мс)");
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ip, Integer.parseInt(port)), TCP_TIMEOUT);
            srv.put("check", "ok");
            srv.put("details", "TCP-порт " + ip + ":" + port + " открыт");
            log(srv, "ОТВЕТ: TCP-соединение установлено, порт " + ip + ":" + port + " открыт");
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (IOException ignored) { }
            }
        }
        /* Сервер приложений: дополнительно HTTP GET /Main/ (живой ли Tomcat и приложение) */
        if ("aplication".equals(((String) srv.get("type")).toLowerCase())) {
            checkAppHttp(srv);
        }
    }

    /**
     * HTTP-проверка сервера приложений: GET http://IP:Port/Main/.
     * Проверяется только факт ответа (код не важен - редирект на login
     * тоже означает, что Tomcat и приложение работают).
     */
    private void checkAppHttp(HashMap srv) {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        java.net.HttpURLConnection con = null;
        log(srv, "ЗАПРОС: HTTP GET http://" + ip + ":" + port + CONTEXT_PATH + " (таймаут " + HTTP_TIMEOUT + " мс)");
        try {
            java.net.URL url = new java.net.URL("http://" + ip + ":" + port + CONTEXT_PATH);
            con = (java.net.HttpURLConnection) url.openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(HTTP_TIMEOUT);
            con.setReadTimeout(HTTP_TIMEOUT);
            int code = con.getResponseCode();
            srv.put("check", "ok");
            srv.put("details", srv.get("details") + "; HTTP /Main/ ответил " + code);
            log(srv, "ОТВЕТ: HTTP " + code + " "
                    + (code >= 200 && code < 400 ? "приложение отвечает (редирект на вход - норма)" : con.getResponseMessage()));
        } catch (Throwable t) {
            /* TCP-порт открыт, но приложение не отвечает - считаем ошибкой */
            srv.put("check", "fail");
            srv.put("details", "TCP-порт открыт, но HTTP /Main/ недоступен: " + t);
            log(srv, "ОТВЕТ: HTTP-запрос не выполнен: " + t);
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
    }

    /**
     * Сервер БД (mySql/MariaDB/MSSql): JDBC-подключение через Server_Options
     * (логин/пароль/база из строки ServerList) и тестовый SELECT 1.
     * Пароль в лог не пишется.
     */
    private void checkDatabase(HashMap srv, String typeLow) {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        String type = (String) srv.get("type");
        Connection base = null;
        Statement st = null;
        ResultSet rs = null;
        try {
            /* Полная строка ServerList нужна Server_Options (Login, Password, Role, Driver) */
            HashMap row = findServerRow(srv);
            Admin.Servers.Server_Options opt = new Admin.Servers.Server_Options(type, row);
            Class.forName(opt.getDriver()).newInstance();
            java.util.Properties props = new java.util.Properties();
            props.setProperty("user", opt.getUser());
            props.setProperty("password", opt.getPassword());
            props.setProperty("connectTimeout", String.valueOf(TCP_TIMEOUT));
            String url = opt.getURL();
            if (url == null) {
                srv.put("check", "fail");
                srv.put("details", "Неизвестный тип сервера БД: " + type);
                log(srv, "ОТВЕТ: неизвестный тип сервера БД: " + type);
                return;
            }
            log(srv, "ЗАПРОС: JDBC connect " + url + " (пользователь " + opt.getUser()
                    + ", таймаут " + TCP_TIMEOUT + " мс)");
            base = java.sql.DriverManager.getConnection(url, props);
            st = base.createStatement();
            log(srv, "ЗАПРОС: SQL executeQuery(\"SELECT 1\")");
            rs = st.executeQuery("SELECT 1");
            srv.put("check", "ok");
            srv.put("details", "SQL-подключение " + ip + ":" + port + " выполнено, SELECT 1 OK");
            log(srv, "ОТВЕТ: подключение установлено, SELECT 1 выполнен");
        } catch (Throwable t) {
            srv.put("check", "fail");
            srv.put("details", "SQL-подключение " + ip + ":" + port + ": " + t);
            log(srv, "ОТВЕТ: ошибка SQL-подключения: " + t);
        } finally {
            try { if (rs != null) rs.close(); } catch (Exception ignored) { }
            try { if (st != null) st.close(); } catch (Exception ignored) { }
            try { if (base != null) base.close(); } catch (Exception ignored) { }
        }
    }

    /**
     * ALERT-СЕРВЕР: TCP-порт, GET-проба живости /health (токен не нужен),
     * затем ТЕСТОВОЕ СООБЩЕНИЕ AlertSender.sendTestAlert (POST /alert,
     * при отказе общего канала - повтор POST /psi на канал ПСИ, которым
     * на стенде идут рабочие отправки). Доступность = сообщение принято
     * ботом ({"ok": true}), а не просто открытый порт; в details попадает
     * причина и подсказка оператору, а не обобщённое «не доставлено».
     */
    private void checkAlert(HashMap srv) {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        /* Порт alert-сервера по умолчанию 8085 (ALERT_HTTP_PORT RoketBot) */
        if (port.length() == 0) {
            port = "8085";
        }
        String token = "";
        try {
            HashMap row = findServerRow(srv);
            Object login = row.get("Login");
            if (login != null) {
                token = login.toString().trim();
            }
        } catch (Exception ignored) {
            /* Login недоступен - проверяем без токена */
        }
        /* 1. TCP-порт alert-сервера */
        log(srv, "ЗАПРОС: TCP connect " + ip + ":" + port + " (таймаут " + TCP_TIMEOUT + " мс)");
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ip, Integer.parseInt(port)), TCP_TIMEOUT);
            log(srv, "ОТВЕТ: TCP-соединение установлено, порт " + ip + ":" + port + " открыт");
        } catch (Throwable t) {
            srv.put("check", "fail");
            srv.put("details", "TCP-порт " + ip + ":" + port + " недоступен: " + t
                    + " — проверьте, что alert-сервер запущен (python alert_server.py "
                    + "или кнопка «Alert-сервер» в веб-консоли бота) и порт открыт между машинами");
            log(srv, "ОТВЕТ: TCP-порт недоступен: " + t);
            log(srv, "ПОДСКАЗКА: GET http://" + ip + ":" + port + "/health в браузере — "
                    + "должен отвечать {\"ok\":true}; если браузер отвечает, а проверка нет — "
                    + "порт закрыт от сервера Main, но открыт от машины оператора");
            return;
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (IOException ignored) { }
            }
        }
        /* 2. GET-проба живости (как рабочие отправки P Mail Server, alerts.py:
           GET /health работает БЕЗ токена — «в браузере сервер виден» даже
           при неверном X-Alert-Token; любой HTTP-ответ = сервер жив) */
        probeAlertHttp(srv, ip, port);
        /* 3. Тестовое сообщение (POST /alert, при отказе — POST /psi через
           AlertSender): sendTestAlert пишет полный обмен «запрос/ответ»
           (request/response + request2/response2), причину и подсказку */
        HashMap exchange = new HashMap();
        boolean delivered = AlertSender.sendTestAlert(ip, port, token, exchange);
        Object req = exchange.get("request");
        Object resp = exchange.get("response");
        Object req2 = exchange.get("request2");
        Object resp2 = exchange.get("response2");
        if (req != null) {
            log(srv, "ЗАПРОС: " + req);
        }
        if (resp != null) {
            log(srv, "ОТВЕТ: " + resp);
        }
        if (req2 != null) {
            log(srv, "ЗАПРОС: [повтор на канал ПСИ] " + req2);
        }
        if (resp2 != null) {
            log(srv, "ОТВЕТ: " + resp2);
        }
        Object reason = exchange.get("reason");
        Object hint = exchange.get("hint");
        Object channel = exchange.get("channel");
        if (delivered) {
            srv.put("check", "ok");
            boolean viaPsi = "psi".equals(String.valueOf(channel));
            srv.put("details", "TCP-порт открыт; тестовое сообщение доставлено"
                    + (viaPsi ? " (" + reason + ")" : " в общий канал (ALERT_CHANNEL)"));
            if (hint != null) {
                log(srv, "ПОДСКАЗКА: " + hint);
            }
        } else {
            srv.put("check", "fail");
            srv.put("details", "TCP-порт открыт, но тестовое сообщение НЕ доставлено: "
                    + (reason == null ? "бот не ответил {\"ok\":true}" : reason)
                    + (hint == null ? "" : ". " + hint));
            if (hint != null) {
                log(srv, "ПОДСКАЗКА: " + hint);
            }
        }
    }

    /**
     * GET-проба живости alert-сервера: http://IP:Port/health (токен не
     * нужен — авторизация на POST). ЛЮБОЙ HTTP-ответ означает «бот жив»;
     * ошибка соединения — мёртв. Пишется в живой лог отдельным шагом:
     * видно, где именно рвётся цепочка (порт / HTTP / доставка в чат).
     */
    private void probeAlertHttp(HashMap srv, String ip, String port) {
        java.net.HttpURLConnection con = null;
        log(srv, "ЗАПРОС: HTTP GET http://" + ip + ":" + port + "/health "
                + "(живость HTTP-сервера бота, токен не нужен; таймаут " + HTTP_TIMEOUT + " мс)");
        try {
            java.net.URL url = new java.net.URL("http://" + ip + ":" + port + "/health");
            con = (java.net.HttpURLConnection) url.openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(HTTP_TIMEOUT);
            con.setReadTimeout(HTTP_TIMEOUT);
            int code = con.getResponseCode();
            log(srv, "ОТВЕТ: HTTP " + code + " — HTTP-сервер бота ЖИВ "
                    + "(дальше проверяется доставка сообщения: токен и канал)");
        } catch (Throwable t) {
            /* TCP-порт открыт, но HTTP не отвечает — бот не работает */
            log(srv, "ОТВЕТ: HTTP не отвечает: " + t
                    + " — TCP-порт открыт, но это не alert-сервер RoketBot");
            srv.put("check", "fail");
            srv.put("details", "TCP-порт открыт, но HTTP /health не отвечает: " + t
                    + " — возможно, на этом порту не alert-сервер RoketBot");
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
    }

    /** Повторное чтение полной строки ServerList (Login/Password/Role) по ID. */
    private HashMap findServerRow(HashMap srv) throws Exception {
        GetElementsArray t = new GetElementsArray("mySql", "ServerList");
        HashMap usl = new HashMap();
        usl.put("ID", (String) srv.get("id"));
        Vector rows = t.GetElementsHashMap(usl, null, 0, 0);
        if (rows.isEmpty()) {
            throw new IllegalStateException("Строка ServerList #" + srv.get("id") + " не найдена");
        }
        return (HashMap) rows.get(0);
    }

    /**
     * Разбор параметра ID: "8" -> "8" (номер строки ServerList для проверки
     * одного сервера), null/пусто/нечисловое/длиннее 10 цифр -> null (все).
     * Вынесен отдельно: тестируется юнит-тестом без контейнера.
     */
    static String parseId(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.length() == 0 || s.length() > 10) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        /* ведущие нули не влияют на номер ("08" = 8) */
        long v = 0;
        for (int i = 0; i < s.length(); i++) {
            v = v * 10 + (s.charAt(i) - '0');
        }
        return String.valueOf(v);
    }

    /** null -> "" (строковое значение поля). */
    private String nvl(Object value) {
        if (value == null) {
            return "";
        }
        String s = value.toString().trim();
        return s == null ? "" : s;
    }

    /** JSON-строка в кавычках с экранированием (без внешних библиотек). */
    private static String jsonEsc(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder b = new StringBuilder(s.length() + 8);
        b.append('"');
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
        b.append('"');
        return b.toString();
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        processRequest(request, response);
    }

    @Override
    public String getServletInfo() {
        return "Проверка доступности серверов из ServerList (TCP, SQL, тестовое сообщение на Alert) с живым логом";
    }
}
