<%--
  ============================================================================
  Модуль "ПСИ - Установки": JSON-эндпоинт для дашборда состояния синхронизации
  установок (psiInstallations.jsp).

  Отдаёт клиенту JSON:
    - список установок из таблицы Program_Options_ID (ID, Type, IP, Serial,
      Machine_Type, Date_Registration, WEB);
    - текущий статус клиента из Program_Status (Status ONLINE/OPEN, Date, IP);
    - последний записанный файл из таблицы files (Name, Size, Time, Complete,
      ProgramID) - последняя запись по ID для каждой установки;
    - последние ошибки из ErrorLog и последние события из Sync_LOG
      (для каждой установки и общий список внизу дашборда).

  Тип web-интерфейса установки берётся из колонки WEB таблицы
  Program_Options_ID:
    PythonHTTP - проект TCH2200 (встроенный FastAPI, settings.cfg web_port)
    JavaHTTP   - проект JavaSync_New (встроенный HttpServer, Sync.config WebPort)

  В корне JSON также передаются: порты web-интерфейсов (webPorts) и учётные
  данные текущего пользователя webLogin (Name и Password из таблицы
  «пользователи») - дашборд использует их для автовхода в web-интерфейс
  установки (POST /login) без ручного ввода логина и пароля.

  Доступ: только авторизованные пользователи портала (сессия "loginuser",
  AccessLevel <= 10 - как на главной странице index.jsp).
  ============================================================================
