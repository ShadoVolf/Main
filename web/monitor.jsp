<%--
    Document   : monitor
    Created on : 19.12.2026
    Author     : НПК-2
    Дашборд синхронизации и работы установок.
    Реал-тайм сводка по данным, которые есть в базе Main:
    - работа установок: запись ZIP-архивов в archive_files (по установкам);
    - логи синхронизации db_sync_log и db_mssql_sync_log (как в DB_SYNC.jsp);
    - ошибки сервера из ErrorLog.
    Доступ — как у DB_SYNC.jsp: уровень доступа <= 1 (администратор).
--%>

<%@page import="java.util.Vector"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.sql.Connection"%>
<%@page import="java.sql.Statement"%>
<%@page import="java.sql.ResultSet"%>
<%@page import="Admin.DB.Connect.Connect"%>
<%@page import="servlets.GetMachineByID"%>
<%@page import="Login.User"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>

<%!
    /* ===== Экранирование HTML ===== */

    String moEsc(String s) {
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

    /* ===== Запрос списка строк (при ошибке БД возвращает пустой список) ===== */

    Vector moRows(String sql, int colCount) {
        Vector rows = new Vector();
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery(sql);
                while (rs.next()) {
                    Vector r = new Vector();
                    for (int c = 1; c <= colCount; c++) {
                        String v = rs.getString(c);
                        r.addElement(v == null ? "" : v);
                    }
                    rows.addElement(r);
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return rows;
    }

    /* ===== Запрос одного значения ===== */

    String moOne(String sql) {
        String res = null;
        try {
            Connection base = Connect.getConnection("mySql");
            if (base != null) {
                Statement st = base.createStatement();
                ResultSet rs = st.executeQuery(sql);
                if (rs.next()) {
                    res = rs.getString(1);
                }
                rs.close();
                st.close();
                base.close();
            }
        } catch (Exception ignored) { }
        return res;
    }

    /* ===== "yyyy-MM-dd" -> "dd.MM.yy" ===== */

    String moFmtDay(String ymd) {
        if (ymd == null || ymd.length() == 0) {
            return "—";
        }
        if (ymd.length() >= 10) {
            return ymd.substring(8, 10) + "." + ymd.substring(5, 7) + "." + ymd.substring(2, 4);
        }
        return ymd;
    }

    /* ===== Сколько дней назад была запись (-1 = неизвестно) ===== */

    int moDaysAgo(String ymd) {
        if (ymd == null || ymd.length() < 10) {
            return -1;
        }
        try {
            java.text.SimpleDateFormat inFmt = new java.text.SimpleDateFormat("yyyy-MM-dd");
            java.util.Date d = inFmt.parse(ymd.substring(0, 10));
            long diff = System.currentTimeMillis() - d.getTime();
            return (int) (diff / 86400000L);
        } catch (Exception e) {
            return -1;
        }
    }

    /* ===== Читаемое имя установки ===== */

    String moMachineName(String raw) {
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
%>

<%
    /* ===== Доступ: уровень <= 1 (как у DB_SYNC.jsp) ===== */

    User loginUser = (User) session.getAttribute("loginuser");
    if (loginUser == null || loginUser.getName() == null || loginUser.getName().trim().length() == 0
            || loginUser.getAccessLevel() > 1) {
        response.sendRedirect("login.jsp");
        return;
    }

    String dashWho = "";
    String dashWhoSub = "";
    {
        String fn = loginUser.getFName() == null ? "" : loginUser.getFName().trim();
        String nm = loginUser.getName() == null ? "" : loginUser.getName().trim();
        String pn = loginUser.getPName() == null ? "" : loginUser.getPName().trim();
        String post = loginUser.getOtdel() == null ? "" : loginUser.getOtdel().trim();
        String ini1 = nm.length() > 0 ? nm.substring(0, 1) + "." : "";
        String ini2 = pn.length() > 0 ? pn.substring(0, 1) + "." : "";
        dashWho = (fn + " " + ini1 + " " + ini2).trim();
        dashWhoSub = post.length() > 0 ? (post + " · Ур. " + loginUser.getAccessLevel()) : ("Ур. " + loginUser.getAccessLevel());
    }

    /* ===== Сводные показатели архива установок ===== */

    long kpiFiles = -1;
    long kpiMachines = -1;
    String kpiLastDay = null;
    {
        Vector row = moRows("SELECT COUNT(*), COUNT(DISTINCT `Machine`), MAX(CONCAT(`Year`,'-',`Month`,'-',`Date`)) FROM archive_files", 3);
        if (row.size() > 0) {
            Vector v = (Vector) row.get(0);
            try { kpiFiles = Long.parseLong(((String) v.get(0)).trim()); } catch (Exception ignored) { }
            try { kpiMachines = Long.parseLong(((String) v.get(1)).trim()); } catch (Exception ignored) { }
            kpiLastDay = (String) v.get(2);
        }
    }
    long kpiErrors = -1;
    {
        String ec = moOne("SELECT COUNT(*) FROM ErrorLog");
        if (ec != null) {
            try { kpiErrors = Long.parseLong(ec.trim()); } catch (Exception ignored) { }
        }
    }

    /* ===== Работа установок: файлы и последняя запись ===== */

    Vector machines = moRows("SELECT `Machine`, COUNT(*), MAX(CONCAT(`Year`,'-',`Month`,'-',`Date`)) FROM archive_files GROUP BY `Machine` ORDER BY 3 DESC", 3);

    /* ===== Логи синхронизации и ошибки ===== */

    Vector syncLog = moRows("SELECT `time`, `log` FROM db_sync_log ORDER BY `ID` DESC LIMIT 10", 2);
    Vector mssqlLog = moRows("SELECT `time`, `log` FROM db_mssql_sync_log ORDER BY `ID` DESC LIMIT 10", 2);
    Vector errLog = moRows("SELECT `Date`, `Type`, `Message`, `IP` FROM ErrorLog ORDER BY `ID` DESC LIMIT 10", 4);
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Дашборд синхронизации и работы установок</title>
    <meta name="description" content="Дашборд синхронизации и работы установок НПК-2: запись файлов с установок, логи синхронизации MySQL/MSSQL, ошибки сервера.">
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
                <a class="dash-nav-link" href="index.jsp">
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
                <a class="dash-nav-link" href="MeasureSelect?Select=1">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="2" width="8" height="4" rx="1" ry="1"/><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/><path d="M12 11h4"/><path d="M12 16h4"/><path d="M8 11h.01"/><path d="M8 16h.01"/></svg>
                    <span>Журнал ПСИ</span>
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
                <a class="dash-nav-link active" href="monitor.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 12h-4l-3 9L9 3l-3 9H2"/></svg>
                    <span>Синхронизация и установки</span>
                    <span class="dash-nav-note">Допуск</span>
                </a>

                <a class="dash-nav-link" href="setupFiles.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><polyline points="13 2 13 9 20 9"/></svg>
                    <span>Файлы установки</span>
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
                <a class="dash-nav-link" href="DB_SYNC.jsp">
                    <svg class="ico" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                    <span>DB_SYNC</span>
                </a>
            </div>
        </nav>
        <div class="dash-sidebar-foot">
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm"><%= moEsc(dashWho) %></div>
                    <div class="sub"><%= moEsc(dashWhoSub) %></div>
                </div>
                <a class="btn-icon btn-sm" href="login.jsp" title="Сменить пользователя">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><polyline points="10 17 15 12 15 12 10 7"/><line x1="15" y1="12" x2="3" y2="12"/></svg>
                </a>
            </div>
        </div>
    </aside>

    <div class="dash-main">
        <header class="dash-topbar">
            <button class="burger" id="openMenu" type="button" aria-label="Открыть навигацию">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="4" x2="20" y1="6" y2="6"/><line x1="4" x2="20" y1="12" y2="12"/><line x1="4" x2="20" y1="18" y2="18"/></svg>
            </button>
            <div class="dash-crumb">
                <span class="sect">Система</span>
                <span class="sep">/</span>
                <span class="label">Синхронизация и установки</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <span class="dash-userchip"><%= moEsc(dashWho) %></span>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Дашборд синхронизации и работы установок</h1>
                    <p class="subtitle">Запись ZIP-архивов с установок (archive_files), логи синхронизации MySQL / MSSQL и ошибки сервера (ErrorLog)</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="index.jsp">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                        На главную
                    </a>
                    <a class="btn btn-ghost" href="sync.jsp" title="Управление синхронизацией MySQL ↔ MSSQL и живой лог">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                        Синхронизация БД
                    </a>
                    <a class="btn btn-ghost" href="psiInstallations.jsp" title="Дашборд ПСИ — Установки: состояние синхронизации установок">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="7" height="7" x="3" y="3" rx="1"/><rect width="7" height="7" x="14" y="3" rx="1"/><rect width="7" height="7" x="14" y="14" rx="1"/><rect width="7" height="7" x="3" y="14" rx="1"/></svg>
                        ПСИ — Установки
                    </a>
                    <a class="btn btn-ghost" href="w2200.jsp" title="Состояние установки W2200: камеры, температуры, скриншоты">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="3" width="20" height="14" rx="2"/><path d="M8 21h8"/><path d="m12 17 0 4"/></svg>
                        Состояние W2200
                    </a>
                    <button class="btn btn-ghost" type="button" id="autoBtn">
                        Автообновление: выкл
                    </button>
                    <button class="btn btn-ghost" type="button" onclick="location.reload()">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                        Обновить
                    </button>
                </div>
            </div>

            <div class="dash-stats">
                <div class="stat-card">
                    <div class="stat-label">Файлов в архиве</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-accent"><%= kpiFiles >= 0 ? String.valueOf(kpiFiles) : "—" %></span>
                        <span class="stat-unit">файлов</span>
                    </div>
                    <div class="stat-hint">ZIP-архивы измерений установок</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Установок пишет данные</div>
                    <div class="stat-value-row">
                        <span class="stat-value"><%= kpiMachines >= 0 ? String.valueOf(kpiMachines) : "—" %></span>
                        <span class="stat-unit">установок</span>
                    </div>
                    <div class="stat-hint">В таблице archive_files</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Последняя запись</div>
                    <div class="stat-value-row">
                        <span class="stat-value tone-ok"><%= moEsc(moFmtDay(kpiLastDay)) %></span>
                    </div>
                    <div class="stat-hint">Дата последнего файла с установок</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Ошибок в ErrorLog</div>
                    <div class="stat-value-row">
                        <span class="stat-value <%= kpiErrors == 0 ? "tone-ok" : "tone-warn" %>"><%= kpiErrors >= 0 ? String.valueOf(kpiErrors) : "—" %></span>
                    </div>
                    <div class="stat-hint">Ошибки сервера приложений</div>
                </div>
            </div>

            <div class="dash-grid-bottom">
                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Работа установок</h2>
                        <a class="dash-card-link" href="filearchive.jsp">Файловый архив</a>
                    </div>
                    <div class="table-wrap">
                        <table class="dash-table">
                            <thead>
                                <tr>
                                    <th>Установка</th>
                                    <th style="text-align:right">Файлов</th>
                                    <th>Последняя запись</th>
                                    <th>Статус</th>
                                </tr>
                            </thead>
                            <tbody>
                            <% if (machines.isEmpty()) { %>
                                <tr>
                                    <td colspan="4">
                                        <div class="dash-empty">Нет данных о записи файлов с установок</div>
                                    </td>
                                </tr>
                            <% } else {
                                   for (int i = 0; i < machines.size(); i++) {
                                       Vector row = (Vector) machines.get(i);
                                       String mname = moMachineName((String) row.get(0));
                                       String cnt = ((String) row.get(1)).trim();
                                       String lastDay = (String) row.get(2);
                                       int days = moDaysAgo(lastDay);
                                       String cntTxt = "0";
                                       try { cntTxt = String.valueOf(Long.parseLong(cnt)); } catch (Exception e2) { }
                            %>
                                <tr>
                                    <td><%= moEsc(mname) %></td>
                                    <td class="c-num"><%= moEsc(cntTxt) %></td>
                                    <td class="c-mut"><%= moEsc(moFmtDay(lastDay)) %></td>
                                    <td>
                                        <% if (days >= 0 && days <= 1) { %>
                                        <span class="status ok">
                                            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg>
                                            Активна
                                        </span>
                                        <% } else if (days > 1) { %>
                                        <span class="status warn">
                                            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z"/><path d="M12 9v4"/><path d="M12 17h.01"/></svg>
                                            Нет записи <%= days %> дн.
                                        </span>
                                        <% } else { %>
                                        <span class="status neut">Нет данных</span>
                                        <% } %>
                                    </td>
                                </tr>
                            <%   }
                               } %>
                            </tbody>
                        </table>
                    </div>
                </div>

                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Лог синхронизации MySQL</h2>
                    </div>
                    <div style="padding: 12px 16px">
                        <% if (syncLog.isEmpty()) { %>
                        <div class="dash-empty">Нет записей в db_sync_log</div>
                        <% } else {
                               for (int i = 0; i < syncLog.size(); i++) {
                                   Vector rec = (Vector) syncLog.get(i);
                        %>
                        <div class="log-item">
                            <span class="t"><%= moEsc((String) rec.get(0)) %></span>
                            <span class="m"><%= moEsc((String) rec.get(1)) %></span>
                        </div>
                        <%   }
                           } %>
                    </div>
                </div>
            </div>

            <div class="dash-grid-bottom">
                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Ошибки сервера (ErrorLog)</h2>
                        <a class="dash-card-link" href="DB_SYNC.jsp">Панель DB_SYNC</a>
                    </div>
                    <div style="padding: 12px 16px">
                        <% if (errLog.isEmpty()) { %>
                        <div class="dash-empty">Нет записей об ошибках</div>
                        <% } else {
                               for (int i = 0; i < errLog.size(); i++) {
                                   Vector rec = (Vector) errLog.get(i);
                                   String m = (String) rec.get(2);
                                   String ip = (String) rec.get(3);
                                   if (ip != null && ip.trim().length() > 0) {
                                       m = m + " (" + ip.trim() + ")";
                                   }
                        %>
                        <div class="log-item">
                            <span class="t"><%= moEsc((String) rec.get(0)) %> · <%= moEsc((String) rec.get(1)) %></span>
                            <span class="m"><%= moEsc(m) %></span>
                        </div>
                        <%   }
                           } %>
                    </div>
                </div>

                <div class="dash-card">
                    <div class="dash-card-head">
                        <h2>Лог синхронизации MSSQL</h2>
                    </div>
                    <div style="padding: 12px 16px">
                        <% if (mssqlLog.isEmpty()) { %>
                        <div class="dash-empty">Нет записей в db_mssql_sync_log</div>
                        <% } else {
                               for (int i = 0; i < mssqlLog.size(); i++) {
                                   Vector rec = (Vector) mssqlLog.get(i);
                        %>
                        <div class="log-item">
                            <span class="t"><%= moEsc((String) rec.get(0)) %></span>
                            <span class="m"><%= moEsc((String) rec.get(1)) %></span>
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

    /* Переключение светлой/тёмной темы */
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

    /* Автообновление каждые 30 секунд */
    var autoBtn = document.getElementById('autoBtn');
    var autoOn = false;
    var autoTimer = null;
    function applyAuto() {
        if (autoTimer) { clearInterval(autoTimer); autoTimer = null; }
        if (autoOn) {
            autoTimer = setInterval(function () { location.reload(); }, 30000);
        }
        if (autoBtn) {
            autoBtn.classList.toggle('btn-primary', autoOn);
            autoBtn.classList.toggle('btn-ghost', !autoOn);
            autoBtn.textContent = autoOn ? 'Автообновление: вкл' : 'Автообновление: выкл';
        }
    }
    try { autoOn = localStorage.getItem('monitor_auto') === '1'; } catch (e) { }
    applyAuto();
    if (autoBtn) {
        autoBtn.addEventListener('click', function () {
            autoOn = !autoOn;
            try { localStorage.setItem('monitor_auto', autoOn ? '1' : '0'); } catch (e) { }
            applyAuto();
        });
    }
})();
</script>
</body>
</html>
