<%--
  ============================================================================
  Модуль «Синхронизация БД»: JSON-эндпоинт для страницы sync.jsp.

  GET:
    mode=log               - последние записи журналов db_sync_log (mySQL) и
                             db_mssql_sync_log (MSSQL); клиент отбирает новые
                             по ID (живой лог, опрос каждые 2 с);
    mode=status            - состояние серверов и таблиц синхронизации
                             (slave_servers_list, synctablesrq);
    mode=servers           - тест серверов MySQL (время чтения/записи).

  POST (только AccessLevel <= 1, как у старой страницы DB_SYNC.jsp):
    action=start_mysql     - запуск проверки и синхронизации mySQL в фоне
                             (Admin.DB.Sync.DB_Sync в отдельном потоке - HTTP
                             запрос не подвисает, в отличие от DB_Sync_Start);
    action=stop_mysql      - остановка синхронизации mySQL (slave_servers_list:
                             Sync=Stop, Work=0);
    action=start_mssql     - запуск синхронизации MSSQL; параметр table=all
                             (по умолчанию) или имя таблицы. Перед запуском
                             проверяется текущий статус (Status=Run -> пропуск):
                             исключается повторное создание пула потоков, как в
                             старых сервлетах SyncLotsData/SyncMSSQL;
    action=stop_mssql      - остановка (table=all или имя таблицы).

  Каждое действие пишет запись в соответствующий журнал (Loging.DB_LOG /
  Loging.MS_DB_LOG) с именем пользователя - она сразу видна в живом логе.
  ============================================================================
