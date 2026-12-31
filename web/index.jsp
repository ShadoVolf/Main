<%--
    Document   : index (dashboard)
    Created on : 19.12.2026
    Author     : НПК-2
    Первая страница портала: публичная сводка (дашборд) без ввода пароля.
    Кнопка «Вход» ведёт на login.jsp, остальной сайт не изменён.
    Дизайн повторяет главную сводку веб-интерфейса Main-Main_test.
--%>

<%@page import="java.util.Vector"%>
<%@page import="java.sql.Connection"%>
<%@page import="java.sql.Statement"%>
<%@page import="java.sql.ResultSet"%>
<%@page import="Admin.DB.Connect.Connect"%>
<%@page import="servlets.GetPrograms"%>
<%@page import="servlets.ListChanges"%>
<%@page import="servlets.psijournal.GetMskByID"%>
<%@page import="servlets.psijournal.TuningStats"%>
<%@page import="servlets.psijournal.GetMachineByID"%>
<%@page import="Login.User"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>

<%!
    /* ===== Счётчики для карточек сводки (при ошибке БД возвращают -1) ===== */

    long dashCount(String sql) {
        long res = -1;
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery(sql);
                if (rs.next()) {
                    res = rs.getLong(1);
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return res;
    }

    /* ===== Выход годных ПСИ: [процент, всего годных, всего измерено] ===== */

    double[] dashYield() {
        double[] res = new double[]{-1.0, 0.0, 0.0};
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery("SELECT COALESCE(SUM(Good),0), COALESCE(SUM(alln),0) FROM psi_journal");
                if (rs.next()) {
                    double good = rs.getDouble(1);
                    double all = rs.getDouble(2);
                    res[1] = good;
                    res[2] = all;
                    if (all > 0) {
                        res[0] = Math.round(good * 1000.0 / all) / 10.0;
                    }
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return res;
    }

    /* ===== Последние записи журнала ПСИ: [MSK, Spc, Machine, Good, alln, Bad] ===== */

    Vector dashRecentPsi(int limit) {
        Vector rows = new Vector();
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery("SELECT MSK, Spc, Machine, Good, alln, Bad FROM psi_journal ORDER BY ID DESC LIMIT " + limit);
                while (rs.next()) {
                    Vector r = new Vector();
                    r.addElement(rs.getString(1));
                    r.addElement(rs.getString(2));
                    r.addElement(rs.getString(3));
                    r.addElement(rs.getString(4));
                    r.addElement(rs.getString(5));
                    r.addElement(rs.getString(6));
                    rows.addElement(r);
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return rows;
    }

    /* ===== Читаемые имена вместо идентификаторов (с возвратом к исходному значению) ===== */

    String dashMskName(String raw) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim();
        if (v.length() == 0) {
            return "";
        }
        // psi_journal.MSK хранит и ID МСК (число), и значение МСК из скана
        // штрихкода ('126-215-25' - не ID): lookup в MSSQL только для числа,
        // иначе MSSQL отвечает "Conversion failed ... to data type int",
        // значение выводится как есть (то же правило - в GetPsiJournal/GetUgolTable)
        boolean numeric = false;
        try {
            Long.parseLong(v);
            numeric = true;
        } catch (NumberFormatException ignored) { }
        if (numeric) {
            try {
                String nm = GetMskByID.getMsk(v);
                if (nm != null && nm.trim().length() > 0) {
                    return nm.trim();
                }
            } catch (Exception ignored) { }
        }
        return v;
    }

    String dashMachineName(String raw) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim();
        if (v.length() == 0) {
            return "";
        }
        try {
            String nm = GetMachineByID.get(v);
            if (nm != null && nm.trim().length() > 0) {
                return nm.trim();
            }
        } catch (Exception ignored) { }
        return v;
    }

    String dashEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer sb = new StringBuffer();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') {
                sb.append("&lt;");
            } else if (c == '>') {
                sb.append("&gt;");
            } else if (c == '&') {
                sb.append("&amp;");
            } else if (c == '"') {
                sb.append("&quot;");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    String dashFmtCount(long v) {
        return v >= 0 ? String.valueOf(v) : "—";
    }

    String dashFmtInt(String raw) {
        if (raw == null) {
            return "0";
        }
        String v = raw.trim();
        if (v.length() == 0) {
            return "0";
        }
        return v;
    }
%>

<%
    /* ===== Пользователь или гостевой режим ===== */

    User loginUser = (User) session.getAttribute("loginuser");
    boolean dashGuest = true;
    String dashTitle = "Портал производства НПК-2";
    String dashSubtitle = "АО «Морион» · НПК-2 · Гостевой режим (для изменения записей выполните вход)";
    String dashWho = "";
    String dashWhoSub = "";
    if (loginUser != null && loginUser.getName() != null && loginUser.getName().trim().length() > 0) {
        dashGuest = false;
        String fn = loginUser.getFName() == null ? "" : loginUser.getFName().trim();
        String nm = loginUser.getName() == null ? "" : loginUser.getName().trim();
        String pn = loginUser.getPName() == null ? "" : loginUser.getPName().trim();
        String post = loginUser.getOtdel() == null ? "" : loginUser.getOtdel().trim();
        dashTitle = ("Добро пожаловать, " + fn + " " + nm).trim();
        dashSubtitle = post.length() > 0 ? ("АО «Морион» · НПК-2 · " + post) : "АО «Морион» · НПК-2";
        String ini1 = nm.length() > 0 ? nm.substring(0, 1) + "." : "";
        String ini2 = pn.length() > 0 ? pn.substring(0, 1) + "." : "";
        dashWho = (fn + " " + ini1 + " " + ini2).trim();
        dashWhoSub = post.length() > 0 ? (post + " · Ур. " + loginUser.getAccessLevel()) : ("Ур. " + loginUser.getAccessLevel());
    }

    /* ===== Статистика сводки ===== */

    long stActiveMsk = dashCount("SELECT COUNT(DISTINCT MSK) FROM psi_journal");
    long stPsiRecords = dashCount("SELECT COUNT(*) FROM psi_journal");
    long stMarkerQueue = dashCount("SELECT COUNT(*) FROM marker");
    long stTotalRes = dashCount("SELECT COUNT(*) FROM psidata");
    double[] stYield = dashYield();

    String yieldText = "—";
    String yieldTone = "tone-accent";
    if (stYield[0] >= 0) {
        yieldText = String.format(java.util.Locale.US, "%.1f%%", stYield[0]);
        yieldTone = stYield[0] >= 90 ? "tone-ok" : "tone-warn";
    }
    String resHint = stTotalRes >= 0
            ? ("Из " + stTotalRes + " резонаторов в выборке")
            : "По всем записям журнала ПСИ";

    Vector recentPsi = dashRecentPsi(5);

    /* ===== Точность настройки по последним измеренным МСК ===== */
    /* Отклонение частоты (F0) от номинала спецификации в ppm, как в
       DashBoard_New/FrequencyMeasure; единицы psidata распознаются
       по медиане (Гц/кГц/МГц). Считается по 10 последним МСК из psi_journal. */

    TuningStats.Result dashTuning = new TuningStats.Result();
    try {
        dashTuning = TuningStats.lastMeasured(10, 300);
    } catch (Exception ignored) { }

    String tunMeanAbs = "—";
    {
        double sum = 0;
        int cnt = 0;
        for (int i = 0; i < dashTuning.parties.size(); i++) {
            if (dashTuning.parties.get(i).n > 0) {
                sum += Math.abs(dashTuning.parties.get(i).meanPpm);
                cnt++;
            }
        }
        if (cnt > 0) {
            tunMeanAbs = TuningStats.fmt(sum / cnt) + " ppm";
        }
    }

    /* ===== Последние изменения по модулям (как на прежней главной) ===== */

    Vector updates = new Vector();
    try {
        GetPrograms gp = new GetPrograms();
        ListChanges lc = new ListChanges();
        Vector progs = gp.getType();
        for (int i = 0; i < progs.size(); i++) {
            Vector row = (Vector) progs.get(i);
            int pid = Integer.parseInt(row.get(0).toString());
            String pname = row.get(1).toString();
            Vector lines = lc.list(pid);
            if (lines.size() > 0) {
                Vector last = (Vector) lines.get(lines.size() - 1);
                Vector u = new Vector();
                u.addElement(pname);
                u.addElement(last.get(0) == null ? "" : last.get(0).toString());
                u.addElement(last.get(1) == null ? "" : last.get(1).toString());
                updates.addElement(u);
            }
        }
    } catch (Exception ignored) { }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Информационный портал НПК-2 — Главная сводка</title>
    <meta name="description" content="Публичная сводка производственного портала НПК-2 (АО «Морион»): журнал ПСИ, маркировка, документы и обновления модулей.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400;500;600;700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
</head>
<body class="dash">
<div class="dash-app">
    <button class="dash-backdrop" id="backdrop" type="button" aria-label="Закрыть меню"></button>

    <aside class="dash-sidebar" id="sidebar">
        <div class="dash-sidebar-head">
            <a class="dash-brand" href="index.jsp">Морион НПК-2</a>
            <button class="close-menu" id="closeMenu" type="button" aria-label="Закрыть меню">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>
            </button>
        </div>
        <nav class="dash-nav">
            <div class="dash-nav-section">
                <div class="dash-nav-title">Портал</div>
                <a class="dash-nav-link active" href="index.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                    <span>Главная сводка</span>
                </a>
                <a class="dash-nav-link" href="filearchive.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="5" rx="1"/><path d="M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8"/><path d="M10 12h4"/></svg>
                    <span>Файловый архив</span>
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Производство и ПСИ</div>
                <a class="dash-nav-link" href="psi.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="2" width="8" height="4" rx="1" ry="1"/><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/><path d="M12 11h4"/><path d="M12 16h4"/><path d="M8 11h.01"/><path d="M8 16h.01"/></svg>
                    <span>Журналы ПСИ и угла</span>
                </a>
                <a class="dash-nav-link" href="marker.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z"/><circle cx="7.5" cy="7.5" r="0.5" fill="currentColor"/></svg>
                    <span>Маркировка и ШК</span>
                </a>
                <a class="dash-nav-link" href="sbor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3v18h18M7 15l4-4 3 3 5-5"/></svg>
                    <span>Сбор данных</span>
                    
                </a>
                <a class="dash-nav-link" href="stats.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Статистика изделий</span>
                    
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Справочники</div>
                <a class="dash-nav-link" href="nomenklatura.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14a9 3 0 0 0 18 0V5"/><path d="M3 12a9 3 0 0 0 18 0"/></svg>
                    <span>Номенклатура</span>
                </a>
                <a class="dash-nav-link" href="tu.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83Z"/><path d="m22 17.65-9.17 4.16a2 2 0 0 1-1.66 0L2 17.65"/><path d="m22 12.65-9.17 4.16a2 2 0 0 1-1.66 0L2 12.65"/></svg>
                    <span>ТУ</span>
                </a>
                <a class="dash-nav-link" href="specs.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m4 7h16m-10 4h10M4 7v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7M4 7l2-4h6l2 4"/></svg>
                    <span>Спецификации</span>
                    
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Документы и П.О.</div>
                <a class="dash-nav-link" href="documents.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z"/><path d="M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z"/></svg>
                    <span>Документы</span>
                </a>
                <a class="dash-nav-link" href="changes.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/></svg>
                    <span>Изменения</span>
                </a>
                <a class="dash-nav-link" href="software.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="4" width="16" height="16" rx="2"/><rect x="9" y="9" width="6" height="6"/><path d="M15 2v2"/><path d="M15 20v2"/><path d="M2 15h2"/><path d="M2 9h2"/><path d="M20 15h2"/><path d="M20 9h2"/><path d="M9 2v2"/><path d="M9 20v2"/></svg>
                    <span>Программное обеспечение</span>
                </a>
            </div>
            <div class="dash-nav-section">
                <div class="dash-nav-title">Система</div>
                <a class="dash-nav-link" href="monitor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Синхронизация и установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>

                <a class="dash-nav-link" href="setupFiles.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><polyline points="13 2 13 9 20 9"/></svg>
                    <span>Файлы установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="w2200.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="14" rx="2"/><path d="M8 21h8"/><path d="m12 17 0 4"/></svg>
                    <span>Состояние W2200</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="servercheck.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Проверка серверов</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="logs.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><line x1="16" y1="13" x2="8" y2="13"/><line x1="16" y1="17" x2="8" y2="17"/><line x1="10" y1="9" x2="8" y2="9"/></svg>
                    <span>Журнал операций</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
                <a class="dash-nav-link" href="registration.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><line x1="19" y1="8" x2="19" y2="14"/><line x1="22" y1="11" x2="16" y2="11"/></svg>
                    <span>Регистрация</span>
                </a>
                <a class="dash-nav-link" href="sync.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                    <span>Синхронизация БД</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>
            </div>
        </nav>
        <div class="dash-sidebar-foot">
            <% if (dashGuest) { %>
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm">Гостевой режим</div>
                    <div class="sub">Только просмотр данных</div>
                </div>
                <a class="btn btn-primary btn-sm" href="login.jsp">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                    Вход
                </a>
            </div>
            <% } else { %>
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm"><%= dashEsc(dashWho) %></div>
                    <div class="sub"><%= dashEsc(dashWhoSub) %></div>
                </div>
                <a class="btn-icon btn-sm" href="login.jsp" title="Сменить пользователя">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                </a>
            </div>
            <% } %>
        </div>
    </aside>

    <div class="dash-main">
        <header class="dash-topbar">
            <button class="burger" id="openMenu" type="button" aria-label="Открыть навигацию">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="4" x2="20" y1="6" y2="6"/><line x1="4" x2="20" y1="12" y2="12"/><line x1="4" x2="20" y1="18" y2="18"/></svg>
            </button>
            <div class="dash-crumb">
                <span class="sect">Портал</span>
                <span class="sep">/</span>
                <span class="label">Главная сводка</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <% if (dashGuest) { %>
            <a class="btn btn-primary btn-login" href="login.jsp">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                Вход
            </a>
            <% } else { %>
            <span class="dash-userchip"><%= dashEsc(dashWho) %></span>
            <% } %>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1><%= dashEsc(dashTitle) %></h1>
                    <p class="subtitle"><%= dashEsc(dashSubtitle) %></p>
                </div>
                <div class="actions">
                    <% if (dashGuest) { %>
                    <a class="btn btn-primary" href="login.jsp">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                        Вход в портал
                    </a>
                    <% } %>
                    <button class="btn btn-ghost" type="button" onclick="location.reload()">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                        Обновить сводку
                    </button>
                </div>
            </div>

            <div class="dash-stats">
                <div class="stat-card">
                    <div class="stat-label">Активные партии МСК</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-accent"><%= dashFmtCount(stActiveMsk) %></span>
                        <span class="stat-unit">партий</span>
                    </div>
                    <div class="stat-hint">В базе измерений ПСИ</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Выход годных ПСИ</div>
                    <div class="stat-value-row">
                        <span class="stat-value <%= yieldTone %>"><%= yieldText %></span>
                    </div>
                    <div class="stat-hint"><%= dashEsc(resHint) %></div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Очередь маркировки</div>
                    <div class="stat-value-row">
                        <span class="stat-value"><%= dashFmtCount(stMarkerQueue) %></span>
                        <span class="stat-unit">заданий</span>
                    </div>
                    <div class="stat-hint">Готовых и в обработке</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Записей в журнале ПСИ</div>
                    <div class="stat-value-row">
                        <span class="stat-value"><%= dashFmtCount(stPsiRecords) %></span>
                        <span class="stat-unit">записей</span>
                    </div>
                    <div class="stat-hint">Всего измерений в базе</div>
                </div>
            </div>

            <div class="dash-modules">
                <a class="module-card" href="psi.jsp">
                    <div>
                        <div class="ttl">
                            <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="2" width="8" height="4" rx="1" ry="1"/><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/><path d="M12 11h4"/><path d="M12 16h4"/><path d="M8 11h.01"/><path d="M8 16h.01"/></svg>
                            <span>Журналы ПСИ и угла</span>
                        </div>
                        <p class="dsc">Проверки изделий, контроль брака и угол среза</p>
                    </div>
                    <svg class="chev" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m9 18 6-6-6-6"/></svg>
                </a>
                <a class="module-card" href="marker.jsp">
                    <div>
                        <div class="ttl">
                            <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z"/><circle cx="7.5" cy="7.5" r="0.5" fill="currentColor"/></svg>
                            <span>Маркировка</span>
                        </div>
                        <p class="dsc">Задания и штрихкоды МСК</p>
                    </div>
                    <svg class="chev" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m9 18 6-6-6-6"/></svg>
                </a>
                <a class="module-card" href="filearchive.jsp">
                    <div>
                        <div class="ttl">
                            <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="5" rx="1"/><path d="M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8"/><path d="M10 12h4"/></svg>
                            <span>Файловый архив</span>
                        </div>
                        <p class="dsc">ZIP-архивы измерений с установок</p>
                    </div>
                    <svg class="chev" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m9 18 6-6-6-6"/></svg>
                </a>
                <a class="module-card" href="monitor.jsp">
                    <div>
                        <div class="ttl">
                            <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                            <span>Синхронизация и установки</span>
                        </div>
                        <p class="dsc">Дашборд синхронизации и работы установок</p>
                    </div>
                    <svg class="chev" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m9 18 6-6-6-6"/></svg>
                </a>
                <a class="module-card" href="w2200.jsp">
                    <div>
                        <div class="ttl">
                            <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="14" rx="2"/><path d="M8 21h8"/><path d="m12 17 0 4"/></svg>
                            <span>Состояние W2200</span>
                        </div>
                        <p class="dsc">Камеры: работаем/стоим, Set/Actual, скриншоты экрана</p>
                    </div>
                    <svg class="chev" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m9 18 6-6-6-6"/></svg>
                </a>
            </div>

            <div class="dash-grid-bottom" style="grid-template-columns:1fr; margin-bottom:20px">
                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Точность настройки по последним измеренным МСК</h2>
                        <a class="dash-card-link" href="psi.jsp">Журналы ПСИ и угла</a>
                    </div>
                    <div class="table-wrap">
                        <table class="dash-table">
                            <thead>
                                <tr>
                                    <th>Партия</th>
                                    <th>Изделие</th>
                                    <th>Номинал</th>
                                    <th style="text-align:right">Измерений</th>
                                    <th style="text-align:right">Среднее</th>
                                    <th style="text-align:right">Мин / макс</th>
                                    <th>В норме</th>
                                </tr>
                            </thead>
                            <tbody>
                            <% if (dashTuning.parties.isEmpty()) { %>
                                <tr>
                                    <td colspan="7">
                                        <div class="dash-empty"><%= dashTuning.note.length() > 0 ? dashEsc(dashTuning.note) : "Нет данных по последним МСК" %></div>
                                    </td>
                                </tr>
                            <% } else {
                                   for (int i = 0; i < dashTuning.parties.size(); i++) {
                                       TuningStats.Party tp = dashTuning.parties.get(i);
                                       String tunParty = tp.partyNo.length() > 0 ? tp.partyNo : tp.mskId;
                                       String tunNormTxt = "нет";
                                       boolean hasNorm = tp.norm != null && tp.inNorm >= 0;
                                       if (hasNorm) {
                                           tunNormTxt = TuningStats.fmt(tp.norm[0]) + "…" + TuningStats.fmt(tp.norm[1]);
                                       }
                                       String tunInNorm = "—";
                                       String tunCls = "";
                                       if (hasNorm && tp.n > 0) {
                                           double pct = tp.inNorm * 100.0 / tp.n;
                                           tunInNorm = tp.inNorm + "/" + tp.n
                                                   + " (" + String.format(java.util.Locale.US, "%.0f%%", Double.valueOf(pct)) + ")";
                                           tunCls = pct >= 95 ? "yield-ok" : (pct >= 80 ? "yield-mid" : "yield-bad");
                                       }
                                       String tunRange = (tp.n > 0)
                                               ? TuningStats.fmt(tp.minPpm) + " … " + TuningStats.fmt(tp.maxPpm)
                                               : "—";
                            %>
                                <tr>
                                    <td class="c-mono"><%= dashEsc(tunParty) %></td>
                                    <td><%= dashEsc(tp.item) %></td>
                                    <td class="c-mut"><%= tp.nominalKhz > 0 ? dashEsc(TuningStats.fmt(tp.nominalKhz) + " кГц") + (hasNorm ? " · норма " + dashEsc(tunNormTxt) + " ppm" : "") : dashEsc(tp.spec.length() > 0 ? tp.spec + " (номинала нет)" : "—") %></td>
                                    <td class="c-num"><%= tp.n %></td>
                                    <td class="c-num"><%= tp.n > 0 ? dashEsc((tp.meanPpm >= 0 ? "+" : "") + TuningStats.fmt(tp.meanPpm)) : "—" %></td>
                                    <td class="c-num c-mut"><%= dashEsc(tunRange) %></td>
                                    <td><%= tunCls.length() > 0 ? "<span class=\"yield-b " + tunCls + "\">" + dashEsc(tunInNorm) + "</span>" : dashEsc(tunInNorm) %></td>
                                </tr>
                            <%   }
                                   } %>
                            </tbody>
                        </table>
                    </div>
                    <div class="dash-card-foot" style="padding:10px 16px;font-size:12px;color:var(--muted)">
                        Отклонение частоты (F0) от номинала спецификации в ppm<%= dashTuning.parametr.length() > 0 ? " · колонка «" + dashEsc(dashTuning.parametr) + "»" : "" %>
                        · среднее по партиям |Δ| <%= dashEsc(tunMeanAbs) %>
                    </div>
                </div>
            </div>

            <div class="dash-grid-bottom">
                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Последние записи журнала ПСИ</h2>
                        <a class="dash-card-link" href="psi.jsp">Открыть журналы</a>
                    </div>
                    <div class="table-wrap">
                        <table class="dash-table">
                            <thead>
                                <tr>
                                    <th>МСК</th>
                                    <th>Спецификация</th>
                                    <th>Установка</th>
                                    <th style="text-align:right">Годных</th>
                                    <th>Статус</th>
                                </tr>
                            </thead>
                            <tbody>
                            <% if (recentPsi.isEmpty()) { %>
                                <tr>
                                    <td colspan="5">
                                        <div class="dash-empty">Нет записей в журнале ПСИ</div>
                                    </td>
                                </tr>
                            <% } else {
                                   for (int i = 0; i < recentPsi.size(); i++) {
                                       Vector rowPsi = (Vector) recentPsi.get(i);
                                       String pMsk = dashMskName((String) rowPsi.get(0));
                                       String pSpc = rowPsi.get(1) == null ? "" : ((String) rowPsi.get(1)).trim();
                                       String pMachine = dashMachineName((String) rowPsi.get(2));
                                       String pGood = dashFmtInt((String) rowPsi.get(3));
                                       String pAll = dashFmtInt((String) rowPsi.get(4));
                                       String pBadRaw = rowPsi.get(5) == null ? "0" : ((String) rowPsi.get(5)).trim();
                                       int pBad = 0;
                                       try { pBad = Integer.parseInt(pBadRaw); } catch (Exception e2) { pBad = 0; }
                            %>
                                <tr>
                                    <td class="c-mono"><%= dashEsc(pMsk) %></td>
                                    <td><%= dashEsc(pSpc) %></td>
                                    <td class="c-mut"><%= dashEsc(pMachine) %></td>
                                    <td class="c-num"><%= dashEsc(pGood) %>/<%= dashEsc(pAll) %></td>
                                    <td>
                                        <% if (pBad > 0) { %>
                                        <span class="status bad">
                                            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="m15 9-6 6"/><path d="m9 9 6 6"/></svg>
                                            Брак
                                        </span>
                                        <% } else { %>
                                        <span class="status ok">
                                            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg>
                                            Годен
                                        </span>
                                        <% } %>
                                    </td>
                                </tr>
                            <%   }
                               } %>
                            </tbody>
                        </table>
                    </div>
                </div>

                <div class="dash-card dash-updates">
                    <div class="dash-card-head">
                        <h2>Обновления модулей</h2>
                        <a class="dash-card-link" href="changes.jsp">Все изменения</a>
                    </div>
                    <div>
                        <% if (updates.isEmpty()) { %>
                        <div class="dash-empty">Нет данных об обновлениях</div>
                        <% } else {
                               for (int i = 0; i < updates.size(); i++) {
                                   Vector upd = (Vector) updates.get(i);
                        %>
                        <div class="upd-item">
                            <div class="upd-row">
                                <span class="upd-name"><%= dashEsc((String) upd.get(0)) %></span>
                                <span class="upd-date"><%= dashEsc((String) upd.get(2)) %></span>
                            </div>
                            <p class="upd-desc"><%= dashEsc((String) upd.get(1)) %></p>
                        </div>
                        <%   }
                           } %>
                    </div>
                </div>
            </div>
        </main>

        <footer class="dash-footer">АО «Морион» · НПК-2 · Информационный портал</footer>
    </div>
</div>

<script>
(function () {
    'use strict';

    /* Клиентские часы в шапке */
    var clock = document.getElementById('clock');
    function pad(n) { return n < 10 ? '0' + n : '' + n; }
    function tick() {
        if (!clock) { return; }
        var d = new Date();
        clock.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }
    tick();
    setInterval(tick, 1000);

    /* Переключение светлой/тёмной темы (как в Main-Main_test) */
    var themeBtn = document.getElementById('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var dark = document.documentElement.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }

    /* Мобильное меню */
    var sidebar = document.getElementById('sidebar');
    var backdrop = document.getElementById('backdrop');
    var openBtn = document.getElementById('openMenu');
    var closeBtn = document.getElementById('closeMenu');
    function closeMenu() {
        sidebar.classList.remove('open');
        backdrop.classList.remove('show');
    }
    if (openBtn) {
        openBtn.addEventListener('click', function () {
            sidebar.classList.add('open');
            backdrop.classList.add('show');
        });
    }
    if (closeBtn) { closeBtn.addEventListener('click', closeMenu); }
    if (backdrop) { backdrop.addEventListener('click', closeMenu); }
})();
</script>
</body>
</html>
