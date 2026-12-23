/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools and Templates
 * and open the template file in the editor and open the database.
 */
package servlets.service.Servlet;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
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
 * Читает ВСЕ строки ServerList и проверяет каждый сервер по его типу:
 *   Aplication/Mail/Alert/Report/... - TCP-соединение IP:Port
 *     (для серверов приложений дополнительно HTTP GET /Main/ - живой Tomcat);
 *   mySql/MariaDB/MSSql              - JDBC-подключение и тестовый SELECT
 *     (SELECT 1 для MySQL/MariaDB, SELECT 1 для MSSQL);
 *   Mail                             - дополнительно к TCP SMTP-баннеру: доступность
 *     подтверждается TCP-подключением к порту из ServerList.
 *
 * ALERT-СЕРВЕР: при проверке на него ОТПРАВЛЯЕТСЯ ТЕСТОВОЕ СООБЩЕНИЕ
 * (AlertSender.sendTestAlert - POST /alert, общий канал ALERT_CHANNEL):
 * строка Type='Alert' считается доступной, только если alert-сервер реально
 * принял сообщение и ответил {"ok": true}. Так проверяется не только сетевая
 * доступность порта, но и работоспособность бота RoketBot/Rocket.Chat.
 *
 * Ответ - JSON (без внешних библиотек, Java 1.7):
 * {"status":"ok","servers":[{"id","type","name","ip","port","online",
 *   "active","check":"ok|fail|skip","time":ms,"details":"..."}]}
 *
 * Доступ: только администраторы (уровень доступа <= 1, как monitor.jsp);
 * при отсутствии прав ответ 403. Проверки выполняются синхронно -
 * ServerList маленький (десятки строк), время ответа ограничено таймаутами.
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

        ArrayList servers = new ArrayList();
        String dbError = null;
        try {
            GetElementsArray t = new GetElementsArray("mySql", "ServerList");
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            usl.put("SortWay", "ASC");
            java.util.Vector rows = t.GetElementsHashMap(usl, null, 0, 0);
            for (int i = 0; i < rows.size(); i++) {
                HashMap row = (HashMap) rows.get(i);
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
        } catch (Exception ex) {
            dbError = String.valueOf(ex);
        }

        /* Проверка всех серверов ПАРАЛЛЕЛЬНО (недоступный сервер не должен
           задерживать ответ страницы на N x timeout) */
        if (!servers.isEmpty()) {
            Thread[] workers = new Thread[servers.size()];
            for (int i = 0; i < servers.size(); i++) {
                final HashMap srv = (HashMap) servers.get(i);
                workers[i] = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            checkServer(srv);
                        } catch (Throwable t) {
                            srv.put("check", "fail");
                            srv.put("details", String.valueOf(t));
                        }
                    }
                }, "server-check-" + srv.get("id"));
                workers[i].start();
            }
            for (int i = 0; i < workers.length; i++) {
                try {
                    workers[i].join();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        /* JSON-ответ */
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        PrintWriter out = response.getWriter();
        try {
            StringBuilder sb = new StringBuilder(2048);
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
                        .append('}');
            }
            sb.append("]}");
            out.print(sb.toString());
        } finally {
            out.close();
        }
    }

    /**
     * Проверка одного сервера по типу из ServerList.
     * Результат пишется в поля check (ok/fail/skip), time (мс), details.
     */
    private void checkServer(HashMap srv) {
        String type = (String) srv.get("type");
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        String online = (String) srv.get("online");
        srv.put("time", "0");
        srv.put("details", "");
        /* Offline-серверы (Online='0') не проверяются */
        if ("0".equals(online)) {
            srv.put("check", "skip");
            srv.put("details", "Online=0 - не проверяется");
            return;
        }
        if (ip.length() == 0) {
            srv.put("check", "skip");
            srv.put("details", "Не задан IP");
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
        }
        srv.put("time", String.valueOf(System.currentTimeMillis() - t0));
    }

    /** TCP-подключение к IP:Port (Aplication/Mail/Report/прочие типы). */
    private void checkTcp(HashMap srv) throws IOException {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
        if (port.length() == 0) {
            srv.put("check", "skip");
            srv.put("details", "Не задан Port");
            return;
        }
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ip, Integer.parseInt(port)), TCP_TIMEOUT);
            srv.put("check", "ok");
            srv.put("details", "TCP-порт " + ip + ":" + port + " открыт");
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
        try {
            java.net.URL url = new java.net.URL("http://" + ip + ":" + port + CONTEXT_PATH);
            con = (java.net.HttpURLConnection) url.openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(HTTP_TIMEOUT);
            con.setReadTimeout(HTTP_TIMEOUT);
            int code = con.getResponseCode();
            srv.put("check", "ok");
            srv.put("details", srv.get("details") + "; HTTP /Main/ ответил " + code);
        } catch (Throwable t) {
            /* TCP-порт открыт, но приложение не отвечает - считаем ошибкой */
            srv.put("check", "fail");
            srv.put("details", "TCP-порт открыт, но HTTP /Main/ недоступен: " + t);
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
    }

    /**
     * Сервер БД (mySql/MariaDB/MSSql): JDBC-подключение через Server_Options
     * (логин/пароль/база из строки ServerList) и тестовый SELECT 1.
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
                return;
            }
            base = java.sql.DriverManager.getConnection(url, props);
            st = base.createStatement();
            rs = st.executeQuery("SELECT 1");
            srv.put("check", "ok");
            srv.put("details", "SQL-подключение " + ip + ":" + port + " выполнено, SELECT 1 OK");
        } catch (Throwable t) {
            srv.put("check", "fail");
            srv.put("details", "SQL-подключение " + ip + ":" + port + ": " + t);
        } finally {
            try { if (rs != null) rs.close(); } catch (Exception ignored) { }
            try { if (st != null) st.close(); } catch (Exception ignored) { }
            try { if (base != null) base.close(); } catch (Exception ignored) { }
        }
    }

    /**
     * ALERT-СЕРВЕР: TCP-порт, затем ТЕСТОВОЕ СООБЩЕНИЕ AlertSender.sendTestAlert
     * (POST /alert на общий канал ALERT_CHANNEL). Доступность = сообщение
     * принято ботом ({"ok": true}), а не просто открытый порт.
     */
    private void checkAlert(HashMap srv) {
        String ip = (String) srv.get("ip");
        String port = (String) srv.get("port");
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
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ip, Integer.parseInt(port)), TCP_TIMEOUT);
        } catch (Throwable t) {
            srv.put("check", "fail");
            srv.put("details", "TCP-порт " + ip + ":" + port + " недоступен: " + t);
            return;
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (IOException ignored) { }
            }
        }
        /* 2. Тестовое сообщение (POST /alert через AlertSender) */
        boolean delivered = AlertSender.sendTestAlert(ip, port, token);
        if (delivered) {
            srv.put("check", "ok");
            srv.put("details", "TCP-порт открыт; тестовое сообщение отправлено в Rocket.Chat (POST /alert)");
        } else {
            srv.put("check", "fail");
            srv.put("details", "TCP-порт открыт, но тестовое сообщение НЕ доставлено (бот не ответил {\"ok\":true})");
        }
    }

    /** Повторное чтение полной строки ServerList (Login/Password/Role) по ID. */
    private HashMap findServerRow(HashMap srv) throws Exception {
        GetElementsArray t = new GetElementsArray("mySql", "ServerList");
        HashMap usl = new HashMap();
        usl.put("ID", (String) srv.get("id"));
        java.util.Vector rows = t.GetElementsHashMap(usl, null, 0, 0);
        if (rows.isEmpty()) {
            throw new IllegalStateException("Строка ServerList #" + srv.get("id") + " не найдена");
        }
        return (HashMap) rows.get(0);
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
        return "Проверка доступности серверов из ServerList (TCP, SQL, тестовое сообщение на Alert)";
    }
}