--%>
<%@page contentType="application/json;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="Admin.Servers.Servers"%>
<%@page import="Admin.DB.Read.GetElementsArray"%>
<%@page import="Admin.DB.Write.SaveIntoBase"%>
<%@page import="Admin.DB.Sync.DB_Sync"%>
<%@page import="Admin.DB.Sync.MSSQL.SyncLotTimer"%>
<%@page import="servlets.service.Loging"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.util.ArrayList"%>
<%@page import="java.util.Vector"%>
<%!
    private static String nv(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String jesc(Object o) {
        if (o == null) return "";
        String s = o.toString();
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
                        String h = Integer.toHexString((int) c);
                        while (h.length() < 4) h = "0" + h;
                        b.append("\\u").append(h);
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.toString();
    }

    /* укороченный Detail - в живой лог не тащим мегабайты */
    private static String cut(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + " … (усечено, всего " + s.length() + " симв.)";
    }

    /* последние записи одного журнала синхронизации (без обёртки ключа) */
    private static void appendLog(StringBuilder j, String table, HashMap control, int limit) {
        j.append("[");
        try {
            GetElementsArray t = new GetElementsArray("mySql", table, control);
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            usl.put("SortWay", "DESC");
            ArrayList log = t.GetArray(usl, null, 0, limit);
            for (int i = 0; i < log.size(); i++) {
                HashMap r = (HashMap) log.get(i);
                if (i > 0) j.append(",");
                j.append("{\"id\":").append(nv(r.get("ID")).length() > 0 ? nv(r.get("ID")) : "0")
                  .append(",\"time\":\"").append(jesc(nv(r.get("time"))))
                  .append("\",\"log\":\"").append(jesc(nv(r.get("log"))))
                  .append("\",\"detail\":\"").append(jesc(cut(nv(r.get("Detail")), 4000)))
                  .append("\"}");
            }
        } catch (Exception e) {
            j.append("{\"id\":0,\"time\":\"\",\"log\":\"Ошибка чтения журнала ").append(jesc(table))
              .append(": ").append(jesc(e.toString())).append("\",\"detail\":\"\"}");
        }
        j.append("]");
    }
%>
<%
    response.setHeader("Cache-Control", "no-store");

    User loginuser = (User) session.getAttribute("loginuser");
    boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);
    if (!authOk) {
        response.setStatus(401);
        out.print("{\"error\":\"unauthorized\"}");
        return;
    }
    boolean admin = (loginuser.getAccessLevel() <= 1);   // как DB_SYNC.jsp: управление только у админов

    String mode = nv(request.getParameter("mode"));
    String action = nv(request.getParameter("action"));

    /* ================================ GET ================================ */
    if (request.getMethod().equals("GET") && mode.length() > 0) {

        /* ---- живой лог: последние записи обоих журналов ---- */
        if (mode.equals("log")) {
            HashMap ctrlH = (HashMap) new Servers().getMYSQLServers().get("Control");
            if (ctrlH == null) {
                out.print("{\"error\":\"Контрольный сервер mySQL не найден (ServerList)\"}");
                return;
            }
            HashMap control = (HashMap) ctrlH.get("Server");
            StringBuilder j = new StringBuilder(16384);
            j.append("{\"mysql\":");
            appendLog(j, "db_sync_log", control, 100);
            j.append(",\"mssql\":");
            appendLog(j, "db_mssql_sync_log", control, 100);
            j.append("}");
            out.print(j.toString());
            return;
        }

        /* ---- статус: слейвы mySQL + таблицы MSSQL ---- */
        if (mode.equals("status")) {
            HashMap ctrlH = (HashMap) new Servers().getMYSQLServers().get("Control");
            if (ctrlH == null) {
                out.print("{\"error\":\"Контрольный сервер mySQL не найден (ServerList)\"}");
                return;
            }
            HashMap control = (HashMap) ctrlH.get("Server");
            StringBuilder j = new StringBuilder(16384);
            j.append("{\"who\":\"").append(jesc(loginuser.getFName() + " " + loginuser.getName())).append("\"");

            j.append(",\"slaves\":[");
            try {
                GetElementsArray t = new GetElementsArray("mySql", "slave_servers_list", control);
                ArrayList rows = t.GetArray(null, null, 0, 0);
                for (int i = 0; i < rows.size(); i++) {
                    HashMap r = (HashMap) rows.get(i);
                    if (i > 0) j.append(",");
                    j.append("{\"name\":\"").append(jesc(nv(r.get("Name"))))
                      .append("\",\"ip\":\"").append(jesc(nv(r.get("IP"))))
                      .append("\",\"sync\":\"").append(jesc(nv(r.get("Sync"))))
                      .append("\",\"work\":\"").append(jesc(nv(r.get("Work"))))
                      .append("\",\"timer\":\"").append(jesc(nv(r.get("Sync_Timer"))))
                      .append("\",\"start\":\"").append(jesc(nv(r.get("Start_Time"))))
                      .append("\"}");
                }
            } catch (Exception e) {
                j.append("{\"name\":\"Ошибка чтения slave_servers_list: ").append(jesc(e.toString()))
                  .append("\",\"ip\":\"\",\"sync\":\"\",\"work\":\"\",\"timer\":\"\",\"start\":\"\"}");
            }
            j.append("]");

            j.append(",\"tables\":[");
            ArrayList tableRows = new ArrayList();
            try {
                GetElementsArray t2 = new GetElementsArray("mySql", "synctablesrq", control);
                tableRows = t2.GetArray(null, null, 0, 0);
                for (int i = 0; i < tableRows.size(); i++) {
                    HashMap r = (HashMap) tableRows.get(i);
                    if (i > 0) j.append(",");
                    j.append("{\"name\":\"").append(jesc(nv(r.get("Name"))))
                      .append("\",\"timer\":\"").append(jesc(nv(r.get("Timer"))))
                      .append("\",\"status\":\"").append(jesc(nv(r.get("Status"))))
                      .append("\",\"work\":\"").append(jesc(nv(r.get("Work"))))
                      .append("\",\"syncStatus\":\"").append(jesc(nv(r.get("Sync_Status"))))
                      .append("\",\"syncType\":\"").append(jesc(nv(r.get("Sync_Type"))))
                      .append("\"}");
                }
            } catch (Exception e) {
                j.append("{\"name\":\"Ошибка чтения synctablesrq: ").append(jesc(e.toString()))
                  .append("\",\"timer\":\"\",\"status\":\"\",\"work\":\"\",\"syncStatus\":\"\",\"syncType\":\"\"}");
            }
            j.append("]}");
            out.print(j.toString());
            return;
        }

        /* ---- тест серверов MySQL (время чтения/записи) ---- */
        if (mode.equals("servers")) {
            HashMap serv = new Servers().getMYSQLServers();
            StringBuilder j = new StringBuilder(4096);
            j.append("{");
            HashMap main = (HashMap) serv.get("Main");
            if (main != null) {
                HashMap s = (HashMap) main.get("Server");
                j.append("\"main\":{\"ip\":\"").append(jesc(nv(s.get("IP"))))
                  .append("\",\"port\":\"").append(jesc(nv(s.get("Port"))))
                  .append("\",\"read\":\"").append(jesc(nv(main.get("ReadTime"))))
                  .append("\",\"write\":\"").append(jesc(nv(main.get("WriteTime")))).append("\"},");
            } else {
                j.append("\"main\":null,");
            }
            HashMap ctrl = (HashMap) serv.get("Control");
            if (ctrl != null) {
                HashMap s = (HashMap) ctrl.get("Server");
                j.append("\"control\":{\"ip\":\"").append(jesc(nv(s.get("IP"))))
                  .append("\",\"port\":\"").append(jesc(nv(s.get("Port"))))
                  .append("\",\"read\":\"").append(jesc(nv(ctrl.get("ReadTime"))))
                  .append("\",\"write\":\"").append(jesc(nv(ctrl.get("WriteTime")))).append("\"},");
            } else {
                j.append("\"control\":null,");
            }
            ArrayList slaves = (ArrayList) serv.get("Slave");
            j.append("\"slaves\":[");
            if (slaves != null) {
                for (int i = 0; i < slaves.size(); i++) {
                    HashMap sl = (HashMap) slaves.get(i);
                    HashMap s = (HashMap) sl.get("Server");
                    if (i > 0) j.append(",");
                    j.append("{\"ip\":\"").append(jesc(nv(s.get("IP"))))
                      .append("\",\"port\":\"").append(jesc(nv(s.get("Port"))))
                      .append("\",\"read\":\"").append(jesc(nv(sl.get("ReadTime"))))
                      .append("\",\"write\":\"").append(jesc(nv(sl.get("WriteTime")))).append("\"}");
                }
            }
            j.append("]}");
            out.print(j.toString());
            return;
        }

        out.print("{\"error\":\"unknown mode\"}");
        return;
    }

    /* ================================ POST: действия ================================ */
    if (request.getMethod().equals("POST")) {
        if (!admin) {
            response.setStatus(403);
            out.print("{\"ok\":false,\"message\":\"Недостаточно прав для управления синхронизацией (нужен уровень доступа 0-1)\"}");
            return;
        }
        String who = loginuser.getName();
        HashMap serv = new Servers().getMYSQLServers();
        HashMap mainH = (HashMap) serv.get("Main");
        HashMap ctrlH = (HashMap) serv.get("Control");
        if (mainH == null || ctrlH == null) {
            out.print("{\"ok\":false,\"message\":\"Основной или контрольный сервер mySQL не найден (ServerList) - выполнение команды невозможно\"}");
            return;
        }
        HashMap mainS = (HashMap) mainH.get("Server");
        HashMap control = (HashMap) ctrlH.get("Server");
        StringBuilder j = new StringBuilder(2048);

        /* ---- запуск синхронизации mySQL (в фоне) ---- */
        if (action.equals("start_mysql")) {
            Thread th = new Thread(new DB_Sync(true));
            th.setDaemon(true);
            th.start();
            Loging.DB_LOG(mainS, control, "Запуск синхронизации mySQL из web-интерфейса (" + who + ")",
                    "Команда выдана со страницы «Синхронизация БД». Проверка серверов и таблиц выполняется в фоне.");
            out.print("{\"ok\":true,\"message\":\"Проверка и синхронизация mySQL запущены в фоне — ход выполнения смотрите в живом логе\"}");
            return;
        }

        /* ---- остановка синхронизации mySQL ---- */
        if (action.equals("stop_mysql")) {
            try {
                SaveIntoBase st = new SaveIntoBase("mySql", "slave_servers_list", control);
                HashMap data = new HashMap();
                data.put("Sync", "Stop");
                data.put("Work", "0");
                st.UpdatePR(null, data, "control");
                Loging.DB_LOG(mainS, control, "Остановка синхронизации mySQL из web-интерфейса (" + who + ")",
                        "slave_servers_list: Sync=Stop, Work=0. Текущий цикл завершится, новые запускаться не будут.");
                out.print("{\"ok\":true,\"message\":\"Синхронизация mySQL останавливается (статус Sync=Stop установлен)\"}");
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Ошибка остановки mySQL: " + jesc(e.toString()) + "\"}");
            }
            return;
        }

        /* ---- запуск/остановка синхронизации MSSQL (все таблицы или одна) ---- */
        if (action.equals("start_mssql") || action.equals("stop_mssql")) {
            boolean start = action.equals("start_mssql");
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) tableParam = "all";
            ArrayList targets = new ArrayList();
            try {
                GetElementsArray t = new GetElementsArray("mySql", "synctablesrq", control);
                ArrayList rows = t.GetArray(null, null, 0, 0);
                for (int i = 0; i < rows.size(); i++) {
                    HashMap r = (HashMap) rows.get(i);
                    String nm = nv(r.get("Name"));
                    if (nm.length() > 0 && (tableParam.equals("all") || tableParam.equals(nm))) {
                        targets.add(nm);
                    }
                }
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Не удалось прочитать список таблиц (synctablesrq): " + jesc(e.toString()) + "\"}");
                return;
            }
            if (targets.isEmpty()) {
                out.print("{\"ok\":false,\"message\":\"Таблица не найдена в списке синхронизации" +
                        (tableParam.equals("all") ? " (synctablesrq пуст)" : ": " + jesc(tableParam)) + "\"}");
                return;
            }

            j.append("{\"ok\":true,\"results\":[");
            int started = 0, skipped = 0, stopped = 0, errors = 0;
            for (int i = 0; i < targets.size(); i++) {
                String name = (String) targets.get(i);
                String res;
                try {
                    GetElementsArray tg = new GetElementsArray("mySql", "synctablesrq", control);
                    HashMap usl = new HashMap();
                    usl.put("Name", name);
                    ArrayList rows = tg.GetArray(usl, null, 0, 1);
                    String status = "Stop";
                    if (!rows.isEmpty()) {
                        status = nv(((HashMap) rows.get(0)).get("Status"));
                    }
                    if (start) {
                        if (status.equals("Run")) {
                            res = "уже выполняется - пропущено (защита от повторного запуска)";
                            skipped++;
                        } else {
                            SyncLotTimer tm = new SyncLotTimer();
                            tm.RunTimer(name);
                            res = "запущено";
                            started++;
                            Loging.MS_DB_LOG(mainS, control, "Запуск синхронизации таблицы " + name + " (" + who + ")",
                                    "Команда выдана со страницы «Синхронизация БД».");
                        }
                    } else {
                        SaveIntoBase st = new SaveIntoBase("mySql", "synctablesrq", control);
                        HashMap usl2 = new HashMap();
                        usl2.put("Name", name);
                        HashMap data = new HashMap();
                        data.put("Status", "Stop");
                        data.put("Work", "false");
                        st.update(usl2, data);
                        res = "остановка: статус Stop установлен";
                        stopped++;
                        Loging.MS_DB_LOG(mainS, control, "Остановка синхронизации таблицы " + name + " (" + who + ")",
                                "Команда выдана со страницы «Синхронизация БД». Текущий цикл завершится, новые запускаться не будут.");
                    }
                } catch (Exception e) {
                    res = "ошибка: " + e.toString();
                    errors++;
                }
                if (i > 0) j.append(",");
                j.append("{\"table\":\"").append(jesc(name)).append("\",\"result\":\"").append(jesc(res)).append("\"}");
            }
            j.append("],\"message\":\"");
            if (start) {
                j.append("Запущено: ").append(started).append(", пропущено (уже работают): ").append(skipped)
                  .append(errors > 0 ? ", ошибок: " + errors : "").append("\"}");
            } else {
                j.append("Остановка выдана для ").append(stopped).append(" табл.")
                  .append(errors > 0 ? ", ошибок: " + errors : "").append("\"}");
            }
            out.print(j.toString());
            return;
        }

        response.setStatus(400);
        out.print("{\"ok\":false,\"message\":\"Неизвестное действие\"}");
        return;
    }

    out.print("{\"error\":\"bad request\"}");
%>