--%>
<%@page contentType="application/json;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="servlets.service.GetElementsArray"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.util.ArrayList"%>
<%@page import="java.util.Vector"%>
<%@page import="java.util.Date"%>
<%@page import="java.text.SimpleDateFormat"%>
<%!
    // ==== Порты web-интерфейсов установок (можно изменить под свою сеть) ====
    // PythonHTTP (TCH2200): порт из settings.cfg, ключ web_port (по умолчанию 8000)
    // JavaHTTP (JavaSync_New): порт из Sync.config, ключ WebPort (по умолчанию 8080)
    private static final int WEB_PORT_PYTHONHTTP = 8000;
    private static final int WEB_PORT_JAVAHTTP = 18080;
    // Статус клиента в Program_Status считается "свежим" (клиент на связи),
    // если он обновлён не позднее этого числа минут назад.
    private static final long STATUS_FRESH_MINUTES = 10;
    // Сколько последних записей читать из журналов за один опрос
    private static final int FILES_LIMIT = 800;
    private static final int LOG_LIMIT = 300;
    private static final int ERRORS_PER_INSTALL = 5;
    private static final int LOGS_PER_INSTALL = 3;

    private static String nv(Object o){
        return o == null ? "" : o.toString().trim();
    }

    // Экранирование строки для JSON
    private static String jesc(Object o){
        if (o == null) return "";
        String s = o.toString();
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++){
            char c = s.charAt(i);
            switch (c){
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n");  break;
                case '\r': b.append("\\r");  break;
                case '\t': b.append("\\t");  break;
                default:
                    if (c < 0x20){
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

    // Разбор даты "yyyy-MM-dd HH:mm:ss" в миллисекунды (0 - не удалось разобрать)
    private static long parseDate(String s, SimpleDateFormat sdf){
        try {
            if (s != null && s.trim().length() >= 19){
                return sdf.parse(s.trim()).getTime();
            }
        } catch (Exception e) { }
        return 0;
    }
%>
<%
    // ===== Авторизация (как на index.jsp: AccessLevel > 10 - на страницу входа) =====
    User loginuser = (User) session.getAttribute("loginuser");
    boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);
    if (!authOk){
        response.setStatus(401);
        response.setHeader("Cache-Control", "no-store");
        out.print("{\"error\":\"unauthorized\"}");
        return;
    }
    response.setHeader("Cache-Control", "no-store");

    // ===== Name и пароль текущего пользователя из таблицы «пользователи» =====
    // Для автовхода в web-интерфейсы установок: обе синхропрограммы (TCH2200
    // и JavaSync_New) принимают POST /login с полями username/password и
    // проверяют ту же таблицу «пользователи», что и вход на сайт.
    String webUser = "";
    String webPass = "";
    try {
        GetElementsArray tu = new GetElementsArray("mySql", "пользователи");
        HashMap uusl = new HashMap();
        uusl.put("ID", String.valueOf(loginuser.getUserID()));
        Vector ufields = new Vector();
        ufields.addElement("ID");
        ufields.addElement("Name");
        ufields.addElement("Password");
        Vector users = tu.GetElementsHashMap(uusl, ufields, 0, 1);
        if (users != null && !users.isEmpty()){
            HashMap u = (HashMap) users.get(0);
            webUser = nv(u.get("Name"));
            webPass = nv(u.get("Password"));
        }
    } catch (Exception e) { /* автовход недоступен - откроется форма входа */ }

    SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    long nowMs = System.currentTimeMillis();
    StringBuilder j = new StringBuilder(32768);

    // ===== Справочники и данные =====
    HashMap typeNames = new HashMap();     // programs_type: ID -> Name (имя программы клиента)
    HashMap machineNames = new HashMap();  // machines: ID -> Type (имя установки)
    ArrayList installs = new ArrayList();  // Program_Options_ID
    String dbError = "";

    try {
        ArrayList pt = new GetElementsArray("mySql", "programs_type").GetTable();
        for (int i = 0; i < pt.size(); i++){
            HashMap r = (HashMap) pt.get(i);
            typeNames.put(nv(r.get("ID")), nv(r.get("Name")));
        }
    } catch (Exception e) { /* справочник некритичен */ }

    try {
        ArrayList mc = new GetElementsArray("mySql", "machines").GetTable();
        for (int i = 0; i < mc.size(); i++){
            HashMap r = (HashMap) mc.get(i);
            machineNames.put(nv(r.get("ID")), nv(r.get("Type")));
        }
    } catch (Exception e) { /* справочник некритичен */ }

    try {
        installs = new GetElementsArray("mySql", "Program_Options_ID").GetTable();
    } catch (Exception e) {
        dbError = (e.getMessage() == null ? e.toString() : e.getMessage());
    }

    // Текущий статус клиентов: Program_Status (Program_ID -> {Status, Date, IP, Type})
    HashMap statusMap = new HashMap();
    try {
        ArrayList ps = new GetElementsArray("mySql", "Program_Status").GetTable();
        for (int i = 0; i < ps.size(); i++){
            HashMap r = (HashMap) ps.get(i);
            statusMap.put(nv(r.get("Program_ID")), r);
        }
    } catch (Exception e) { }

    // Последний записанный файл каждой установки: последние FILES_LIMIT записей
    // таблицы files (по ID DESC), для каждой ProgramID берём первую встреченную.
    HashMap lastFile = new HashMap();
    try {
        GetElementsArray tf = new GetElementsArray("mySql", "files");
        // запрашиваем только реально существующие колонки (schema может отличаться)
        ArrayList cols = tf.GetColumnNames();
        Vector fields = new Vector();
        String[] want = {"ID", "Name", "Size", "ProgramID", "Time", "Complete", "MD5", "Machine_Type"};
        for (int i = 0; i < want.length; i++){
            if (cols.contains(want[i])) fields.addElement(want[i]);
        }
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector files = tf.GetElementsHashMapDesc(usl, fields, 0, FILES_LIMIT);
        for (int i = 0; i < files.size(); i++){
            HashMap r = (HashMap) files.get(i);
            String pid = nv(r.get("ProgramID"));
            if (pid.length() > 0 && !lastFile.containsKey(pid)){
                lastFile.put(pid, r);
            }
        }
    } catch (Exception e) { }

    // Последние ошибки: ErrorLog (Program_ID -> список до ERRORS_PER_INSTALL)
    HashMap errMap = new HashMap();
    Vector recentErrors = new Vector();   // общий список для нижней панели
    try {
        GetElementsArray te = new GetElementsArray("mySql", "ErrorLog");
        Vector efields = new Vector();
        efields.addElement("Type");
        efields.addElement("Program_ID");
        efields.addElement("Message");
        efields.addElement("Date");
        efields.addElement("IP");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector errs = te.GetElementsHashMapDesc(usl, efields, 0, LOG_LIMIT);
        for (int i = 0; i < errs.size(); i++){
            HashMap r = (HashMap) errs.get(i);
            String pid = nv(r.get("Program_ID"));
            if (pid.length() == 0) continue;
            recentErrors.addElement(r);
            Vector list = (Vector) errMap.get(pid);
            if (list == null){
                list = new Vector();
                errMap.put(pid, list);
            }
            if (list.size() < ERRORS_PER_INSTALL) list.addElement(r);
        }
    } catch (Exception e) { }

    // Последние события синхронизации: Sync_LOG (Program_ID -> список до LOGS_PER_INSTALL)
    HashMap logMap = new HashMap();
    Vector recentLogs = new Vector();     // общий список для нижней панели
    try {
        GetElementsArray tl = new GetElementsArray("mySql", "Sync_LOG");
        Vector lfields = new Vector();
        lfields.addElement("Type");
        lfields.addElement("Program_ID");
        lfields.addElement("Message");
        lfields.addElement("Date");
        lfields.addElement("IP");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector logs = tl.GetElementsHashMapDesc(usl, lfields, 0, LOG_LIMIT);
        for (int i = 0; i < logs.size(); i++){
            HashMap r = (HashMap) logs.get(i);
            String pid = nv(r.get("Program_ID"));
            if (pid.length() == 0) continue;
            recentLogs.addElement(r);
            Vector list = (Vector) logMap.get(pid);
            if (list == null){
                list = new Vector();
                logMap.put(pid, list);
            }
            if (list.size() < LOGS_PER_INSTALL) list.addElement(r);
        }
    } catch (Exception e) { }

    // ===== Сборка JSON =====
    j.append("{\"error\":").append(dbError.length() > 0 ? ("\"" + jesc(dbError) + "\"") : "null").append(",");
    j.append("\"generated\":\"").append(jesc(sdf.format(new Date(nowMs)))).append("\",");
    j.append("\"nowMs\":").append(nowMs).append(",");
    j.append("\"webPorts\":{\"PythonHTTP\":").append(WEB_PORT_PYTHONHTTP)
      .append(",\"JavaHTTP\":").append(WEB_PORT_JAVAHTTP).append("},");
    // Учётные данные для автовхода в web-интерфейсы установок (тот же логин,
    // что и на сайте; пустые - автовход недоступен, откроется форма входа)
    j.append("\"webLogin\":{\"user\":\"").append(jesc(webUser))
      .append("\",\"pass\":\"").append(jesc(webPass)).append("\"},");

    // ---- установки ----
    j.append("\"installations\":[");
    int instCount = 0;
    for (int i = 0; i < installs.size(); i++){
        HashMap r = (HashMap) installs.get(i);
        String id = nv(r.get("ID"));
        if (id.length() == 0) continue;
        String serial = nv(r.get("Serial"));
        // Serial=User - это учётные записи пользователей портала (Type=User),
        // а не установки синхронизации - в дашборд их не включаем
        if (serial.equalsIgnoreCase("User")) continue;
        if (instCount > 0) j.append(",");

        String type = nv(r.get("Type"));
        String ip = nv(r.get("IP"));
        String machineType = nv(r.get("Machine_Type"));
        String dateReg = nv(r.get("Date_Registration"));
        String web = nv(r.get("WEB"));

        String typeName = (String) typeNames.get(type);
        String typeOut = (typeName != null && typeName.length() > 0) ? typeName : type;
        String machineName = (String) machineNames.get(machineType);
        if (machineName == null) machineName = "";

        // тип web-интерфейса и ссылка на него
        String webType = "";
        String webUrl = "";
        if (web.length() > 0){
            String w = web.toLowerCase();
            if (w.contains("python")){
                webType = "PythonHTTP";
                if (ip.length() > 0) webUrl = "http://" + ip + ":" + WEB_PORT_PYTHONHTTP + "/";
            } else if (w.contains("java")){
                webType = "JavaHTTP";
                if (ip.length() > 0) webUrl = "http://" + ip + ":" + WEB_PORT_JAVAHTTP + "/";
            } else {
                webType = web;
            }
        }

        // текущий статус клиента
        String status = "", statusDate = "", statusIp = "";
        boolean statusFresh = false;
        long statusMs = 0;
        Object sto = statusMap.get(id);
        if (sto instanceof HashMap){
            HashMap st = (HashMap) sto;
            status = nv(st.get("Status"));
            statusDate = nv(st.get("Date"));
            statusIp = nv(st.get("IP"));
            statusMs = parseDate(statusDate, sdf);
            statusFresh = (statusMs > 0
                && (nowMs - statusMs) <= STATUS_FRESH_MINUTES * 60L * 1000L
                && (status.equalsIgnoreCase("ONLINE") || status.equalsIgnoreCase("OPEN")));
        }

        // последний записанный файл
        String fName = "", fSize = "", fTime = "", fComplete = "", fMd5 = "";
        long fMs = 0;
        Object lfo = lastFile.get(id);
        if (lfo instanceof HashMap){
            HashMap lf = (HashMap) lfo;
            fName = nv(lf.get("Name"));
            fSize = nv(lf.get("Size"));
            fTime = nv(lf.get("Time"));
            fComplete = nv(lf.get("Complete"));
            fMd5 = nv(lf.get("MD5"));
            fMs = parseDate(fTime, sdf);
        }

        // последнее событие синхронизации
        String lMsg = "", lDate = "", lType = "";
        long lMs = 0;
        Vector logList = (Vector) logMap.get(id);
        if (logList != null && logList.size() > 0){
            HashMap lr = (HashMap) logList.get(0);
            lMsg = nv(lr.get("Message"));
            lDate = nv(lr.get("Date"));
            lType = nv(lr.get("Type"));
            lMs = parseDate(lDate, sdf);
        }

        j.append("{\"id\":\"").append(jesc(id)).append("\"");
        j.append(",\"type\":\"").append(jesc(typeOut)).append("\"");
        j.append(",\"ip\":\"").append(jesc(ip)).append("\"");
        j.append(",\"serial\":\"").append(jesc(serial)).append("\"");
        j.append(",\"machineType\":\"").append(jesc(machineType)).append("\"");
        j.append(",\"machine\":\"").append(jesc(machineName)).append("\"");
        j.append(",\"dateRegistration\":\"").append(jesc(dateReg)).append("\"");
        j.append(",\"web\":\"").append(jesc(webType)).append("\"");
        j.append(",\"webUrl\":\"").append(jesc(webUrl)).append("\"");
        j.append(",\"status\":\"").append(jesc(status)).append("\"");
        j.append(",\"statusDate\":\"").append(jesc(statusDate)).append("\"");
        j.append(",\"statusIp\":\"").append(jesc(statusIp)).append("\"");
        j.append(",\"statusFresh\":").append(statusFresh ? "true" : "false").append("");
        j.append(",\"lastFile\":{\"name\":\"").append(jesc(fName))
          .append("\",\"size\":\"").append(jesc(fSize))
          .append("\",\"time\":\"").append(jesc(fTime))
          .append("\",\"complete\":\"").append(jesc(fComplete))
          .append("\",\"md5\":\"").append(jesc(fMd5))
          .append("\",\"ms\":").append(fMs).append("}");
        j.append(",\"lastLog\":{\"message\":\"").append(jesc(lMsg))
          .append("\",\"date\":\"").append(jesc(lDate))
          .append("\",\"type\":\"").append(jesc(lType))
          .append("\",\"ms\":").append(lMs).append("}");
        j.append(",\"errors\":[");
        Vector eList = (Vector) errMap.get(id);
        if (eList != null){
            for (int k = 0; k < eList.size(); k++){
                HashMap er = (HashMap) eList.get(k);
                if (k > 0) j.append(",");
                j.append("{\"date\":\"").append(jesc(er.get("Date")))
                  .append("\",\"message\":\"").append(jesc(er.get("Message")))
                  .append("\",\"type\":\"").append(jesc(er.get("Type")))
                  .append("\",\"ip\":\"").append(jesc(er.get("IP"))).append("\"}");
            }
        }
        j.append("]");
        j.append(",\"logs\":[");
        if (logList != null){
            for (int k = 0; k < logList.size(); k++){
                HashMap lr = (HashMap) logList.get(k);
                if (k > 0) j.append(",");
                j.append("{\"date\":\"").append(jesc(lr.get("Date")))
                  .append("\",\"message\":\"").append(jesc(lr.get("Message")))
                  .append("\",\"type\":\"").append(jesc(lr.get("Type")))
                  .append("\",\"ip\":\"").append(jesc(lr.get("IP"))).append("\"}");
            }
        }
        j.append("]");
        j.append("}");
        instCount++;
    }
    j.append("],");

    // ---- общие журналы для нижних панелей ----
    j.append("\"recentLogs\":[");
    for (int i = 0; i < recentLogs.size(); i++){
        HashMap lr = (HashMap) recentLogs.get(i);
        if (i > 0) j.append(",");
        j.append("{\"date\":\"").append(jesc(lr.get("Date")))
          .append("\",\"message\":\"").append(jesc(lr.get("Message")))
          .append("\",\"type\":\"").append(jesc(lr.get("Type")))
          .append("\",\"ip\":\"").append(jesc(lr.get("IP")))
          .append("\",\"programId\":\"").append(jesc(lr.get("Program_ID"))).append("\"}");
    }
    j.append("],");
    j.append("\"recentErrors\":[");
    for (int i = 0; i < recentErrors.size(); i++){
        HashMap er = (HashMap) recentErrors.get(i);
        if (i > 0) j.append(",");
        j.append("{\"date\":\"").append(jesc(er.get("Date")))
          .append("\",\"message\":\"").append(jesc(er.get("Message")))
          .append("\",\"type\":\"").append(jesc(er.get("Type")))
          .append("\",\"ip\":\"").append(jesc(er.get("IP")))
          .append("\",\"programId\":\"").append(jesc(er.get("Program_ID"))).append("\"}");
    }
    j.append("]}");

    out.print(j.toString());
%>
