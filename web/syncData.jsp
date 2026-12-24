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
                             фоне: соединение, таблицы, счетчики строк,
                             недостающие колонки mySQL, соответствие данных
                             колонки «Извещение» (MSSQL -> mySQL). Проверки
                             структуры (ключи, индексы) НЕ выполняются -
                             структура MSSQL не подлежит изменению.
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

  POST action=clear_log       - очистка журнала: буферы SyncLogHub (память
                                JVM) + метка очистки постоянных журналов БД
                                (записи db_sync_log/db_mssql_sync_log с
                                ID <= метки скрываются из панели; сами
                                таблицы журналов в БД не изменяются).
  POST action=save_table_settings - сохранение настроек таблицы синхронизации
                                MSSQL (synctablesrq): параметр table, timer
                                (минуты).
  POST action=save_mysql_table - настройки таблицы репликации mySQL
                                (bd_sync_tables): table и один или несколько
                                параметров - sync (0/1), syncType (FULL,
                                AddRows, AddRowsIndex, BLOB, Record,
                                RecordIndex - метод запускается по SyncType в
                                DB_SYNC_SERVER), force (0/1 - принудительная
                                синхронизация при следующем проходе).
  POST action=force_mysql_sync - принудительная синхронизация таблицы mySQL
                                при следующем проходе репликации
                                (bd_sync_tables.Force=1): параметр table.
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
<%@page import="Admin.DB.Sync.SyncProgress"%>
<%@page import="Admin.DB.Sync.MSSQL.SyncLotTimer"%>
<%@page import="Admin.DB.Sync.MSSQL.SyncLots"%>
<%@page import="Admin.DB.Sync.MSSQL.LotsCompare"%>
<%@page import="Admin.DB.Sync.MSSQL.MSSQLStateCheck"%>
<%@page import="Admin.DB.BDService"%>
<%@page import="Admin.Servers.ServerDate"%>
<%@page import="servlets.Options.NPK2ServerConstants"%>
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

    /* краткое описание статуса таблицы на сервере: "IP 100%" или "" */
    private static String serverBrief(String ip, String status) {
        if (ip == null || ip.length() == 0) return "";
        String s = status == null || status.length() == 0 ? "?" : status;
        return ip + " " + s + "%";
    }

    /* ------------------------------------------------------------------
       Расположение управляющих таблиц на контрольном сервере. Управляющие
       таблицы (slave_servers_list, synctablesrq, bd_sync_tables, журналы)
       должны лежать в БД control, но на практике встречаются в другом
       регистре или в другой БД того же сервера - тогда чтение по имени
       из роли падало "Table 'control.slave_servers_list' doesn't exist"
       (1146), хотя таблица существует и доступна (пользователь видит её
       в другой БД). Поиск выполняет BDService.resolveTableLocation:
       1) SHOW TABLES текущей БД без учета регистра (прежнее поведение
          удаленного отсюда метода realTableName);
       2) information_schema.TABLES по всем доступным БД того же сервера
          (кроме системных), предпочтение текущей БД.
       Если таблицы нет нигде на сервере - SQLException с диагностикой
       поиска (где искали, какие ошибки), вместо голой ошибки 1146.
       ------------------------------------------------------------------ */
    private static GetElementsArray controlReader(String wanted, HashMap control) throws java.sql.SQLException {
        StringBuilder diag = new StringBuilder();
        BDService.TableLocation loc = BDService.resolveTableLocation(wanted, control, diag);
        if (loc == null) {
            throw new java.sql.SQLException("таблица " + wanted + " не найдена на контрольном сервере: " + diag.toString());
        }
        return new GetElementsArray("mySql", loc.table, loc.server);
    }

    /* то же для записи (SaveIntoBase): сохранение настроек должно идти в ту
       же таблицу, которую читают страница и цикл репликации */
    private static SaveIntoBase controlWriter(String wanted, HashMap control) throws java.sql.SQLException {
        StringBuilder diag = new StringBuilder();
        BDService.TableLocation loc = BDService.resolveTableLocation(wanted, control, diag);
        if (loc == null) {
            throw new java.sql.SQLException("таблица " + wanted + " не найдена на контрольном сервере: " + diag.toString());
        }
        return new SaveIntoBase("mySql", loc.table, loc.server);
    }

    /* MAX(ID) постоянного журнала БД (0 - журнал пуст/недоступен).
       Используется как метка очистки для кнопки «Очистить журнал». */
    private static long maxLogID(String table, HashMap control) {
        try {
            GetElementsArray t = controlReader(table, control);
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            usl.put("SortWay", "DESC");
            ArrayList rows = t.GetArray(usl, null, 0, 1);
            if (!rows.isEmpty()) {
                HashMap r = (HashMap) rows.get(0);
                return Long.parseLong(nv(r.get("ID")));
            }
        } catch (Exception e) {
            /* журнал недоступен - метка не ставится */
        }
        return 0;
    }

    /* последние записи одного журнала синхронизации (без обёртки ключа).
       afterId - метка очистки: записи с ID <= afterId не отдаются
       (панель журнала пустеет после «Очистить»; сами таблицы БД не
       изменяются, новые записи с ID > метки продолжают поступать). */
    private static void appendLog(StringBuilder j, String table, HashMap control, int limit, long afterId) {
        j.append("[");
        try {
            GetElementsArray t = controlReader(table, control);
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            usl.put("SortWay", "DESC");
            ArrayList log = t.GetArray(usl, null, 0, limit);
            boolean first = true;
            for (int i = 0; i < log.size(); i++) {
                HashMap r = (HashMap) log.get(i);
                long id;
                try {
                    id = Long.parseLong(nv(r.get("ID")));
                } catch (NumberFormatException ex) {
                    id = 0;
                }
                if (id <= afterId) {
                    continue; /* записи до метки очистки скрыты */
                }
                if (!first) j.append(",");
                first = false;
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

    /* контрольный сервер mySQL (ЛЁГКОЕ чтение). ИСПРАВЛЕНО: раньше mode=status
       и mode=log вызывали getMYSQLServers(), который для КАЖДОГО сервера
       выполняет тест скорости чтения/записи (запись в таблицу test) - при
       опросе каждые 5 секунд это лишняя нагрузка и задержки. Позже выбор был
       сведен к ПЕРВОЙ строке Role=Control из ServerList - при строке Control,
       указывающей на резервный сервер (D-0215), страница читала журналы и
       настройки с него: "таблица db_sync_log не найдена на контрольном
       сервере D-0215", хотя весь контроль синхронизации ведется на ОСНОВНОМ
       сервере, куда пишут движки. Теперь выбор ЕДИНЫЙ со всеми движками:
       Servers.getControlServerLight() - строка с фактическими управляющими
       таблицами (основной сервер приоритетнее), см. docs/db_sync_changes.md
       раздел 33. Тесты скорости остаются в mode=servers (кнопка
       «Проверить серверы»). */
    private static HashMap controlServerLight() {
        try {
            return Servers.getControlServerLight();
        } catch (Throwable t) {
            /* список серверов недоступен */
        }
        return null;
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
                GetElementsArray t = controlReader("slave_servers_list", control);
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
            /* ЛЁГКОЕ чтение контрольного сервера: без тестов скорости
               (getMYSQLServers тестировал каждый сервер при каждом опросе) */
            HashMap control = controlServerLight();
            if (control == null) {
                out.print("{\"error\":\"Контрольный сервер mySQL не найден (ServerList)\"}");
                return;
            }
            StringBuilder j = new StringBuilder(16384);
            j.append("{\"mysql\":");
            appendLog(j, "db_sync_log", control, 100, SyncLogHub.getDbMark(SyncLogHub.MYSQL));
            j.append(",\"mssql\":");
            appendLog(j, "db_mssql_sync_log", control, 100, SyncLogHub.getDbMark(SyncLogHub.MSSQL));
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
            /* ЛЁГКОЕ чтение контрольного сервера: без тестов скорости
               (getMYSQLServers тестировал каждый сервер при каждом опросе
               каждые 5 секунд - статус не успевал загружаться) */
            HashMap control = controlServerLight();
            if (control == null) {
                out.print("{\"error\":\"Контрольный сервер mySQL не найден (ServerList)\"}");
                return;
            }
            StringBuilder j = new StringBuilder(16384);
            j.append("{\"who\":\"").append(jesc(loginuser.getFName() + " " + loginuser.getName())).append("\"");

            j.append(",\"slaves\":[");
            try {
                GetElementsArray t = controlReader("slave_servers_list", control);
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
                /* реальное имя таблицы (регистр важен на Linux-MySQL):
                   раньше при ошибке чтения весь список таблиц превращался
                   в одну строку с ошибкой - "таблицы свёрнуты в строку" */
                GetElementsArray t2 = controlReader("synctablesrq", control);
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

            /* таблицы репликации mySQL (bd_sync_tables) - управление Sync/Force/SyncType */
            j.append(",\"mytables\":[");
            try {
                GetElementsArray t3 = controlReader("bd_sync_tables", control);
                HashMap uslMy = new HashMap();
                uslMy.put("Sort", "ID");
                ArrayList myRows = t3.GetArray(uslMy, null, 0, 0);
                for (int i = 0; i < myRows.size(); i++) {
                    HashMap r = (HashMap) myRows.get(i);
                    if (i > 0) j.append(",");
                    j.append("{\"name\":\"").append(jesc(nv(r.get("Table_Name"))))
                      .append("\",\"sync\":\"").append(jesc(nv(r.get("Sync"))))
                      .append("\",\"work\":\"").append(jesc(nv(r.get("Work"))))
                      .append("\",\"syncType\":\"").append(jesc(nv(r.get("SyncType"))))
                      .append("\",\"rowCount\":\"").append(jesc(nv(r.get("Row_Count"))))
                      .append("\",\"force\":\"").append(jesc(nv(r.get("Force"))))
                      .append("\",\"s1\":\"").append(jesc(serverBrief(nv(r.get("Server1_Name")), nv(r.get("Server1_Sync_Status")))))
                      .append("\",\"s2\":\"").append(jesc(serverBrief(nv(r.get("Server2_Name")), nv(r.get("Server2_Sync_Status")))))
                      .append("\",\"s3\":\"").append(jesc(serverBrief(nv(r.get("Server3_Name")), nv(r.get("Server3_Sync_Status")))))
                      .append("\"}");
                }
            } catch (Exception e) {
                j.append("{\"name\":\"Ошибка чтения bd_sync_tables: ").append(jesc(e.toString())).append("\"}");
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

        /* ---- ПРОВЕРКА СТАТУСА СИНХРОНИЗАЦИИ mySQL (кнопка «Проверка статуса mySQL»):
              живой пересчёт статуса по каждой таблице (BDService.TestTable - тот же
              метод, что использует цикл репликации DB_SYNC_SERVER, но БЕЗ запуска
              синхронизации). Результат - по каждой таблице: тип, число строк,
              время изменения на основном сервере, статус % и время последней
              синхронизации по каждому резервному серверу. Ничего не изменяет,
              кроме штатного обновления bd_sync_tables внутри TestTable. ---- */
        if (mode.equals("status_check")) {
            StringBuilder j = new StringBuilder(16384);
            /* лёгкое чтение серверов (без тестов скорости чтения/записи) */
            ArrayList servList = Servers.listServers("mySql");
            HashMap mainS = null, control = null;
            ArrayList slaveList = new ArrayList();
            for (int i = 0; i < servList.size(); i++) {
                HashMap s = (HashMap) servList.get(i);
                if (!"1".equals(nv(s.get("Online")))) continue;
                String role = nv(s.get("Role"));
                if (role.equals("Master") && mainS == null) mainS = s;
                else if (role.equals("Control") && control == null) control = s;
                else if (role.equals("Slave")) slaveList.add(s);
            }
            if (mainS == null || control == null) {
                out.print("{\"error\":\"Основной или контрольный сервер mySQL не найден (ServerList) - проверка статуса невозможна\"}");
                return;
            }
            j.append("{\"main\":{\"ip\":\"").append(jesc(nv(mainS.get("IP"))))
              .append("\",\"port\":\"").append(jesc(nv(mainS.get("Port")))).append("\"}");
            j.append(",\"control\":{\"ip\":\"").append(jesc(nv(control.get("IP"))))
              .append("\",\"port\":\"").append(jesc(nv(control.get("Port")))).append("\"}");
            /* резервные серверы проверки */
            j.append(",\"slaves\":[");
            for (int i = 0; i < slaveList.size(); i++) {
                HashMap s = (HashMap) slaveList.get(i);
                if (i > 0) j.append(",");
                j.append("{\"ip\":\"").append(jesc(nv(s.get("IP"))))
                  .append("\",\"port\":\"").append(jesc(nv(s.get("Port")))).append("\"}");
            }
            j.append("]");
            /* ДОБАВЛЕНО (22.12.2026, по требованию): список таблиц для проверки -
               НЕ ТОЛЬКО сохраненные в bd_sync_tables, а ВСЕ таблицы структуры БД
               основного сервера. Таблицы из структуры, отсутствующие в
               bd_sync_tables, регистрируются TestTable (с ПОЛНОЙ синхронизацией
               FULL) и отображаются в общем списке. Сохраненные таблицы, которых
               нет в структуре, тоже показываются - с пометкой «нет на основном
               сервере». Раньше страница проверки видела только таблицы из
               bd_sync_tables - новые таблицы структуры БД оставались
               незамеченными и никогда не синхронизировались. */
            j.append(",\"tables\":[");
            BDService db = new BDService("mySql");
            /* ДОБАВЛЕНО (22.12.2026, по требованию): перед проверкой закрепляем
               колонки Server1..Server3 в bd_sync_tables за активными серверами
               сканирования (серверы из списка slave_servers_list); если в строке
               серверов БОЛЬШЕ, чем активных (сервер убран/недоступен), - данные
               лишних колонок СТИРАЮТСЯ. Без этого TestTable не находил сервер
               по номеру колонки, и результаты проверки (в т.ч. для СЕРВЕРА 1)
               не сохранялись в bd_sync_tables */
            try {
                db.normalizeServerColumns(control, slaveList);
            } catch (Throwable exNorm) {
                SyncProgress.error(SyncLogHub.MYSQL, "проверка статуса",
                        "закрепление колонок серверов bd_sync_tables: " + exNorm.toString());
            }
            ArrayList structTables = new ArrayList();
            try {
                structTables = db.getTablesNames(mainS);
            } catch (Exception e) {
                /* структура недоступна - проверяем хотя бы сохраненный список */
                SyncProgress.error(SyncLogHub.MYSQL, "проверка статуса",
                        "чтение структуры БД основного сервера: " + e.toString());
            }
            ArrayList tableRows = new ArrayList();
            try {
                GetElementsArray t = controlReader("bd_sync_tables", control);
                HashMap usl = new HashMap();
                usl.put("Sort", "ID");
                tableRows = t.GetArray(usl, null, 0, 0);
            } catch (Exception e) {
                /* ДОБАВЛЕНО: сбой чтения списка таблиц фиксируется в прогрессе -
                   раньше окно проверки просто показывало ошибку без следов в панели */
                SyncProgress.error(SyncLogHub.MYSQL, "проверка статуса", e.toString());
                j.append("{\"name\":\"Ошибка чтения bd_sync_tables: ").append(jesc(e.toString())).append("\"}");
                j.append("]},\"time\":\"").append(jesc(ServerDate.getDB_STR())).append("\"}");
                out.print(j.toString());
                return;
            }
            /* карта сохраненных таблиц по имени (без учета регистра) */
            HashMap savedByName = new HashMap();
            for (int i = 0; i < tableRows.size(); i++) {
                HashMap r0 = (HashMap) tableRows.get(i);
                String nm0 = nv(r0.get("Table_Name")).toLowerCase();
                if (nm0.length() > 0) savedByName.put(nm0, r0);
            }
            /* итоговый список: ВСЕ таблицы структуры БД (в порядке SHOW TABLES),
               затем сохраненные таблицы, которых нет в структуре */
            ArrayList checkRows = new ArrayList();
            for (int i = 0; i < structTables.size(); i++) {
                String nm = (String) structTables.get(i);
                /* заблокированные таблицы (sql_block_tables) не проверяем -
                   TestTable их все равно пропускает */
                boolean blocked = false;
                for (Object bl : NPK2ServerConstants.getBlokTables()) {
                    if (bl != null && nm.indexOf(bl.toString()) >= 0) { blocked = true; break; }
                }
                if (blocked) continue;
                HashMap r = (HashMap) savedByName.get(nm.toLowerCase());
                if (r == null) {
                    /* новая таблица из структуры: строки еще нет в bd_sync_tables -
                       TestTable зарегистрирует ее с SyncType=FULL */
                    r = new HashMap();
                    r.put("Table_Name", nm);
                    r.put("Sync", "1");
                    r.put("SyncType", "FULL");
                }
                checkRows.add(r);
            }
            for (int i = 0; i < tableRows.size(); i++) {
                HashMap r = (HashMap) tableRows.get(i);
                String nm = nv(r.get("Table_Name"));
                if (nm.length() == 0) continue;
                boolean inStruct = false;
                for (int k2 = 0; k2 < structTables.size(); k2++) {
                    if (nm.equalsIgnoreCase((String) structTables.get(k2))) { inStruct = true; break; }
                }
                if (!inStruct) {
                    /* сохранена, но в структуре основного сервера отсутствует */
                    r.put("__absent", "1");
                    checkRows.add(r);
                }
            }
            tableRows = checkRows;
            int okTables = 0, partTables = 0, errTables = 0, skipTables = 0;
            for (int i = 0; i < tableRows.size(); i++) {
                HashMap r = (HashMap) tableRows.get(i);
                String name = nv(r.get("Table_Name"));
                if (name.length() == 0) continue;
                if (i > 0) j.append(",");
                /* таблицы с выключенной синхронизацией (Sync=0) показываем,
                   но статус не пересчитываем (не трогаем серверы лишний раз) */
                if (!"1".equals(nv(r.get("Sync")))) {
                    skipTables++;
                    j.append("{\"name\":\"").append(jesc(name))
                      .append("\",\"sync\":\"0\",\"syncType\":\"").append(jesc(nv(r.get("SyncType"))))
                      .append("\",\"status\":\"выключена\",\"statusKind\":\"off\"");
                    for (int sN = 1; sN <= 3; sN++) {
                        j.append(",\"s").append(sN).append("\":\"")
                          .append(jesc(serverBrief(nv(r.get("Server" + sN + "_Name")), nv(r.get("Server" + sN + "_Sync_Status"))))).append("\"");
                    }
                    j.append("}");
                    continue;
                }
                /* ДОБАВЛЕНО: сохраненная таблица отсутствует в структуре БД
                   основного сервера - статус не пересчитываем (на основном ее
                   нет - TestTable упал бы на подсчете строк), показываем пометку */
                if ("1".equals(nv(r.get("__absent")))) {
                    errTables++;
                    j.append("{\"name\":\"").append(jesc(name))
                      .append("\",\"sync\":\"1\",\"syncType\":\"").append(jesc(nv(r.get("SyncType"))))
                      .append("\",\"status\":\"нет на основном сервере\",\"statusKind\":\"err\"");
                    for (int sN = 1; sN <= 3; sN++) {
                        j.append(",\"s\"").append(sN).append("\":\"\"")
                          .append(jesc(serverBrief(nv(r.get("Server" + sN + "_Name")), nv(r.get("Server" + sN + "_Sync_Status"))))).append("\"");
                    }
                    j.append("}");
                    continue;
                }
                /* живой пересчёт статуса по каждому слейву (как в цикле
                   репликации): TestTable обновляет bd_sync_tables и возвращает
                   фактический процент синхронизации */
                try {
                    HashMap res = new HashMap();
                    /* ДОБАВЛЕНО: индикация текущей таблицы в панели прогресса -
                       пользователь видит, на какой таблице идет проверка прямо
                       сейчас (раньше окно молча висело на "пересчёт статуса...") */
                    SyncProgress.set(SyncLogHub.MYSQL, "проверка статуса", tableRows.size()>0?i*100/tableRows.size():0,
                            "проверка таблицы ["+name+"] ("+String.valueOf(i+1)+"/"+String.valueOf(tableRows.size())+")");
                    /* ИЗМЕНЕНО (22.12.2026, по требованию): результаты проверки
                       СОБИРАЮТСЯ по ВСЕМ серверам (раньше в res оставался только
                       ПОСЛЕДНИЙ слейв - статусы остальных серверов, включая
                       сервер 1, в окне проверки не показывались) */
                    for (int sl = 0; sl < slaveList.size(); sl++) {
                        HashMap slave = (HashMap) slaveList.get(sl);
                        HashMap r1 = db.TestTable(name, slave, mainS, control);
                        if (r1 != null && !r1.isEmpty()) { res.putAll(r1); }
                    }
                    String status = "0", kind = "err";
                    if (!res.isEmpty()) {
                        /* общий статус таблицы - МИНИМАЛЬНЫЙ по всем серверам
                           (таблица считается синхронизированной, только если
                           ВСЕ серверы на 100%) */
                        double minStatus = -1;
                        for (int sN = 1; sN <= 3; sN++) {
                            Object v = res.get("Server" + sN + "_Sync_Status");
                            if (v == null || nv(v).length() == 0) continue;
                            double d;
                            try { d = Double.parseDouble(nv(v).replace(",", ".")); }
                            catch (NumberFormatException ne) { continue; }
                            if (minStatus < 0 || d < minStatus) { minStatus = d; }
                        }
                        if (minStatus >= 100) {
                            status = (minStatus == Math.rint(minStatus)) ? String.valueOf((long) minStatus) : String.valueOf(minStatus);
                            kind = "ok"; okTables++;
                        } else if (minStatus >= 0) {
                            status = (minStatus == Math.rint(minStatus)) ? String.valueOf((long) minStatus) : String.valueOf(minStatus);
                            kind = "part"; partTables++;
                        } else {
                            kind = "err"; errTables++;
                        }
                    } else {
                        errTables++;
                    }
                    j.append("{\"name\":\"").append(jesc(name))
                      .append("\",\"sync\":\"1\",\"syncType\":\"").append(jesc(res.isEmpty() ? nv(r.get("SyncType")) : nv(res.get("SyncType"))))
                      .append("\",\"rows\":\"").append(jesc(res.isEmpty() ? "" : nv(res.get("Row_Count"))))
                      .append("\",\"updated\":\"").append(jesc(res.isEmpty() ? "" : nv(res.get("Update_Time"))))
                      .append("\",\"status\":\"").append(jesc(status)).append("%\",\"statusKind\":\"").append(kind).append("\"");
                    for (int sN = 1; sN <= 3; sN++) {
                        j.append(",\"s").append(sN).append("\":\"")
                          .append(jesc(res.isEmpty() ? serverBrief(nv(r.get("Server" + sN + "_Name")), nv(r.get("Server" + sN + "_Sync_Status")))
                                  : serverBrief(nv(res.get("Server" + sN + "_Name")), nv(res.get("Server" + sN + "_Sync_Status"))))).append("\"");
                    }
                    j.append("}");
                } catch (Throwable e) {
                    /* УСИЛЕНО: Throwable вместо Exception - непредвиденные ошибки
                       (Error, NPE и т.п.) больше не обрывают весь ответ страницы;
                       ошибка конкретной таблицы видна в её строке и в прогрессе */
                    errTables++;
                    SyncProgress.error(SyncLogHub.MYSQL, name, e.toString());
                    j.append("{\"name\":\"").append(jesc(name))
                      .append("\",\"sync\":\"1\",\"syncType\":\"").append(jesc(nv(r.get("SyncType"))))
                      .append("\",\"status\":\"ошибка: ").append(jesc(e.toString())).append("\",\"statusKind\":\"err\"}");
                }
            }
            j.append("]");
            /* ДОБАВЛЕНО: итог проверки - в панель прогресса и в краткую сводку
               строки статуса (раньше завершение проверки нигде не отражалось) */
            SyncProgress.done(SyncLogHub.MYSQL, "проверка статуса");
            SyncProgress.putNotice(SyncLogHub.MYSQL, "Проверка статуса mySQL: таблиц "+String.valueOf(tableRows.size())
                    +", синхронизировано "+String.valueOf(okTables)
                    +", частично "+String.valueOf(partTables)
                    +", с ошибками "+String.valueOf(errTables)
                    +", выключено "+String.valueOf(skipTables));
            j.append(",\"summary\":\"таблиц: ").append(tableRows.size())
              .append(", синхронизировано: ").append(okTables)
              .append(", частично: ").append(partTables)
              .append(", с ошибками: ").append(errTables)
              .append(", выключено: ").append(skipTables).append("\"");
            j.append(",\"time\":\"").append(jesc(ServerDate.getDB_STR())).append("\"}");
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

        /* ---- очистка журнала: буфер живого лога + скрытие записей журналов БД до метки ---- */
        if (action.equals("clear_log")) {
            /* clear(String) есть и в старой версии класса - очистка работает
               при любом деплое; clearAll не используется напрямую */
            SyncLogHub.clear(SyncLogHub.MYSQL);
            SyncLogHub.clear(SyncLogHub.MSSQL);
            progressClearNotices();
            /* РАНЬШЕ панель не пустела: «Очистить» чистила только буфер памяти,
               а следующий опрос снова возвращал последние 100 записей постоянных
               журналов БД. Теперь запоминаем метку очистки - MAX(ID) каждого
               журнала: записи с ID <= метки больше не отдаются в mode=log.
               Сами таблицы db_sync_log / db_mssql_sync_log в БД не изменяются -
               новые записи (ID > метки) продолжают появляться в панели. */
            SyncLogHub.setDbMark(SyncLogHub.MYSQL, maxLogID("db_sync_log", control));
            SyncLogHub.setDbMark(SyncLogHub.MSSQL, maxLogID("db_mssql_sync_log", control));
            Loging.DB_LOG(mainS, control, "Очистка журнала синхронизации (" + who + ")",
                    "Буферы живого лога (SyncLogHub) очищены и установлена метка очистки постоянных журналов (записи до метки скрыты из панели). Таблицы db_sync_log / db_mssql_sync_log не изменялись.");
            out.print("{\"ok\":true,\"message\":\"Журнал очищен: панель пуста, новые записи продолжат появляться (таблицы журналов в БД не изменялись)\"}");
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
                GetElementsArray tg = controlReader("synctablesrq", control);
                HashMap uslChk = new HashMap();
                uslChk.put("Name", tableParam);
                if (tg.GetArray(uslChk, null, 0, 1).isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Таблица " + jesc(tableParam) + " не найдена в synctablesrq\"}");
                    return;
                }
                SaveIntoBase st = controlWriter("synctablesrq", control);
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

        /* ---- включение/выключение синхронизации таблицы mySQL (bd_sync_tables.Sync) ---- */
        if (action.equals("save_mysql_table")) {
            String tableParam = nv(request.getParameter("table"));
            String syncParam = nv(request.getParameter("sync"));
            String syncTypeParam = nv(request.getParameter("syncType"));
            String forceParam = nv(request.getParameter("force"));
            if (tableParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Не указана таблица\"}");
                return;
            }
            /* sync может отсутствовать (не менялся) либо 0/1 */
            if (syncParam.length() > 0 && !syncParam.equals("0") && !syncParam.equals("1")) {
                out.print("{\"ok\":false,\"message\":\"Значение sync должно быть 0 (выключена) или 1 (включена)\"}");
                return;
            }
            /* тип синхронизации: один из поддерживаемых BDService типов
               (DB_SYNC_SERVER запускает метод по значению SyncType) */
            if (syncTypeParam.length() > 0
                    && !"FULL".equals(syncTypeParam) && !"AddRows".equals(syncTypeParam)
                    && !"AddRowsIndex".equals(syncTypeParam) && !"BLOB".equals(syncTypeParam)
                    && !"Record".equals(syncTypeParam) && !"RecordIndex".equals(syncTypeParam)) {
                out.print("{\"ok\":false,\"message\":\"Неизвестный тип синхронизации: " + jesc(syncTypeParam)
                        + " (допустимо FULL, AddRows, AddRowsIndex, BLOB, Record, RecordIndex)\"}");
                return;
            }
            if (forceParam.length() > 0 && !forceParam.equals("0") && !forceParam.equals("1")) {
                out.print("{\"ok\":false,\"message\":\"Значение force должно быть 0 или 1\"}");
                return;
            }
            try {
                /* таблица должна существовать в bd_sync_tables */
                GetElementsArray tg = controlReader("bd_sync_tables", control);
                HashMap uslChk = new HashMap();
                uslChk.put("Table_Name", tableParam);
                if (tg.GetArray(uslChk, null, 0, 1).isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Таблица " + jesc(tableParam) + " не найдена в bd_sync_tables\"}");
                    return;
                }
                /* запись напрямую через SaveIntoBase (как в save_table_settings):
                   у BDService нет конструктора без аргументов, а действие должно
                   компилироваться на Tomcat без зависимости от новых Java-классов */
                SaveIntoBase stSync = controlWriter("bd_sync_tables", control);
                HashMap uslUpd = new HashMap();
                uslUpd.put("Table_Name", tableParam);
                HashMap dataUpd = new HashMap();
                if (syncParam.length() > 0) {
                    dataUpd.put("Sync", syncParam);
                }
                if (syncTypeParam.length() > 0) {
                    dataUpd.put("SyncType", syncTypeParam);
                }
                if (forceParam.length() > 0) {
                    dataUpd.put("Force", forceParam);
                }
                if (dataUpd.isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Нечего сохранять: укажите синхронизацию, тип или force\"}");
                    return;
                }
                stSync.update(uslUpd, dataUpd);
                /* подробности для журнала и ответа */
                StringBuilder detail = new StringBuilder();
                StringBuilder msg = new StringBuilder();
                if (syncParam.length() > 0) {
                    detail.append("Sync=").append(syncParam)
                          .append(syncParam.equals("1") ? " (синхронизация разрешена)" : " (таблица исключена)").append("; ");
                    msg.append("синхронизация ").append(syncParam.equals("1") ? "включена" : "выключена").append("; ");
                }
                if (syncTypeParam.length() > 0) {
                    detail.append("SyncType=").append(syncTypeParam).append("; ");
                    msg.append("тип ").append(syncTypeParam).append("; ");
                }
                if (forceParam.length() > 0) {
                    detail.append("Force=").append(forceParam)
                          .append(forceParam.equals("1")
                              ? " (принудительная синхронизация при следующем проходе)"
                              : " (принудительная синхронизация снята)").append("; ");
                    msg.append(forceParam.equals("1") ? "force установлен" : "force снят");
                }
                Loging.DB_LOG(mainS, control, "Изменение настроек таблицы mySQL " + tableParam + " (" + who + ")",
                        "bd_sync_tables: " + detail.toString() + ". Изменение выдано со страницы «Синхронизация БД».");
                out.print("{\"ok\":true,\"message\":\"Таблица " + jesc(tableParam) + ": "
                        + msg.toString() + " (применяется с ближайшего прохода репликации)\"}");
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Ошибка записи в bd_sync_tables: " + jesc(e.toString()) + "\"}");
            }
            return;
        }

        /* ---- принудительная синхронизация таблицы mySQL при следующем проходе (bd_sync_tables.Force) ---- */
        if (action.equals("force_mysql_sync")) {
            String tableParam = nv(request.getParameter("table"));
            if (tableParam.length() == 0) {
                out.print("{\"ok\":false,\"message\":\"Не указана таблица\"}");
                return;
            }
            try {
                GetElementsArray tg = controlReader("bd_sync_tables", control);
                HashMap uslChk = new HashMap();
                uslChk.put("Table_Name", tableParam);
                if (tg.GetArray(uslChk, null, 0, 1).isEmpty()) {
                    out.print("{\"ok\":false,\"message\":\"Таблица " + jesc(tableParam) + " не найдена в bd_sync_tables\"}");
                    return;
                }
                SaveIntoBase stForce = controlWriter("bd_sync_tables", control);
                HashMap uslFrc = new HashMap();
                uslFrc.put("Table_Name", tableParam);
                HashMap dataFrc = new HashMap();
                dataFrc.put("Force", "1");
                stForce.update(uslFrc, dataFrc);
                Loging.DB_LOG(mainS, control, "Принудительная синхронизация таблицы mySQL " + tableParam + " (" + who + ")",
                        "bd_sync_tables: Force=1 - таблица будет синхронизирована при следующем проходе репликации mySQL (независимо от статуса 100%). Флаг снимается автоматически при запуске синхронизации. Выдано со страницы «Синхронизация БД».");
                out.print("{\"ok\":true,\"message\":\"Таблица " + jesc(tableParam)
                        + " будет синхронизирована принудительно при следующем проходе репликации mySQL (флаг снимется при запуске)\"}");
            } catch (Exception e) {
                out.print("{\"ok\":false,\"message\":\"Ошибка записи флага Force в bd_sync_tables: " + jesc(e.toString()) + "\"}");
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
                SaveIntoBase st = controlWriter("slave_servers_list", control);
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
                SaveIntoBase st = controlWriter("slave_servers_list", control);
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
                GetElementsArray t = controlReader("synctablesrq", control);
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
                    GetElementsArray tg = controlReader("synctablesrq", control);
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
                        SaveIntoBase st = controlWriter("synctablesrq", control);
                        HashMap usl2 = new HashMap();
                        usl2.put("Name", name);
                        HashMap data = new HashMap();
                        data.put("Status", "Stop");
                        data.put("Work", "false");
                        st.update(usl2, data);
                        // ДОБАВЛЕНО: команда остановки ТЕКУЩЕГО цикла - построчные
                        // циклы записи (writeSql/UpdateSql/DeleteSql) проверяют
                        // этот флаг и выходят сразу; без него цикл десятков тысяч
                        // строк продолжал работать (100% ЦП) до конца прогона
                        SyncLotTimer.requestStop(name);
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
