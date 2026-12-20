<%--
  ============================================================================
  Модуль «Синхронизация БД»: JSON-эндпоинт для страницы sync.jsp.

  GET:
    mode=log               - последние записи журналов db_sync_log (mySQL) и
                             db_mssql_sync_log (MSSQL) + live-записи хода
                             выполнения из SyncLogHub (кольцевой буфер в
                             памяти JVM - записи появляются в момент
                             выполнения синхронизации, а не после её
                             завершения); клиент отбирает новые по ID;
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
    action=stop_mssql      - остановка (table=all или имя таблицы);
    action=test_mssql      - проверки состояния MSSQL (MSSQLStateCheck) в
                             фоне: соединение, таблицы, первичные ключи,
                             счетчики строк, недостающие колонки mySQL.
                             Результаты - в живой лог;
    action=check_columns   - проверка и ДОБАВЛЕНИЕ недостающих колонок в
                             таблицу mySQL по структуре MSSQL (только mySQL,
                             структура MSSQL не изменяется) - в фоне;
    action=check_dups      - СКАН дубликатов таблицы (mySQL и MSSQL) без
                             удаления: считает строки-дубликаты и мусорные
                             строки той же логикой (LotDedup), что и
                             синхронизация. Удаление выполняет сама
                             синхронизация LotsRK. Параметр table (LotRK и др.).

  GET mode=compare        - сравнительная таблица mySQL <-> MSSQL для ручного
                             контроля (LotRK): для каждой строки (ID + LotCode
                             + Lot + Numbers) ищется копия в MSSQL и
                             отмечается состояние: соответствует / отличается
                             (с перечнем отличий) / отсутствует в MSSQL /
                             отсутствует в mySQL (LotsCompare.compare).

  Каждое действие пишет запись в соответствующий журнал (Loging.DB_LOG /
  Loging.MS_DB_LOG) и в живой лог (SyncLogHub) с именем пользователя.
  ============================================================================
