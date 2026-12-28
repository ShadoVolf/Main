<%--
  ============================================================================
  Модуль "Состояние установки W2200": JSON-эндпоинт для страницы w2200.jsp
  и дашборда psiInstallations.jsp.

  Отдаёт JSON:
    - chamberStatus: последняя запись каждой камеры каждой установки
      (Program_ID) из таблицы w2200_status: Status RUN/STOP («Работаем/
      Стоим»), Set/Actual, Alarm OK/WARNING/ERROR, время;
    - screens: последние скриншоты из w2200_screens (ID, FileName, Size,
      DateTime, HasWarning/HasError) — ссылка на PNG: w2200Shot.jsp?ID=..;
    - installations: справочник установок (Program_Options_ID), у которых
      есть записи w2200_status (обычно W2200).

  СЕРИЙНЫЙ НОМЕР УСТАНОВКИ (28.12.2026): карточки страницы «Состояние
  W2200» показывались только по номеру из Program_ID — рядом выводится
  серийный номер установки из справочника Program_Options_ID (колонка
  Serial заполняется при регистрации установки по IP+Type+Serial, см.
  servlets.programs.programs.regProgram). Один запрос ID+Serial — на все
  установки сразу; отсутствует (нет записи в справочнике) — пусто, на
  странице показывается только номер. В JSON добавлены поля
  installations[].serial и screens[].serial (обратно-совместимо: старые
  читатели их просто не читают).

  Данные пишутся клиентом JavaSync_New (цикл ScreenShotSync) через сервлет
  UploadScreenShot -> servlets.service.W2200Status.

  Доступ: только авторизованные пользователи портала (сессия "loginuser",
  AccessLevel <= 10 — как на index.jsp).
  ============================================================================
--%>
<%@page contentType="application/json;charset=UTF-8" pageEncoding="UTF-8"%>
<%@page import="Login.User"%>
<%@page import="servlets.service.GetElementsArray"%>
<%@page import="servlets.service.W2200Status"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.util.ArrayList"%>
<%@page import="java.util.Vector"%>
<%@page import="java.util.Date"%>
<%@page import="java.text.SimpleDateFormat"%>
<%!
    // Сколько последних записей читать за один опрос
    private static final int STATUS_LIMIT = 600;
    private static final int SCREENS_LIMIT = 60;
    // Свежесть последней записи камеры (минуты): старше — данные неактуальны
    private static final long FRESH_MINUTES = 30;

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

    private static long parseDate(String s, SimpleDateFormat sdf){
        try {
            if (s != null && s.trim().length() >= 19){
                return sdf.parse(s.trim()).getTime();
            }
        } catch (Exception e) { }
        return 0;
    }

    /* Серийный номер установки по Program_ID — из справочника
     * Program_Options_ID (колонка Serial, заполняется при регистрации
     * установки). Ранее номер установки на странице «Состояние W2200»
     * выводился только по Program_ID — теперь рядом показывается и
     * серийный. Один запрос на все Program_ID сразу (только колонки
     * ID+Serial), кэш — в вызывающем коде на каждый опрос страницы. */
    private static HashMap readSerials(){
        HashMap serials = new HashMap();
        try {
            GetElementsArray t = new GetElementsArray("mySql", "Program_Options_ID");
            Vector fields = new java.util.Vector();
            fields.addElement("ID");
            fields.addElement("Serial");
            HashMap usl = new HashMap();
            usl.put("Sort", "0");
            Vector rows = t.GetElementsHashMap(usl, fields, 0, 0);
            for (int i = 0; i < rows.size(); i++){
                HashMap r = (HashMap) rows.get(i);
                serials.put(nv(r.get("ID")), nv(r.get("Serial")));
            }
        } catch (Throwable e) {
            /* справочник недоступен — серийный номер не показываем,
             * остальная страница работает как раньше */
        }
        return serials;
    }
