<%--
    Document   : filearchive
    Created on : 19.12.2026
    Author     : НПК-2
    Файловый архив установок: ZIP-архивы измерений (таблица archive_files).
    Дизайн — как у главной сводки. Фильтры Год/Месяц/Дата/Установка/Сортировка,
    каскад Год -> Месяц -> Дата через существующий сервлет GetDateArchive,
    данные через существующий класс servlets.archive.ArchiveData,
    200 записей на страницу. Скачивание — через сервлет servlets.archive.ArchiveFileDownload:
    если файла физически нет на текущем сервере, он автоматически скачивается
    с другого сервера приложений (ServerList, Type='Aplication') в папку архива
    и отдаётся пользователю.
--%>

<%@page import="java.util.Vector"%>
<%@page import="java.util.HashMap"%>
<%@page import="java.text.DecimalFormat"%>
<%@page import="servlets.archive.ArchiveData"%>
<%@page import="servlets.service.GetElementsArray"%>
<%@page import="servlets.psijournal.GetPsiMachine"%>
<%@page import="servlets.GetMachineByID"%>
<%@page import="Login.User"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>

<%!
    /* ===== Экранирование HTML ===== */

    String faEsc(String s) {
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

    /* ===== Параметр: только цифры, ограничение длины, иначе "0" ===== */

    String faSafeNum(String v, int maxLen) {
        if (v == null) {
            return "0";
        }
        String s = v.trim();
        if (s.length() == 0 || s.length() > maxLen) {
            return "0";
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return "0";
            }
        }
        return s;
    }

    /* ===== Параметр сортировки: только известные столбцы ===== */

    String faSafeSort(String v) {
        if (v == null) {
            return "ID";
        }
        String s = v.trim();
        if (s.equals("Name") || s.equals("dater") || s.equals("Machine") || s.equals("Size")) {
            return s;
        }
        return "ID";
    }

    String faNvl(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    /* ===== Читаемое имя установки (с возвратом к исходному значению) ===== */

    String faMachineName(String raw) {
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

    /* ===== Ссылка на страницу с сохранением фильтра ===== */

    String faQuery(String y, String m, String d, String mc, String st, int pg) {
        return "filearchive.jsp?year=" + y + "&month=" + m + "&date=" + d
                + "&machine=" + mc + "&sort=" + st + "&page=" + pg;
    }

    /* ===== Кодирование параметра ссылки (UTF-8 поддерживается любой JVM) ===== */

    String faUrlEncode(String v) {
        try {
            return java.net.URLEncoder.encode(v, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
%>

<%
    /* ===== Параметры фильтра (безопасные значения) ===== */

    String pYear = faSafeNum(request.getParameter("year"), 4);
    String pMonth = faSafeNum(request.getParameter("month"), 2);
    String pDate = faSafeNum(request.getParameter("date"), 2);
    String pMachine = faSafeNum(request.getParameter("machine"), 6);
    String pSort = faSafeSort(request.getParameter("sort"));
    int pPage = 1;
    try {
        pPage = Integer.parseInt(faSafeNum(request.getParameter("page"), 6));
    } catch (Exception ignored) { }
    if (pPage < 1) {
        pPage = 1;
    }

    /* ===== Данные архива (фильтр без Sort для подсчёта — как в прежней странице) ===== */

    HashMap countMap = new HashMap();
    countMap.put("Date", pDate);
    countMap.put("Month", pMonth);
    countMap.put("Year", pYear);
    countMap.put("Machine", pMachine);

    HashMap tableMap = new HashMap();
    tableMap.put("Date", pDate);
    tableMap.put("Month", pMonth);
    tableMap.put("Year", pYear);
    tableMap.put("Machine", pMachine);
    tableMap.put("Sort", pSort);

    ArchiveData ar = new ArchiveData();
    int totalRecords = 0;
    int totalPages = 1;
    Vector rows = new Vector();
    try {
        GetElementsArray cnt = new GetElementsArray("mySql", "archive_files");
        totalRecords = cnt.GetElementsCount(countMap).intValue();
        totalPages = (totalRecords / 200) + 1;
        if (pPage > totalPages) {
            pPage = totalPages;
        }
        tableMap.put("Page", String.valueOf(pPage));
        rows = ar.getTable(tableMap);
    } catch (Exception ignored) { }

    Vector years = new Vector();
    try {
        years = ar.getYear();
    } catch (Exception ignored) { }

    Vector machines = new Vector();
    try {
        machines = new GetPsiMachine().get();
    } catch (Exception ignored) { }

    /* ===== Пользователь или гостевой режим ===== */

    User loginUser = (User) session.getAttribute("loginuser");
    boolean dashGuest = true;
    String dashWho = "";
    if (loginUser != null && loginUser.getName() != null && loginUser.getName().trim().length() > 0) {
        dashGuest = false;
        String fn = loginUser.getFName() == null ? "" : loginUser.getFName().trim();
        String nm = loginUser.getName() == null ? "" : loginUser.getName().trim();
        String pn = loginUser.getPName() == null ? "" : loginUser.getPName().trim();
        String ini1 = nm.length() > 0 ? nm.substring(0, 1) + "." : "";
        String ini2 = pn.length() > 0 ? pn.substring(0, 1) + "." : "";
        dashWho = (fn + " " + ini1 + " " + ini2).trim();
    }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Файловый архив установок</title>
    <meta name="description" content="Файловый архив установок НПК-2: ZIP-архивы измерений, фильтры по году, месяцу, дате и установке.">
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
                <a class="dash-nav-link active" href="filearchive.jsp">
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
                    <div class="nm"><%= faEsc(dashWho) %></div>
                    <div class="sub">Смена пользователя</div>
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
                <span class="label">Файловый архив</span>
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
            <span class="dash-userchip"><%= faEsc(dashWho) %></span>
            <% } %>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Файловый архив установок</h1>
                    <p class="subtitle">Таблица archive_files: ZIP-архивы измерений с установок · 200 записей на страницу · скачивание с автовосстановлением файла с других серверов приложений</p>
                </div>
                <div class="actions">
                    <a class="btn btn-ghost" href="index.jsp">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                        На главную
                    </a>
                    <button class="btn btn-ghost" type="button" onclick="location.reload()">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>
                        Обновить
                    </button>
                </div>
            </div>

            <div class="dash-card dash-mb">
                <form class="dash-filters" action="filearchive.jsp" method="get">
                    <div class="dash-filter">
                        <label for="faYear">Год</label>
                        <select name="year" id="faYear">
                            <option value="0">Все</option>
                            <% for (int i = 0; i < years.size(); i++) {
                                   String yv = faNvl(years.get(i));
                                   if (yv.length() == 0) { continue; }
                            %>
                            <option value="<%= faEsc(yv) %>"<%= yv.equals(pYear) ? " selected" : "" %>><%= faEsc(yv) %></option>
                            <% } %>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <label for="faMonth">Месяц</label>
                        <select name="month" id="faMonth">
                            <option value="0"<%= "0".equals(pMonth) ? " selected" : "" %>>Все</option>
                            <% for (int m = 1; m <= 12; m++) {
                                   String mv = (m < 10 ? "0" : "") + m;
                            %>
                            <option value="<%= mv %>"<%= mv.equals(pMonth) ? " selected" : "" %>><%= mv %></option>
                            <% } %>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <label for="faDate">Дата</label>
                        <select name="date" id="faDate" data-selected="<%= faEsc(pDate) %>">
                            <option value="0">Все</option>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <label for="faMachine">Установка</label>
                        <select name="machine" id="faMachine">
                            <option value="0">Все</option>
                            <% for (int i = 0; i < machines.size(); i++) {
                                   Vector mm = (Vector) machines.get(i);
                                   if (mm.size() < 2) { continue; }
                                   String mid = faNvl(mm.get(0));
                                   String mname = faNvl(mm.get(1));
                            %>
                            <option value="<%= faEsc(mid) %>"<%= mid.equals(pMachine) ? " selected" : "" %>><%= faEsc(mname) %></option>
                            <% } %>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <label for="faSort">Сортировка</label>
                        <select name="sort" id="faSort">
                            <option value="ID"<%= pSort.equals("ID") ? " selected" : "" %>>№</option>
                            <option value="Name"<%= pSort.equals("Name") ? " selected" : "" %>>Название</option>
                            <option value="dater"<%= pSort.equals("dater") ? " selected" : "" %>>Дата изменения</option>
                            <option value="Machine"<%= pSort.equals("Machine") ? " selected" : "" %>>Установка</option>
                            <option value="Size"<%= pSort.equals("Size") ? " selected" : "" %>>Размер</option>
                        </select>
                    </div>
                    <button class="btn btn-primary" type="submit">Применить</button>
                    <span class="total">Всего файлов: <%= totalRecords %></span>
                </form>
            </div>

            <div class="dash-card">
                <div class="dash-card-head">
                    <h2>Архив измерительных файлов</h2>
                    <span class="dash-card-link" style="cursor:default">Страница <%= pPage %> из <%= totalPages %></span>
                </div>
                <div class="table-wrap">
                    <table class="dash-table">
                        <thead>
                            <tr>
                                <th>№</th>
                                <th>Название</th>
                                <th>Дата изменения</th>
                                <th style="text-align:right">Размер</th>
                                <th>Установка</th>
                                <th>Файл</th>
                            </tr>
                        </thead>
                        <tbody>
                        <% if (rows.isEmpty()) { %>
                            <tr>
                                <td colspan="6">
                                    <div class="dash-empty">Нет файлов по выбранным условиям фильтра</div>
                                </td>
                            </tr>
                        <% } else {
                               DecimalFormat df = new DecimalFormat("0.0");
                               for (int i = 0; i < rows.size(); i++) {
                                   HashMap r = (HashMap) rows.get(i);
                                   String rid = faNvl(r.get("ID"));
                                   String name = faNvl(r.get("Name"));
                                   String dater = faNvl(r.get("dater"));
                                   String sizeRaw = faNvl(r.get("Size"));
                                   String machineName = faMachineName(faNvl(r.get("Machine")));
                                   String path = faNvl(r.get("Path"));
                                   String sizeTxt = "—";
                                   try {
                                       sizeTxt = df.format(Double.parseDouble(sizeRaw) / 1024.0) + " КБ";
                                   } catch (Exception e2) { sizeTxt = "—"; }
                                   String href = null;
                                   if (name.length() > 0) {
                                       /* Скачивание через сервлет ArchiveFileDownload: если файла
                                          физически нет на текущем сервере, он восстанавливается
                                          с другого сервера приложений (ServerList) */
                                       href = "ArchiveFileDownload?Name=" + faUrlEncode(name)
                                               + "&Path=" + faUrlEncode(path);
                                   }
                        %>
                            <tr>
                                <td class="c-mono"><%= faEsc(rid) %></td>
                                <td class="c-mono"><%= faEsc(name) %></td>
                                <td class="c-mut"><%= faEsc(dater) %></td>
                                <td class="c-num"><%= faEsc(sizeTxt) %></td>
                                <td><%= faEsc(machineName) %></td>
                                <td>
                                    <% if (href != null) { %>
                                    <a class="dl-link" href="<%= faEsc(href) %>">
                                        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg>
                                        Скачать
                                    </a>
                                    <% } else { %>
                                    <span class="dl-off">—</span>
                                    <% } %>
                                </td>
                            </tr>
                        <%   }
                           } %>
                        </tbody>
                    </table>
                </div>
                <% if (totalPages > 1) { %>
                <div class="dash-pager">
                    <% if (pPage > 1) { %>
                    <a class="dash-pg" href="<%= faQuery(pYear, pMonth, pDate, pMachine, pSort, 1) %>">« Первая</a>
                    <a class="dash-pg" href="<%= faQuery(pYear, pMonth, pDate, pMachine, pSort, pPage - 1) %>">← Назад</a>
                    <% } else { %>
                    <span class="off">« Первая</span>
                    <span class="off">← Назад</span>
                    <% } %>
                    <span class="pg">Стр. <%= pPage %> из <%= totalPages %></span>
                    <% if (pPage < totalPages) { %>
                    <a class="dash-pg" href="<%= faQuery(pYear, pMonth, pDate, pMachine, pSort, pPage + 1) %>">Вперёд →</a>
                    <a class="dash-pg" href="<%= faQuery(pYear, pMonth, pDate, pMachine, pSort, totalPages) %>">Последняя »</a>
                    <% } else { %>
                    <span class="off">Вперёд →</span>
                    <span class="off">Последняя »</span>
                    <% } %>
                </div>
                <% } %>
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

    /* Каскад фильтров Год -> Месяц -> Дата (сервлет GetDateArchive) */
    var faYear = document.getElementById('faYear');
    var faMonth = document.getElementById('faMonth');
    var faDate = document.getElementById('faDate');

    function faFetch(url, cb) {
        var x = new XMLHttpRequest();
        x.onreadystatechange = function () {
            if (x.readyState === 4) {
                cb(x.status === 200 ? x.responseText : '');
            }
        };
        x.open('GET', url, true);
        x.send(null);
    }

    function faAdd(sel, value, selected) {
        var o = document.createElement('option');
        o.value = value;
        o.textContent = value;
        if (selected && value === selected) { o.selected = true; }
        sel.appendChild(o);
    }

    function faFill(sel, text, selected) {
        while (sel.options.length > 1) { sel.remove(1); }
        var vals = text ? text.split('|') : [];
        for (var i = 0; i < vals.length; i++) {
            if (vals[i]) { faAdd(sel, vals[i], selected); }
        }
    }

    function faResetMonths(selected) {
        faMonth.innerHTML = '';
        faAdd(faMonth, '0', null);
        faMonth.options[0].textContent = 'Все';
        for (var m = 1; m <= 12; m++) {
            var v = (m < 10 ? '0' : '') + m;
            faAdd(faMonth, v, selected);
        }
    }

    function faResetDates() {
        faDate.innerHTML = '';
        faAdd(faDate, '0', null);
        faDate.options[0].textContent = 'Все';
        faDate.disabled = (faYear.value === '0');
    }

    if (faYear && faMonth && faDate) {
        faYear.addEventListener('change', function () {
            faResetMonths(null);
            faResetDates();
            if (faYear.value !== '0') {
                faFetch('GetDateArchive?Year=' + encodeURIComponent(faYear.value), function (t) {
                    faFill(faMonth, t, null);
                });
            }
        });
        faMonth.addEventListener('change', function () {
            faResetDates();
            if (faYear.value !== '0') {
                faFetch('GetDateArchive?Year=' + encodeURIComponent(faYear.value)
                    + '&Mounth=' + encodeURIComponent(faMonth.value), function (t) {
                    faFill(faDate, t, faDate.getAttribute('data-selected'));
                });
            }
        });

        /* начальное состояние: показать даты выбранного года и месяца */
        if (faYear.value !== '0' && faMonth.value !== '0') {
            faFetch('GetDateArchive?Year=' + encodeURIComponent(faYear.value)
                + '&Mounth=' + encodeURIComponent(faMonth.value), function (t) {
                faFill(faDate, t, faDate.getAttribute('data-selected'));
            });
        } else {
            faDate.disabled = (faYear.value === '0');
        }
    }
})();
</script>
</body>
</html>