--%>
<%@page contentType="application/json;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="Admin.Servers.Servers"%>
<%@page import="Admin.DB.Read.GetElementsArray"%>
<%@page import="Admin.DB.Write.SaveIntoBase"%>
<%@page import="Admin.DB.Sync.DB_Sync"%>
<%@page import="Admin.DB.Sync.SyncLogHub"%>
<%@page import="Admin.DB.Sync.MSSQL.SyncLotTimer"%>
<%@page import="Admin.DB.Sync.MSSQL.SyncLots"%>
<%@page import="Admin.DB.Sync.MSSQL.LotsCompare"%>
<%@page import="Admin.DB.Sync.MSSQL.MSSQLStateCheck"%>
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

    /* live-записи одного канала SyncLogHub (ход выполнения синхронизации) */
    private static String appendLiveLog(String channel, long afterID, int limit) {
        StringBuilder j = new StringBuilder(2048);
        j.append("[");
        try {
            ArrayList recs = SyncLogHub.getLog(channel, afterID, limit);
            for (int i = 0; i < recs.size(); i++) {
                HashMap r = (HashMap) recs.get(i);
                if (i > 0) j.append(",");
                String level = nv(r.get("level"));
                if (level.length() == 0) level = "info";
                j.append("{\"id\":").append(((Long) r.get("id")).longValue())
                  .append(",\"time\":\"").append(jesc(nv(r.get("time"))))
                  .append("\",\"log\":\"").append(jesc(nv(r.get("log"))))
                  .append("\",\"level\":\"").append(jesc(level))
                  .append("\",\"detail\":\"\"}");
            }
        } catch (Exception e) {
            j.append("{\"id\":0,\"time\":\"\",\"log\":\"Ошибка чтения живого лога: ")
             .append(jesc(e.toString())).append("\",\"level\":\"info\",\"detail\":\"\"}");
        }
        j.append("]");
        return j.toString();
    }

    /* сравнительная таблица mySQL <-> MSSQL (ручной контроль, таблица LotRK) */
    private static String compareLotsJson() {
        StringBuilder j = new StringBuilder(65536);
        try {
            HashMap msNames = SyncLots.getTableNamesMap();
            String msTable = (String) msNames.get("LotRK");
            if (msTable == null) {
                return "{\"error\":\"Таблица LotRK не найдена в карте соответствия\"}";
            }
            GetElementsArray my = new GetElementsArray("mySql", "LotRK");
            GetElementsArray rq = new GetElementsArray("MSSql", msTable);
            ArrayList myData = my.GetArray(null, null, 0, 0);
            ArrayList rqData = rq.GetArray(null, null, 0, 0);
            HashMap cmp = LotsCompare.compare(myData, rqData);
            HashMap summary = (HashMap) cmp.get("summary");
            ArrayList rows = (ArrayList) cmp.get("rows");

            /* максимум строк в ответе - для страницы ручного контроля */
            final int MAX_ROWS = 2000;
            boolean truncated = rows.size() > MAX_ROWS;

            j.append("{\"table\":\"LotRK\",\"summary\":{")
              .append("\"mysql_total\":").append(summary.get("mysql_total"))
              .append(",\"mssql_total\":").append(summary.get("mssql_total"))
              .append(",\"match\":").append(summary.get("match"))
              .append(",\"diff\":").append(summary.get("diff"))
              .append(",\"only_mysql\":").append(summary.get("only_mysql"))
              .append(",\"only_mssql\":").append(summary.get("only_mssql"))
              .append("},\"truncated\":").append(truncated)
              .append(",\"shown\":").append(Math.min(rows.size(), MAX_ROWS))
              .append(",\"rows\":[");
            int n = Math.min(rows.size(), MAX_ROWS);
            for (int i = 0; i < n; i++) {
                HashMap r = (HashMap) rows.get(i);
                if (i > 0) j.append(",");
                j.append("{\"id\":\"").append(jesc(nv(r.get("id"))))
                  .append("\",\"lotcode\":\"").append(jesc(nv(r.get("lotcode"))))
                  .append("\",\"lot\":\"").append(jesc(nv(r.get("lot"))))
                  .append("\",\"numbers\":\"").append(jesc(nv(r.get("numbers"))))
                  .append("\",\"mscode\":\"").append(jesc(nv(r.get("mscode"))))
                  .append("\",\"mslotcode\":\"").append(jesc(nv(r.get("mslotcode"))))
                  .append("\",\"mslot\":\"").append(jesc(nv(r.get("mslot"))))
                  .append("\",\"msnumbers\":\"").append(jesc(nv(r.get("msnumbers"))))
                  .append("\",\"status\":\"").append(jesc(nv(r.get("status"))))
                  .append("\",\"diff\":\"").append(jesc(nv(r.get("diff"))))
                  .append("\"}");
            }
            j.append("]}");
        } catch (Exception e) {
            return "{\"error\":\"Ошибка построения сравнительной таблицы: " + jesc(e.toString()) + "\"}";
        }
        return j.toString();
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

        /* ---- живой лог: последние записи обоих журналов + live-записи ---- */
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
            // live-записи хода выполнения из памяти JVM (SyncLogHub):
            // появляются в момент выполнения синхронизации, id монотонные
            long liveMy = 0;
            long liveMs = 0;
            try {
                liveMy = Long.parseLong(nv(request.getParameter("live_my")));
            } catch (Exception e) {
                liveMy = 0;
            }
            try {
                liveMs = Long.parseLong(nv(request.getParameter("live_ms")));
            } catch (Exception e) {
                liveMs = 0;
            }
            j.append(",\"live\":{\"mysql\":").append(appendLiveLog(SyncLogHub.MYSQL, liveMy, 200));
            j.append(",\"mssql\":").append(appendLiveLog(SyncLogHub.MSSQL, liveMs, 200));
            j.append("}}");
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

        /* ---- сравнительная таблица mySQL <-> MSSQL (ручной контроль) ---- */
        if (mode.equals("compare")) {
            String table = nv(request.getParameter("table"));
            if (table.length() == 0) table = "LotRK";
            if (!table.equals("LotRK")) {
                out.print("{\"error\":\"Сравнение по составу партии (LotCode + ID + Lot + Numbers) реализовано для таблицы LotRK\"}");
                return;
            }
            out.print(compareLotsJson());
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

        /* ---- проверки состояния MSSQL (в фоне, результаты в живом логе) ---- */
        if (action.equals("test_mssql")) {
            final String whoF = who;
            Thread th = new Thread(new Runnable() {
                public void run() {
                    SyncLogHub.log(SyncLogHub.MSSQL, "Запущены проверки состояния MSSQL (пользователь: " + whoF + ")");
                    HashMap names = SyncLots.getTableNamesMap();
                    java.util.Iterator it = names.keySet().iterator();
                    while (it.hasNext()) {
                        String table = (String) it.next();
                        try {
                            MSSQLStateCheck check = new MSSQLStateCheck(table);
                            ArrayList results = check.runAllChecks();
                            for (int i = 0; i < results.size(); i++) {
                                HashMap r = (HashMap) results.get(i);
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Проверка MSSQL] " + r.get("name") + ": " + r.get("status") + " - " + r.get("detail"));
                            }
                        } catch (Exception e) {
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Проверка MSSQL] ОШИБКА проверки " + table + ": " + e.toString());
                        }
                    }
                    SyncLogHub.log(SyncLogHub.MSSQL, "Проверки состояния MSSQL завершены");
                }
            });
            th.setDaemon(true);
            th.start();
            Loging.MS_DB_LOG(mainS, control, "Запуск проверок состояния MSSQL из web-интерфейса (" + who + ")",
                    "Команда выдана со страницы «Синхронизация БД». Результаты выводятся в живой лог.");
            out.print("{\"ok\":true,\"message\":\"Проверки состояния MSSQL запущены в фоне - результаты появятся в живом логе\"}");
            return;
        }

        /* ---- добавление недостающих колонок в mySQL (в фоне) ---- */
        if (action.equals("check_columns")) {
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) tableParam = "all";
            ArrayList targets = new ArrayList();
            HashMap names = SyncLots.getTableNamesMap();
            java.util.Iterator itNames = names.keySet().iterator();
            while (itNames.hasNext()) {
                String nm = (String) itNames.next();
                if (tableParam.equals("all") || tableParam.equals(nm)) {
                    targets.add(nm);
                }
            }
            if (targets.isEmpty()) {
                out.print("{\"ok\":false,\"message\":\"Таблица не найдена в списке синхронизации: " + jesc(tableParam) + "\"}");
                return;
            }
            final ArrayList fTargets = targets;
            final String whoF = who;
            Thread th = new Thread(new Runnable() {
                public void run() {
                    SyncLogHub.log(SyncLogHub.MSSQL, "Запущена проверка недостающих колонок mySQL (пользователь: " + whoF + ")");
                    java.util.Iterator itT = fTargets.iterator();
                    while (itT.hasNext()) {
                        String table = (String) itT.next();
                        try {
                            SyncLots s = new SyncLots(table, "mySql", "MSSql", true);
                            ArrayList added = s.checkAndAddMissingColumns();
                            if (added.isEmpty()) {
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Колонки] " + table + ": все колонки MSSQL присутствуют в mySQL - изменений нет");
                            } else {
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Колонки] " + table + ": добавлено колонок - " + added.size());
                            }
                        } catch (Exception e) {
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Колонки] ОШИБКА " + table + ": " + e.toString());
                        }
                    }
                    SyncLogHub.log(SyncLogHub.MSSQL, "Проверка колонок завершена (структура MSSQL не изменялась)");
                }
            });
            th.setDaemon(true);
            th.start();
            Loging.MS_DB_LOG(mainS, control, "Запуск проверки/добавления колонок mySQL из web-интерфейса (" + who + ")",
                    "Команда выдана со страницы «Синхронизация БД». Недостающие колонки добавляются в mySQL по структуре MSSQL (ALTER TABLE ADD COLUMN). Структура MSSQL не изменяется.");
            out.print("{\"ok\":true,\"message\":\"Проверка колонок запущена в фоне - недостающие колонки будут добавлены в mySQL (MSSQL не изменяется). Результаты - в живом логе\"}");
            return;
        }

        /* ---- скан дубликатов без удаления (в фоне) ---- */
        if (action.equals("check_dups")) {
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) tableParam = "LotRK";
            final String fTable = tableParam;
            final String whoF = who;
            Thread th = new Thread(new Runnable() {
                public void run() {
                    SyncLogHub.log(SyncLogHub.MSSQL, "Запущен скан дубликатов таблицы " + fTable + " (пользователь: " + whoF + ", без удаления)");
                    try {
                        MSSQLStateCheck check = new MSSQLStateCheck(fTable);
                        HashMap dup = check.scanDuplicates();
                        if (dup.containsKey("error")) {
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] ОШИБКА: " + dup.get("error"));
                        } else {
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] " + fTable + ": mySQL всего " + dup.get("mysql_total")
                                    + ", под удаление " + dup.get("mysql_delete") + " (мусорных " + dup.get("mysql_junk")
                                    + "); MSSQL всего " + dup.get("mssql_total") + ", под удаление " + dup.get("mssql_delete")
                                    + " (мусорных " + dup.get("mssql_junk") + ")");
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] Удаление выполняет сама синхронизация (LotsRK) - запустите её для очистки дубликатов");
                        }
                    } catch (Exception e) {
                        SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] ОШИБКА: " + e.toString());
                    }
                }
            });
            th.setDaemon(true);
            th.start();
            Loging.MS_DB_LOG(mainS, control, "Запуск скана дубликатов " + tableParam + " из web-интерфейса (" + who + ")",
                    "Скан выполняется без удаления. Данные удаляются только при запуске синхронизации LotsRK.");
            out.print("{\"ok\":true,\"message\":\"Скан дубликатов " + jesc(tableParam) + " запущен в фоне - результаты в живом логе (без удаления)\"}");
            return;
        }

        response.setStatus(400);
        out.print("{\"ok\":false,\"message\":\"Неизвестное действие\"}");
        return;
    }

    out.print("{\"error\":\"bad request\"}");
%>