%>
<%
    // ===== Авторизация =====
    User loginuser = (User) session.getAttribute("loginuser");
    boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);
    if (!authOk){
        response.setStatus(401);
        response.setHeader("Cache-Control", "no-store");
        out.print("{\"error\":\"unauthorized\"}");
        return;
    }
    response.setHeader("Cache-Control", "no-store");

    SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    long nowMs = System.currentTimeMillis();
    StringBuilder j = new StringBuilder(16384);

    // ===== Последние записи состояния (по камерам) =====
    // statusMap: Program_ID -> (Camera -> последняя запись)
    HashMap statusMap = new HashMap();
    HashMap installNames = new HashMap();  // Program_ID -> ip
    // Program_ID -> серийный номер установки (Program_Options_ID.Serial)
    HashMap serials = readSerials();
    String dbError = "";   // ошибка чтения w2200_status
    String scrError = "";  // ошибка чтения w2200_screens
    try {
        GetElementsArray ts = new GetElementsArray("mySql", W2200Status.TABLE_STATUS);
        Vector jfields = new java.util.Vector();
        jfields.addElement("ID");
        jfields.addElement("Program_ID");
        jfields.addElement("IP");
        jfields.addElement("Camera");
        jfields.addElement("Status");
        jfields.addElement("Set");
        jfields.addElement("Actual");
        jfields.addElement("SetTemp");
        jfields.addElement("ActualTemp");
        jfields.addElement("Alarm");
        jfields.addElement("DateTime");
        jfields.addElement("ServerTime");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector rows = ts.GetElementsHashMapDesc(usl, jfields, 0, STATUS_LIMIT);
        for (int i = 0; i < rows.size(); i++){
            HashMap r = (HashMap) rows.get(i);
            String pid = nv(r.get("Program_ID"));
            String cam = nv(r.get("Camera"));
            if (pid.length() == 0 || cam.length() == 0) continue;
            HashMap perInstall = (HashMap) statusMap.get(pid);
            if (perInstall == null){
                perInstall = new HashMap();
                statusMap.put(pid, perInstall);
            }
            if (!perInstall.containsKey(cam)){
                perInstall.put(cam, r);
            }
            if (!installNames.containsKey(pid)){
                installNames.put(pid, nv(r.get("IP")));
            }
        }
    } catch (Exception e) {
        dbError = (e.getMessage() == null ? e.toString() : e.getMessage());
    }

    // ===== Последние скриншоты =====
    ArrayList screens = new ArrayList();
    try {
        GetElementsArray tc = new GetElementsArray("mySql", W2200Status.TABLE_SCREENS);
        Vector cfields = new java.util.Vector();
        cfields.addElement("ID");
        cfields.addElement("Program_ID");
        cfields.addElement("IP");
        cfields.addElement("FileName");
        cfields.addElement("Size");
        cfields.addElement("HasWarning");
        cfields.addElement("HasError");
        cfields.addElement("DateTime");
        cfields.addElement("ServerTime");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector rows = tc.GetElementsHashMapDesc(usl, cfields, 0, SCREENS_LIMIT);
        for (int i = 0; i < rows.size(); i++){
            HashMap r = (HashMap) rows.get(i);
            screens.add(r);
        }
    } catch (Exception e) {
        scrError = (e.getMessage() == null ? e.toString() : e.getMessage());
    }
    // таблицы могут ещё не существовать (миграция не выполнена) - отдаём
    // понятную причину вместо «пусто», страница покажет её в баннере
    if (dbError.length() == 0 && scrError.length() > 0) {
        dbError = scrError;
    }
    if (dbError.toLowerCase().indexOf("doesn't exist") >= 0) {
        dbError += " — таблицы w2200_status/w2200_screens не созданы: "
                + "выполните на сервере скрипт sql/2026-12-21_w2200_status_screens.sql";
    }

    // ===== Сборка JSON =====
    j.append("{\"error\":").append(dbError.length() > 0 ? ("\"" + jesc(dbError) + "\"") : "null").append(",");
    j.append("\"generated\":\"").append(jesc(sdf.format(new java.util.Date(nowMs)))).append("\",");
    j.append("\"nowMs\":").append(nowMs).append(",");

    // ---- установки с камерами ----
    j.append("\"installations\":[");
    java.util.Iterator it = statusMap.keySet().iterator();
    boolean firstInst = true;
    while (it.hasNext()){
        String pid = (String) it.next();
        HashMap perInstall = (HashMap) statusMap.get(pid);
        if (perInstall.isEmpty()) continue;
        if (!firstInst) j.append(",");
        firstInst = false;
        j.append("{\"id\":\"").append(jesc(pid)).append("\"");
        // серийный номер установки — рядом с номером из Program_ID
        j.append(",\"serial\":\"").append(jesc(serials.get(pid))).append("\"");
        j.append(",\"ip\":\"").append(jesc(installNames.get(pid))).append("\",");
        // камеры отсортированы по номеру
        java.util.TreeMap sorted = new java.util.TreeMap();
        java.util.Iterator cit = perInstall.keySet().iterator();
        while (cit.hasNext()){
            Object k = cit.next();
            int camNo = 0;
            try { camNo = Integer.parseInt(nv(k)); } catch (Exception e) { camNo = 99; }
            sorted.put(Integer.valueOf(camNo), k);
        }
        j.append("\"cameras\":[");
        java.util.Iterator sit = sorted.values().iterator();
        boolean firstCam = true;
        while (sit.hasNext()){
            Object camKey = sit.next();
            HashMap r = (HashMap) perInstall.get(camKey);
            if (!firstCam) j.append(",");
            firstCam = false;
            String status = nv(r.get("Status"));
            String alarm = nv(r.get("Alarm"));
            String dateTime = nv(r.get("ServerTime")).length() > 0 ? nv(r.get("ServerTime")) : nv(r.get("DateTime"));
            long ms = parseDate(dateTime, sdf);
            boolean fresh = ms > 0 && (nowMs - ms) <= FRESH_MINUTES * 60L * 1000L;
            // Русские статусы и человекочитаемые поля
            String statusRu = "RUN".equalsIgnoreCase(status) ? "Работаем"
                    : ("STOP".equalsIgnoreCase(status) ? "Стоим" : status);
            j.append("{\"camera\":\"").append(jesc(r.get("Camera"))).append("\"");
            j.append(",\"status\":\"").append(jesc(status)).append("\"");
            j.append(",\"statusRu\":\"").append(jesc(statusRu)).append("\"");
            j.append(",\"set\":\"").append(jesc(r.get("Set"))).append("\"");
            j.append(",\"actual\":\"").append(jesc(r.get("Actual"))).append("\"");
            j.append(",\"setTemp\":\"").append(jesc(r.get("SetTemp"))).append("\"");
            j.append(",\"actualTemp\":\"").append(jesc(r.get("ActualTemp"))).append("\"");
            j.append(",\"alarm\":\"").append(jesc(alarm)).append("\"");
            j.append(",\"ip\":\"").append(jesc(r.get("IP"))).append("\"");
            j.append(",\"dateTime\":\"").append(jesc(dateTime)).append("\"");
            j.append(",\"ms\":").append(ms).append("");
            j.append(",\"fresh\":").append(fresh ? "true" : "false").append("}");
        }
        j.append("]}");
    }
    j.append("],");

    // ---- скриншоты ----
    j.append("\"screens\":[");
    for (int i = 0; i < screens.size(); i++){
        HashMap r = (HashMap) screens.get(i);
        if (i > 0) j.append(",");
        String dateTime = nv(r.get("ServerTime")).length() > 0 ? nv(r.get("ServerTime")) : nv(r.get("DateTime"));
        j.append("{\"id\":\"").append(jesc(r.get("ID"))).append("\"");
        j.append(",\"programId\":\"").append(jesc(r.get("Program_ID"))).append("\"");
        // серийный номер установки по Program_ID (для подписи скриншота)
        j.append(",\"serial\":\"").append(jesc(serials.get(nv(r.get("Program_ID"))))).append("\"");
        j.append(",\"ip\":\"").append(jesc(r.get("IP"))).append("\"");
        j.append(",\"fileName\":\"").append(jesc(r.get("FileName"))).append("\"");
        j.append(",\"size\":\"").append(jesc(r.get("Size"))).append("\"");
        j.append(",\"hasWarning\":\"").append(jesc(r.get("HasWarning"))).append("\"");
        j.append(",\"hasError\":\"").append(jesc(r.get("HasError"))).append("\"");
        j.append(",\"dateTime\":\"").append(jesc(dateTime)).append("\"");
        j.append(",\"ms\":").append(parseDate(dateTime, sdf)).append("}");
    }
    j.append("]}");

    out.print(j.toString());
%>
