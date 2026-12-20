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
                             Проблемные строки (отличаются / нет копии) идут
                             первыми - при усечении выборки не пропадают.

  GET mode=progress       - текущий прогресс синхронизации (SyncProgress,
                             память JVM): по каждой таблице MSSQL отдельно и
                             по mySQL (проверка/репликация/текущая таблица) +
                             краткие сводки диагностик для строки статуса.

  POST action=clear_log       - очистка живого лога (SyncLogHub, память JVM);
                                журналы в БД не затрагиваются.
  POST action=save_table_settings - сохранение настроек таблицы синхронизации
                                MSSQL (synctablesrq): параметр table, timer
                                (минуты).
  POST action=save_mysql_settings - сохранение настроек резервного сервера
                                mySQL (slave_servers_list): ip, timer (часы),
                                start (время запуска HH:mm).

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

    /* ------------------------------------------------------------------
       Вызовы SyncProgress (новый класс итерации 3) выполняются через
       рефлексию: syncData.jsp компилируется и работает даже если на
       сервере обновлены только JSP-файлы, а классы не перекомпилированы.
       Пока класса SyncProgress нет в WEB-INF/classes, разделы прогресса и
       сводок возвращают пустые данные; остальной функционал (статус, лог,
       сравнение, диагностики) не затронут.
       ------------------------------------------------------------------ */
    private static ArrayList progressSnapshot(String channel) {
        try {
            Class cls = Class.forName("Admin.DB.Sync.SyncProgress");
            Object r = cls.getMethod("snapshot", String.class).invoke(null, channel);
            return (r instanceof ArrayList) ? (ArrayList) r : new ArrayList();
        } catch (Throwable t) {
            return new ArrayList();
        }
    }

    private static String progressNotice(String channel) {
        try {
            Class cls = Class.forName("Admin.DB.Sync.SyncProgress");
            Object r = cls.getMethod("getNotice", String.class).invoke(null, channel);
            return (r instanceof String) ? (String) r : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static HashMap progressChecks() {
        try {
            Class cls = Class.forName("Admin.DB.Sync.SyncProgress");
            Object r = cls.getMethod("snapshotChecks", new Class[0]).invoke(null);
            return (r instanceof HashMap) ? (HashMap) r : new HashMap();
        } catch (Throwable t) {
            return new HashMap();
        }
    }

    private static void progressCall(String method, Class[] sig, Object[] args) {
        try {
            Class cls = Class.forName("Admin.DB.Sync.SyncProgress");
            cls.getMethod(method, sig).invoke(null, args);
        } catch (Throwable t) {
            /* класс не развёрнут - краткие сводки недоступны до обновления классов */
        }
    }

    private static void progressPutNotice(String channel, String text) {
        progressCall("putNotice", new Class[]{String.class, String.class}, new Object[]{channel, text});
    }

    private static void progressPutCheck(String table, String brief, boolean ok) {
        progressCall("putCheck", new Class[]{String.class, String.class, boolean.class},
                new Object[]{table, brief, Boolean.valueOf(ok)});
    }

    private static void progressClearNotices() {
        progressCall("clearNotices", new Class[0], new Object[0]);
    }

    /* прогресс синхронизации одного канала (SyncProgress, память JVM) */
    private static String appendProgress(String channel) {
        StringBuilder j = new StringBuilder(1024);
        j.append("[");
        try {
            ArrayList recs = progressSnapshot(channel);
            for (int i = 0; i < recs.size(); i++) {
                HashMap r = (HashMap) recs.get(i);
                if (i > 0) j.append(",");
                j.append("{\"table\":\"").append(jesc(nv(r.get("table"))))
                  .append("\",\"percent\":").append(r.get("percent"))
                  .append(",\"stage\":\"").append(jesc(nv(r.get("stage"))))
                  .append("\",\"status\":\"").append(jesc(nv(r.get("status"))))
                  .append("\",\"error\":\"").append(jesc(nv(r.get("error"))))
                  .append("\",\"time\":\"").append(jesc(nv(r.get("time"))))
                  .append("\"}");
            }
        } catch (Exception e) {
            j.append("{\"table\":\"Ошибка чтения прогресса: ").append(jesc(e.toString()))
             .append("\",\"percent\":0,\"stage\":\"\",\"status\":\"error\",\"error\":\"\",\"time\":\"\"}");
        }
        j.append("]");
        return j.toString();
    }

    /* краткие сводки диагностик одного канала для строки статуса */
    private static String appendNotice(String channel) {
        String n = progressNotice(channel);
        return n == null ? "" : n;
    }

    /* краткие результаты проверки состояния по каждой таблице (test_mssql) */
    private static String appendChecks() {
        StringBuilder j = new StringBuilder(1024);
        j.append("{\"checks\":{");
        HashMap checks = progressChecks();
        Object time = checks.get("__time");
        boolean first = true;
        java.util.Iterator it = checks.keySet().iterator();
        while (it.hasNext()) {
            String k = (String) it.next();
            if (k.equals("__time")) continue;
            Object v = checks.get(k);
            String brief = "";
            String ok = "false";
            if (v instanceof HashMap) {
                brief = nv(((HashMap) v).get("brief"));
                ok = nv(((HashMap) v).get("ok"));
                if (ok.length() == 0) ok = "false";
            }
            if (!first) j.append(",");
            first = false;
            j.append("\"").append(jesc(k)).append("\":{\"brief\":\"").append(jesc(brief))
             .append("\",\"ok\":").append(ok).append("}");
        }
        j.append("},\"time\":\"").append(jesc(nv(time))).append("\"}");
        return j.toString();
    }

    /* общий статус mySQL одной строкой: серверы online по ролям + состояние репликации */
    private static String buildMysqlSummary(HashMap control) {
        try {
            int online = 0, masters = 0, ctrl = 0, slaves = 0;
            ArrayList all = Servers.listServers("mySql");
            for (int i = 0; i < all.size(); i++) {
                HashMap s = (HashMap) all.get(i);
                if (!"1".equals(nv(s.get("Online")))) continue;
                online++;
                String role = nv(s.get("Role"));
                if (role.equals("Master")) masters++;
                else if (role.equals("Control")) ctrl++;
                else if (role.equals("Slave")) slaves++;
            }
            int run = 0, work = 0, total = 0;
            try {
                GetElementsArray t = new GetElementsArray("mySql", "slave_servers_list", control);
                ArrayList rows = t.GetArray(null, null, 0, 0);
                total = rows.size();
                for (int i = 0; i < rows.size(); i++) {
                    HashMap r = (HashMap) rows.get(i);
                    if (nv(r.get("Sync")).equalsIgnoreCase("Run")) run++;
                    String w = nv(r.get("Work"));
                    if (w.equals("1") || w.equalsIgnoreCase("true")) work++;
                }
            } catch (Exception e) {
                return "mySQL: серверов online " + online + " (Master " + masters + ", Control " + ctrl + ", Slave " + slaves
                        + "); состояние репликации: " + e.getMessage();
            }
            String state = total == 0 ? "резервные серверы не настроены"
                    : (work > 0 ? "выполняется цикл" : (run > 0 ? "включена, ожидание таймера" : "остановлена"));
            return "mySQL: серверов online " + online + " (Master " + masters + ", Control " + ctrl + ", Slave " + slaves
                    + "); репликация: " + state + " (включена на " + run + " из " + total + ")";
        } catch (Exception e) {
            return "mySQL: не удалось получить статус - " + e.getMessage();
        }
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

            /* максимум строк в ответе - для страницы ручного контроля;
               проблемные строки (diff / нет копии) LotsCompare ставит первыми,
               поэтому при усечении они не пропадают */
            final int MAX_ROWS = 5000;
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
            j.append("]");

            /* общий статус mySQL одной строкой (репликация между серверами) */
            String mysqlSummary = buildMysqlSummary(control);
            j.append(",\"mysqlSummary\":\"").append(jesc(mysqlSummary)).append("\"");
            j.append("}");
            out.print(j.toString());
            return;
        }

        /* ---- прогресс синхронизации + краткие сводки (из памяти JVM) ---- */
        if (mode.equals("progress")) {
            StringBuilder j = new StringBuilder(4096);
            j.append("{\"mssql\":").append(appendProgress(SyncLogHub.MSSQL));
            j.append(",\"mysql\":").append(appendProgress(SyncLogHub.MYSQL));
            j.append(",\"notice\":{\"mysql\":\"").append(jesc(appendNotice(SyncLogHub.MYSQL)))
              .append("\",\"mssql\":\"").append(jesc(appendNotice(SyncLogHub.MSSQL))).append("\"}");
            j.append(",\"checks\":").append(appendChecks());
            j.append("}");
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

        /* ---- очистка живого лога (память JVM; журналы БД не трогаем) ---- */
        if (action.equals("clear_log")) {
            /* clear(String) есть и в старой версии класса - очистка работает
               при любом деплое; clearAll не используется напрямую */
            SyncLogHub.clear(SyncLogHub.MYSQL);
            SyncLogHub.clear(SyncLogHub.MSSQL);
            progressClearNotices();
            Loging.DB_LOG(mainS, control, "Очистка живого лога (" + who + ")",
                    "Буферы живого лога (SyncLogHub) очищены пользователем со страницы «Синхронизация БД». Постоянные журналы db_sync_log / db_mssql_sync_log не изменялись.");
            out.print("{\"ok\":true,\"message\":\"Живой лог очищен (постоянные журналы в БД сохранены)\"}");
            return;
        }

        /* ---- сохранение настроек таблицы синхронизации MSSQL (synctablesrq) ---- */
        if (action.equals("save_table_settings")) {
            String tableParam = nv(request.getParameter("table"));
            String timerParam = nv(request.getParameter("timer"));
            if (tableParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Не указана таблица\"}");
                return;
            }
            if (timerParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Не указан таймер\"}");
                return;
            }
            int timer;
            try {
                timer = Integer.parseInt(timerParam);
                if (timer < 1 || timer > 1440) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                out.print("{\"ok\":false,\"message\":\"Таймер должен быть целым числом минут от 1 до 1440\"}");
                return;
            }
            try {
                /* таблица должна существовать в synctablesrq */
                GetElementsArray tg = new GetElementsArray("mySql", "synctablesrq", control);
                HashMap uslChk = new HashMap();
                uslChk.put("Name", tableParam);
                if (tg.GetArray(uslChk, null, 0, 1).isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Таблица " + jesc(tableParam) + " не найдена в synctablesrq\"}");
                    return;
                }
                SaveIntoBase st = new SaveIntoBase("mySql", "synctablesrq", control);
                HashMap usl = new HashMap();
                usl.put("Name", tableParam);
                HashMap data = new HashMap();
                data.put("Timer", String.valueOf(timer));
                st.update(usl, data);
                Loging.MS_DB_LOG(mainS, control, "Изменение настроек таблицы " + tableParam + " (" + who + ")",
                        "synctablesrq: Timer=" + timer + " мин. Изменение выдано со страницы «Синхронизация БД».");
                out.print("{\"ok\":true,\"message\":\"Настройки таблицы " + jesc(tableParam) + " сохранены: таймер " + timer + " мин\"}");
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Ошибка записи настроек в synctablesrq: " + jesc(e.toString()) + "\"}");
            }
            return;
        }

        /* ---- сохранение настроек резервного сервера mySQL (slave_servers_list) ---- */
        if (action.equals("save_mysql_settings")) {
            String ipParam = nv(request.getParameter("ip"));
            String timerParam = nv(request.getParameter("timer"));
            String startParam = nv(request.getParameter("start"));
            if (ipParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Не указан сервер\"}");
                return;
            }
            if (timerParam.length() == 0 && startParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Нечего сохранять: укажите таймер или время запуска\"}");
                return;
            }
            try {
                int timer = -1;
                if (timerParam.length() > 0) {
                    try {
                        timer = Integer.parseInt(timerParam);
                        if (timer < 1 || timer > 720) throw new NumberFormatException();
                    } catch (NumberFormatException e) {
                        out.print("{\"ok\":false,\"message\":\"Таймер должен быть целым числом часов от 1 до 720\"}");
                        return;
                    }
                }
                if (startParam.length() > 0 && !startParam.matches("^([01]?[0-9]|2[0-3]):[0-5][0-9]$")) {
                    out.print("{\"ok\":false,\"message\":\"Время запуска должно быть в формате ЧЧ:мм (например 03:00)\"}");
                    return;
                }
                SaveIntoBase st = new SaveIntoBase("mySql", "slave_servers_list", control);
                HashMap usl = new HashMap();
                usl.put("IP", ipParam);
                HashMap data = new HashMap();
                if (timer > 0) data.put("Sync_Timer", String.valueOf(timer));
                if (startParam.length() > 0) data.put("Start_Time", startParam);
                st.update(usl, data);
                Loging.DB_LOG(mainS, control, "Изменение настроек резервного сервера " + ipParam + " (" + who + ")",
                        "slave_servers_list: " + (timer > 0 ? "Sync_Timer=" + timer + " ч. " : "")
                        + (startParam.length() > 0 ? "Start_Time=" + startParam : "") + ". Изменение выдано со страницы «Синхронизация БД».");
                out.print("{\"ok\":true,\"message\":\"Настройки сервера " + jesc(ipParam) + " сохранены\"}");
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Ошибка записи настроек в slave_servers_list: " + jesc(e.toString()) + "\"}");
            }
            return;
        }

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

        /* ---- проверки состояния MSSQL (в фоне, результаты в живом логе + строка статуса) ---- */
        if (action.equals("test_mssql")) {
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) tableParam = "all";
            final String fTable = tableParam;
            final String whoF = who;
            Thread th = new Thread(new Runnable() {
                public void run() {
                    SyncLogHub.log(SyncLogHub.MSSQL, "Запущены проверки состояния MSSQL (пользователь: " + whoF + ")");
                    HashMap names = SyncLots.getTableNamesMap();
                    ArrayList targets = new ArrayList();
                    java.util.Iterator itN = names.keySet().iterator();
                    while (itN.hasNext()) {
                        String nm = (String) itN.next();
                        if (fTable.equals("all") || fTable.equals(nm)) targets.add(nm);
                    }
                    int okCount = 0, problemCount = 0, checked = 0;
                    java.util.Iterator it = targets.iterator();
                    while (it.hasNext()) {
                        String table = (String) it.next();
                        checked++;
                        try {
                            MSSQLStateCheck check = new MSSQLStateCheck(table);
                            ArrayList results = check.runAllChecks();
                            int bad = 0;
                            StringBuilder badNames = new StringBuilder();
                            for (int i = 0; i < results.size(); i++) {
                                HashMap r = (HashMap) results.get(i);
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Проверка MSSQL] " + r.get("name") + ": " + r.get("status") + " - " + r.get("detail"));
                                if (!"OK".equals(r.get("status"))) {
                                    bad++;
                                    if (badNames.length() > 0) badNames.append(", ");
                                    badNames.append(nv(r.get("name")));
                                }
                            }
                            if (bad == 0) {
                                okCount++;
                                progressPutCheck(table, results.size() + " проверок - OK", true);
                            } else {
                                problemCount++;
                                progressPutCheck(table, bad + " из " + results.size() + ": " + badNames.toString(), false);
                            }
                            progressPutNotice(SyncLogHub.MSSQL, "Проверка MSSQL: таблиц проверено " + checked
                                    + " (" + targets.size() + "), без проблем " + okCount + ", с проблемами " + problemCount);
                        } catch (Exception e) {
                            problemCount++;
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Проверка MSSQL] ОШИБКА проверки " + table + ": " + e.toString());
                            progressPutCheck(table, "ошибка проверки: " + e.getMessage(), false);
                        }
                    }
                    progressPutNotice(SyncLogHub.MSSQL, "Проверка MSSQL завершена: таблиц " + checked
                            + ", без проблем " + okCount + ", с проблемами " + problemCount);
                    SyncLogHub.log(SyncLogHub.MSSQL, "Проверки состояния MSSQL завершены: таблиц " + checked
                            + ", без проблем " + okCount + ", с проблемами " + problemCount + " (сводка - в строке статуса)");
                }
            });
            th.setDaemon(true);
            th.start();
            Loging.MS_DB_LOG(mainS, control, "Запуск проверок состояния MSSQL из web-интерфейса (" + who + ")",
                    "Команда выдана со страницы «Синхронизация БД». Результаты выводятся в живой лог и кратко - в строку статуса (по каждой таблице).");
            out.print("{\"ok\":true,\"message\":\"Проверка состояния MSSQL запущена в фоне"
                    + (fTable.equals("all") ? " для всех таблиц" : " для таблицы " + jesc(fTable))
                    + " - результаты появятся в живом логе и кратко в строке статуса\"}");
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

        /* ---- скан дубликатов без удаления (в фоне, таблица или все) ---- */
        if (action.equals("check_dups")) {
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) tableParam = "LotRK";
            final String fTable = tableParam;
            final String whoF = who;
            Thread th = new Thread(new Runnable() {
                public void run() {
                    HashMap names = SyncLots.getTableNamesMap();
                    ArrayList targets = new ArrayList();
                    if (fTable.equals("all")) {
                        java.util.Iterator itN = names.keySet().iterator();
                        while (itN.hasNext()) targets.add(itN.next());
                    } else {
                        targets.add(fTable);
                    }
                    SyncLogHub.log(SyncLogHub.MSSQL, "Запущен скан дубликатов (" + (fTable.equals("all") ? "все таблицы" : fTable)
                            + ", пользователь: " + whoF + ", без удаления)");
                    StringBuilder summary = new StringBuilder();
                    java.util.Iterator it = targets.iterator();
                    while (it.hasNext()) {
                        String table = (String) it.next();
                        try {
                            MSSQLStateCheck check = new MSSQLStateCheck(table);
                            HashMap dup = check.scanDuplicates();
                            if (dup.containsKey("error")) {
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] ОШИБКА: " + dup.get("error"));
                                progressPutNotice(SyncLogHub.MSSQL, "Скан дубликатов " + table + ": ОШИБКА - " + dup.get("error"));
                            } else {
                                String line = table + ": mySQL " + dup.get("mysql_total") + " (мусор " + dup.get("mysql_junk")
                                        + ", дубл. " + dup.get("mysql_delete") + "), MSSQL " + dup.get("mssql_total")
                                        + " (мусор " + dup.get("mssql_junk") + ", дубл. " + dup.get("mssql_delete") + ")";
                                SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] " + line);
                                if (summary.length() > 0) summary.append(" · ");
                                summary.append(line);
                            }
                        } catch (Exception e) {
                            SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] ОШИБКА: " + e.toString());
                        }
                    }
                    if (summary.length() > 0) {
                        progressPutNotice(SyncLogHub.MSSQL, "Скан дубликатов (без удаления): " + summary.toString());
                        SyncLogHub.log(SyncLogHub.MSSQL, "[Дубликаты] Удаление выполняет сама синхронизация (LotsRK) - запустите её для очистки дубликатов");
                    }
                }
            });
            th.setDaemon(true);
            th.start();
            Loging.MS_DB_LOG(mainS, control, "Запуск скана дубликатов " + (fTable.equals("all") ? "всех таблиц" : fTable) + " из web-интерфейса (" + who + ")",
                    "Скан выполняется без удаления. Данные удаляются только при запуске синхронизации LotsRK.");
            out.print("{\"ok\":true,\"message\":\"Скан дубликатов " + jesc(fTable.equals("all") ? "всех таблиц" : fTable)
                    + " запущен в фоне - результаты в живом логе и кратко в строке статуса (без удаления)\"}");
            return;
        }

        response.setStatus(400);
        out.print("{\"ok\":false,\"message\":\"Неизвестное действие\"}");
        return;
    }

    out.print("{\"error\":\"bad request\"}");
%>
