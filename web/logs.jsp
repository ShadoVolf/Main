<%--
    Document   : logs (журнал операций и ошибок)
    Created on : 31.12.2026
    Author     : НПК-2

    Страница просмотра локального журнала (SQLite): все HTTP-запросы портала,
    исключения сервлетов/JSP, ошибки приложений (LogError), действия
    пользователей, запуск/остановка журнала и т.д.
    Данные получает из logsData.jsp (JSON). Сама страница БД не читает.

    Доступ: только вошедшие пользователи (сессия "loginuser", уровень <= 10);
    очистка и перестройка базы — администратор (уровень <= 1).
--%>
<%@page import="Login.User"%>
<%@page import="servlets.oplog.OpLogAccess"%>
<%@page import="servlets.oplog.OpLogApi"%>
<%@page contentType="text/html" pageEncoding="UTF-8"%>
<%
    /* ===== Доступ: только авторизованные (уровень <= 10) ===== */
    User loginUser = OpLogApi.currentUser(request);
    if (!OpLogAccess.canView(loginUser)) {
        response.sendRedirect("login.jsp");
        return;
    }
    boolean logsAdmin = OpLogAccess.canAdmin(loginUser);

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
%><%!
    String lEsc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') sb.append("&lt;");
            else if (c == '>') sb.append("&gt;");
            else if (c == '&') sb.append("&amp;");
            else if (c == '"') sb.append("&quot;");
            else if (c == '\'') sb.append("&#39;");
            else sb.append(c);
        }
        return sb.toString();
    }
%>
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta http-equiv="X-UA-Compatible" content="IE=edge">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>НПК-2 — Журнал операций и ошибок</title>
    <meta name="description" content="Локальный журнал операций и ошибок портала НПК-2: запросы, исключения, действия пользователей.">
    <script>try { if (localStorage.getItem('npk2_theme') === 'dark') { document.documentElement.classList.add('dark'); } } catch (e) { }</script>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600;700&family=Manrope:wght@400;500;600;700&family=Plus+Jakarta+Sans:wght@600;700&display=swap" rel="stylesheet" media="print" onload="this.media='all'">
    <link href="dashboard.css" rel="stylesheet" type="text/css">
    <style>
        .lg-badge { display: inline-block; padding: 2px 7px; border-radius: 6px; font-size: 11px; font-weight: 700; letter-spacing: .4px; font-family: var(--font-mono); }
        .lv-ERROR { background: rgba(220,38,38,.12); color: #b91c1c; }
        .lv-WARN  { background: rgba(180,83,9,.14); color: #b45309; }
        .lv-INFO  { background: rgba(100,116,139,.14); color: #475569; }
        html.dark .lv-ERROR { color: #f87171; }
        html.dark .lv-WARN  { color: #fbbf24; }
        html.dark .lv-INFO  { color: #cbd5e1; }
        .lg-st { font-family: var(--font-mono); font-size: 12px; font-variant-numeric: tabular-nums; }
        .lg-st.s5 { color: #dc2626; font-weight: 700; }
        .lg-st.s4 { color: #d97706; font-weight: 600; }
        html.dark .lg-st.s5 { color: #f87171; }
        html.dark .lg-st.s4 { color: #fbbf24; }
        table.dash-table tr.lg-row { cursor: pointer; }
        table.dash-table tr.lg-row.open td { background: var(--accent-soft); }
        table.dash-table tr.lg-detail td { background: var(--panel-alt); padding: 10px 12px 14px; }
        .lg-detail pre { margin: 6px 0 0; padding: 10px 12px; border-radius: 8px; background: rgba(15,23,42,.06); color: var(--text); font-family: var(--font-mono); font-size: 11.5px; line-height: 1.5; white-space: pre-wrap; word-break: break-word; max-height: 340px; overflow: auto; border: 1px solid var(--border); }
        html.dark .lg-detail pre { background: rgba(0,0,0,.3); }
        .lg-msg { color: var(--muted); font-size: 11.5px; }
        .lg-filter-input { padding: 7px 10px; font-size: 13px; font-family: inherit; border-radius: 8px; border: 1px solid var(--border); background: var(--panel-alt); color: var(--text); outline: none; min-width: 130px; }
        .lg-filter-input:focus { border-color: var(--accent); }
        .lg-check { display: inline-flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--text); padding: 7px 0; }
        .lg-info { font-size: 12px; color: var(--muted); line-height: 1.6; }
        .lg-info code { font-family: var(--font-mono); font-size: 11.5px; color: var(--text); }
        .lg-alert { margin: 0 16px; padding: 10px 14px; border-radius: 10px; background: rgba(220,38,38,.1); border: 1px solid rgba(220,38,38,.35); color: #b91c1c; font-size: 12.5px; }
        html.dark .lg-alert { color: #fca5a5; }
        .lg-actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 12px 16px; border-top: 1px solid var(--border); }
        .lg-actions .sep { flex: 1; }
        .lg-actions .warn-note { font-size: 11.5px; color: var(--muted); }
        .dash-panel { background: var(--panel); border: 1px solid var(--border); border-radius: 12px; overflow: hidden; }
        .lg-tfoot { padding: 10px 16px; font-size: 12px; color: var(--muted); }
        .tone-bad { color: #dc2626 !important; }
        html.dark .tone-bad { color: #f87171 !important; }
        .btn-danger { background: #dc2626; color: #fff; }
        .btn-danger:hover { background: #b91c1c; }
    </style>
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
                <a class="dash-nav-link active" href="logs.jsp">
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
            <div class="dash-side-user">
                <div class="who">
                    <div class="nm"><%= lEsc(dashWho) %></div>
                    <div class="sub"><%= lEsc(dashWhoSub) %></div>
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
                <span class="label">Журнал операций</span>
            </div>
            <span class="dash-clock mono" id="clock">--:--:--</span>
            <button class="btn-icon" id="themeToggle" type="button" aria-label="Переключить тему">
                <span class="opt-dark"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg> Тёмная</span>
                <span class="opt-light"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 22v-2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg> Светлая</span>
            </button>
            <span class="dash-userchip"><%= lEsc(dashWho) %></span>
        </header>

        <main class="dash-content">
            <div class="dash-pagehead">
                <div>
                    <h1>Журнал операций и ошибок</h1>
                    <p class="subtitle">Запросы к сервлетам и страницам, исключения, ошибки приложений, действия пользователей — из локальной базы SQLite</p>
                </div>
                <div class="actions">
                    <button class="btn btn-ghost" type="button" id="exportBtn">Экспорт CSV</button>
                    <button class="btn btn-ghost" type="button" id="refreshBtn">Обновить</button>
                </div>
            </div>

            <div class="dash-stats" id="statCards">
                <div class="stat-card">
                    <div class="stat-label">Ошибки за сутки</div>
                    <div class="stat-value-row"><span class="stat-value tone-bad" id="stErr24">—</span><span class="stat-unit">записей</span></div>
                    <div class="stat-hint">уровень ERROR, последние 24 ч</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Предупреждения за сутки</div>
                    <div class="stat-value-row"><span class="stat-value tone-warn" id="stWarn24">—</span><span class="stat-unit">записей</span></div>
                    <div class="stat-hint">уровень WARN, последние 24 ч</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">Запросов за сутки</div>
                    <div class="stat-value-row"><span class="stat-value" id="stInfo24">—</span><span class="stat-unit">запросов</span></div>
                    <div class="stat-hint">успешные HTTP-запросы и события</div>
                </div>
                <div class="stat-card">
                    <div class="stat-label">База журнала</div>
                    <div class="stat-value-row"><span class="stat-value" id="stDbSize">—</span><span class="stat-unit" id="stTotal"></span></div>
                    <div class="stat-hint" id="stDbHint">файл и число записей</div>
                </div>
            </div>

            <div id="lgAlert"></div>

            <div class="dash-panel">
                <form class="dash-filters" id="filterForm" onsubmit="return false;">
                    <div class="dash-filter">
                        <label for="fLevel">Уровень</label>
                        <select id="fLevel">
                            <option value="">Все уровни</option>
                            <option value="ERROR">ERROR — ошибки</option>
                            <option value="WARN">WARN — предупреждения</option>
                            <option value="INFO">INFO — информация</option>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <label for="fType">Тип</label>
                        <select id="fType"><option value="">Все типы</option></select>
                    </div>
                    <div class="dash-filter">
                        <label for="fSource">Источник</label>
                        <select id="fSource"><option value="">Все источники</option></select>
                    </div>
                    <div class="dash-filter">
                        <label for="fQ">Текст</label>
                        <input type="text" class="lg-filter-input" id="fQ" placeholder="поиск в сообщении, стеке" maxlength="200">
                    </div>
                    <div class="dash-filter">
                        <label for="fUser">Пользователь</label>
                        <input type="text" class="lg-filter-input" id="fUser" placeholder="имя" maxlength="200" list="userList">
                        <datalist id="userList"></datalist>
                    </div>
                    <div class="dash-filter">
                        <label for="fFrom">С</label>
                        <input type="text" class="lg-filter-input" id="fFrom" placeholder="ГГГГ-ММ-ДД чч:мм" maxlength="19">
                    </div>
                    <div class="dash-filter">
                        <label for="fTo">По</label>
                        <input type="text" class="lg-filter-input" id="fTo" placeholder="ГГГГ-ММ-ДД чч:мм" maxlength="19">
                    </div>
                    <div class="dash-filter">
                        <label class="lg-check"><input type="checkbox" id="fHideReq"> скрыть запросы</label>
                        <label class="lg-check"><input type="checkbox" id="fErrorsOnly"> только ошибки и предупреждения</label>
                    </div>
                    <div class="dash-filter">
                        <label for="fLimit">Строк</label>
                        <select id="fLimit">
                            <option value="50">50</option>
                            <option value="100">100</option>
                            <option value="200" selected>200</option>
                            <option value="500">500</option>
                            <option value="1000">1000</option>
                        </select>
                    </div>
                    <div class="dash-filter">
                        <button class="btn btn-primary" type="button" id="applyBtn">Применить</button>
                    </div>
                    <div class="dash-filter">
                        <button class="btn btn-ghost" type="button" id="resetBtn">Сброс</button>
                    </div>
                    <div class="dash-filter">
                        <label for="fAuto">Автообновление</label>
                        <select id="fAuto">
                            <option value="0">выкл</option>
                            <option value="5">5 с</option>
                            <option value="15">15 с</option>
                            <option value="30">30 с</option>
                            <option value="60">60 с</option>
                        </select>
                    </div>
                    <div class="dash-filter"><span class="total" id="lgTotal"></span></div>
                </form>

                <div class="table-wrap" id="tableWrap">
                    <table class="dash-table" id="logTable">
                        <thead>
                            <tr>
                                <th>Время</th>
                                <th>Уровень</th>
                                <th>Тип</th>
                                <th>Статус</th>
                                <th>Длит.</th>
                                <th>Пользователь</th>
                                <th>IP</th>
                                <th>Источник · действие</th>
                                <th>Сообщение</th>
                            </tr>
                        </thead>
                        <tbody id="logBody">
                            <tr><td colspan="9" class="lg-msg">Загрузка…</td></tr>
                        </tbody>
                    </table>
                </div>
                <div class="lg-tfoot" id="lgFoot">Щёлкните по строке, чтобы увидеть полный текст и стек исключения.</div>
                <div class="dash-pager">
                    <a class="dash-pg" href="#" id="pgNewer">← Новые</a>
                    <span class="pg" id="pgInfo"></span>
                    <a class="dash-pg" href="#" id="pgOlder">Старые →</a>
                </div>
            </div>

            <% if (logsAdmin) { %>
            <div class="dash-panel" style="margin-top: 16px;">
                <div class="lg-actions">
                    <strong>Администрирование</strong>
                    <button class="btn btn-ghost" type="button" id="compactBtn">Сжать файл базы</button>
                    <input type="number" class="lg-filter-input" id="clearDays" value="30" min="1" max="3650" style="min-width:80px;width:80px;">
                    <button class="btn btn-ghost" type="button" id="clearOldBtn">Удалить старше (суток)</button>
                    <button class="btn btn-danger" type="button" id="clearAllBtn">Очистить весь журнал</button>
                    <span class="sep"></span>
                    <span class="warn-note">Очистка необратима; действия администратора записываются в журнал.</span>
                </div>
            </div>
            <% } %>

            <div class="dash-panel" style="margin-top: 16px;">
                <div style="padding: 14px 16px;" class="lg-info" id="lgInfo">Состояние журнала: загрузка…</div>
            </div>
        </main>
    </div>
</div>

<script>
(function () {
    'use strict';
    var API = 'logsData.jsp';
    var ADMIN = <%= logsAdmin ? "true" : "false" %>;
    var state = { level: '', type: '', source: '', q: '', user: '', from: '', to: '', hideReq: true, errorsOnly: false, limit: 200, offset: 0 };
    var total = 0, hasMore = false, csrf = '', lastRows = [];
    var openIds = {};
    var autoTimer = null;

    function $(id) { return document.getElementById(id); }
    function esc(s) {
        if (s === null || s === undefined) return '';
        return String(s).replace(/[&<>"']/g, function (c) {
            return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
        });
    }
    function el(tag, cls, html) {
        var e = document.createElement(tag);
        if (cls) e.className = cls;
        if (html !== undefined) e.innerHTML = html;
        return e;
    }
    function fmtSize(bytes) {
        if (bytes === null || bytes === undefined) return '—';
        if (bytes < 1024) return bytes + ' Б';
        if (bytes < 1048576) return (bytes / 1024).toFixed(1) + ' КБ';
        if (bytes < 1073741824) return (bytes / 1048576).toFixed(1) + ' МБ';
        return (bytes / 1073741824).toFixed(2) + ' ГБ';
    }
    function fmtNum(n) {
        if (n === null || n === undefined) return '—';
        return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
    }
    function fmtDur(ms) {
        if (!ms) return '';
        return ms >= 1000 ? (ms / 1000).toFixed(2) + ' с' : ms + ' мс';
    }
    function splitTime(t) {
        // "YYYY-MM-DD HH:mm:ss" -> "MM-DD HH:mm:ss" (год в подсказке)
        if (!t || t.length < 19) return esc(t);
        return '<span title="' + esc(t) + '">' + esc(t.substring(5)) + '</span>';
    }

    function params(extra) {
        var p = [];
        function add(k, v) { if (v !== '' && v !== null && v !== undefined) p.push(encodeURIComponent(k) + '=' + encodeURIComponent(v)); }
        add('level', state.level);
        add('type', state.type);
        add('source', state.source);
        add('q', state.q);
        add('user', state.user);
        add('from', state.from);
        add('to', state.to);
        if (state.hideReq) add('excludeTypes', 'REQUEST');
        if (state.errorsOnly) add('errorsOnly', '1');
        add('limit', state.limit);
        add('offset', state.offset);
        if (extra) { for (var k in extra) { if (Object.prototype.hasOwnProperty.call(extra, k)) add(k, extra[k]); } }
        return p.join('&');
    }

    function xhr(method, url, body, cb) {
        var x = new XMLHttpRequest();
        x.open(method, url, true);
        x.onreadystatechange = function () {
            if (x.readyState !== 4) return;
            var data = null;
            try { data = x.responseText && x.responseText.charAt(0) === '{' ? JSON.parse(x.responseText) : null; } catch (e) { data = null; }
            cb(x.status, data, x.responseText);
        };
        if (body) x.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded; charset=UTF-8');
        x.send(body || null);
    }

    function saveState() {
        try {
            localStorage.setItem('logs_filter', JSON.stringify(state));
        } catch (e) { }
    }
    function loadState() {
        try {
            var s = JSON.parse(localStorage.getItem('logs_filter') || 'null');
            if (s && typeof s === 'object') {
                state.level = s.level || ''; state.type = s.type || ''; state.source = s.source || '';
                state.q = s.q || ''; state.user = s.user || ''; state.from = s.from || ''; state.to = s.to || '';
                state.hideReq = s.hideReq !== false; state.errorsOnly = !!s.errorsOnly; state.limit = s.limit || 200; state.offset = 0;
            }
        } catch (e) { }
    }

    /* ---------- список ---------- */
    function load() {
        $('lgTotal').textContent = 'загрузка…';
        xhr('GET', API + '?action=list&' + params(), null, function (status, data) {
            if (!data || !data.ok) {
                $('logBody').innerHTML = '<tr><td colspan="9" class="lg-msg" style="color:#dc2626">Ошибка загрузки журнала: ' + esc(data && data.error ? data.error : 'HTTP ' + status) + '</td></tr>';
                $('lgTotal').textContent = '';
                renderStatus(null);
                return;
            }
            total = data.total;
            hasMore = !!data.more;
            lastRows = data.rows || [];
            csrf = data.csrf || '';
            renderRows();
            renderStatus(data.status);
            $('lgTotal').textContent = fmtNum(total) + ' записей';
            var first = total === 0 ? 0 : state.offset + 1;
            var last = state.offset + lastRows.length;
            $('pgInfo').textContent = total === 0 ? 'записей нет' : (first + '–' + last + + ' из ' + fmtNum(total));
            $('pgNewer').className = state.offset > 0 ? 'dash-pg' : 'off';
            $('pgOlder').className = hasMore ? 'dash-pg' : 'off';
            $('lgFoot').textContent = state.hideReq ? 'Показаны события без рутинных HTTP-запросов (снимите «скрыть запросы», чтобы видеть всё).' : 'Щёлкните по строке, чтобы увидеть полный текст и стек исключения.';
        });
    }

    function renderRows() {
        var body = $('logBody');
        body.innerHTML = '';
        if (!lastRows.length) {
            body.appendChild(el('tr', null, '<td colspan="9" class="lg-msg">По заданному фильтру записей нет.</td>'));
            return;
        }
        for (var i = 0; i < lastRows.length; i++) body.appendChild(renderRow(lastRows[i]));
    }

    function renderRow(r) {
        var tr = document.createElement('tr');
        tr.className = 'lg-row' + (openIds[r.id] ? ' open' : '');
        tr.id = 'row' + r.id;
        var st = r.status ? '<span class="lg-st' + (r.status >= 500 ? ' s5' : (r.status >= 400 ? ' s4' : '')) + '">' + r.status + '</span>' : '<span class="lg-msg">—</span>';
        tr.innerHTML =
            '<td class="c-mono">' + splitTime(r.time) + '</td>' +
            '<td><span class="lg-badge lv-' + esc(r.level) + '">' + esc(r.level) + '</span></td>' +
            '<td class="c-mut">' + esc(r.type) + '</td>' +
            '<td>' + st + '</td>' +
            '<td class="c-mut">' + esc(fmtDur(r.dur)) + '</td>' +
            '<td>' + esc(r.user) + '</td>' +
            '<td class="c-mono">' + esc(r.ip) + '</td>' +
            '<td><span class="c-mono">' + esc(r.source) + '</span><div class="lg-msg">' + esc(r.action) + '</div></td>' +
            '<td class="lg-msg">' + esc(r.message) + '</td>';
        tr.onclick = function () { toggle(r, tr); };
        return tr;
    }

    function toggle(r, tr) {
        var open = !openIds[r.id];
        if (open) {
            openIds[r.id] = true;
            tr.classList.add('open');
            var existing = $('det' + r.id);
            if (!existing) {
                var html = '';
                var text = '';
                if (r.action) text += r.action + '\n';
                if (r.message) text += (text ? '\n' : '') + r.message;
                if (text) html += '<pre>' + esc(text) + '</pre>';
                if (r.error) html += '<pre>' + esc(r.error) + '</pre>';
                if (!html) html = '<span class="lg-msg">Дополнительных сведений нет.</span>';
                var det = document.createElement('tr');
                det.className = 'lg-detail';
                det.id = 'det' + r.id;
                det.innerHTML = '<td colspan="9">' + html + '</td>';
                if (tr.nextSibling) tr.parentNode.insertBefore(det, tr.nextSibling); else tr.parentNode.appendChild(det);
            } else if (existing.parentNode !== tr.parentNode) {
                tr.parentNode.insertBefore(existing, tr.nextSibling);
            }
        } else {
            delete openIds[r.id];
            tr.classList.remove('open');
            var d = $('det' + r.id);
            if (d && d.parentNode) d.parentNode.removeChild(d);
        }
    }

    /* ---------- сводка и состояние ---------- */
    function renderStatus(st) {
        if (!st) { $('lgInfo').textContent = 'Состояние журнала недоступно.'; return; }
        var lines = [];
        var err = st.startError ? '<div class="lg-alert" style="margin:0 0 10px">Журнал не запущен: ' + esc(st.startError) + '</div>' : '';
        lines.push(err);
        if (st.active) {
            lines.push('Запись в базу: <b>активна</b>');
            if (st.degraded) lines.push('<span class="tone-bad">— ошибка записи, INFO-события отбрасываются</span>');
        } else {
            lines.push('Запись в базу: <b>' + (st.startError ? 'отключена' : 'остановлена') + '</b>');
        }
        if (st.dbFile) lines.push('Файл: <code>' + esc(st.dbFile) + '</code> (' + fmtSize(st.dbSizeBytes) + ')');
        lines.push('записано ' + fmtNum(st.written) + ', в очереди ' + fmtNum(st.queueSize) + ', отброшено <span class="' + (st.dropped > 0 ? 'tone-bad' : '') + '">' + fmtNum(st.dropped) + '</span>, ошибок записи <span class="' + (st.failed > 0 ? 'tone-bad' : '') + '">' + fmtNum(st.failed) + '</span>');
        lines.push('лимит ' + fmtNum(st.maxRows) + ' строк, хранение ' + esc(st.retentionDays) + ' сут, перехват stderr: ' + (st.tapStderr ? 'вкл' : 'выкл'));
        if (st.lastError) lines.push('Последняя ошибка: <code>' + esc(st.lastError) + '</code>');
        $('lgInfo').innerHTML = lines.join('<br>');
    }

    function loadStats() {
        xhr('GET', API + '?action=stats', null, function (status, data) {
            if (!data || !data.ok) { renderStatus(null); return; }
            var s = data.stats || {};
            $('stErr24').textContent = fmtNum(s.ERROR_24 || 0);
            $('stWarn24').textContent = fmtNum(s.WARN_24 || 0);
            $('stInfo24').textContent = fmtNum(s.INFO_24 || 0);
            $('stDbSize').textContent = fmtSize(data.status && data.status.dbSizeBytes);
            $('stTotal').textContent = fmtNum(s.total || 0) + ' строк';
            $('stDbHint').textContent = (s.oldest ? 'с ' + (new Date(s.oldest)).toLocaleString() : '') + (s.oldest && s.newest ? ' по ' : '') + (s.newest ? (new Date(s.newest)).toLocaleString() : '') || 'пусто';
            csrf = data.csrf || csrf;
            renderStatus(data.status);
        });
    }

    function fillSelect(id, map, title) {
        var sel = $(id);
        var cur = sel.value;
        while (sel.options.length > 1) sel.remove(1);
        if (!map) return;
        var keys = Object.keys(map);
        for (var i = 0; i < keys.length; i++) {
            if (keys[i] === '') continue;
            var o = document.createElement('option');
            o.value = keys[i];
            o.textContent = keys[i] + ' (' + map[keys[i]] + ')';
            sel.appendChild(o);
        }
        if (cur) sel.value = cur;
        if (title) sel.options[0].textContent = title;
    }

    function loadFacets() {
        xhr('GET', API + '?action=facets', null, function (status, data) {
            if (!data || !data.ok) return;
            fillSelect('fType', data.types, 'Все типы');
            fillSelect('fSource', data.sources, 'Все источники');
            var dl = $('userList');
            if (dl && data.users) {
                dl.innerHTML = '';
                var keys = Object.keys(data.users);
                for (var i = 0; i < keys.length; i++) {
                    if (!keys[i]) continue;
                    var o = document.createElement('option');
                    o.value = keys[i];
                    dl.appendChild(o);
                }
            }
        });
    }

    function readForm() {
        state.level = $('fLevel').value;
        state.type = $('fType').value;
        state.source = $('fSource').value;
        state.q = $('fQ').value.trim();
        state.user = $('fUser').value.trim();
        state.from = $('fFrom').value.trim();
        state.to = $('fTo').value.trim();
        state.hideReq = $('fHideReq').checked;
        state.errorsOnly = $('fErrorsOnly').checked;
        state.limit = parseInt($('fLimit').value, 10) || 200;
    }
    function writeForm() {
        $('fLevel').value = state.level; $('fType').value = state.type; $('fSource').value = state.source;
        $('fQ').value = state.q; $('fUser').value = state.user; $('fFrom').value = state.from; $('fTo').value = state.to;
        $('fHideReq').checked = state.hideReq; $('fErrorsOnly').checked = state.errorsOnly;
        $('fLimit').value = String(state.limit);
    }

    /* ---------- действия ---------- */
    function applyAuto() {
        if (autoTimer) { clearInterval(autoTimer); autoTimer = null; }
        var sec = parseInt($('fAuto').value, 10) || 0;
        if (sec > 0) {
            autoTimer = setInterval(function () {
                if (state.offset === 0) { load(); loadStats(); }
            }, sec * 1000);
        }
    }

    function post(body, cb) {
        body += (body ? '&' : '') + 'csrf=' + encodeURIComponent(csrf);
        xhr('POST', API, body, cb);
    }

    function confirmText(prompt, text) {
        var v = window.prompt(prompt + ' Для подтверждения введите ' + text + ':');
        return v === text;
    }

    $('applyBtn').onclick = function () {
        readForm();
        state.offset = 0;
        openIds = {};
        saveState();
        load();
    };
    $('resetBtn').onclick = function () {
        state = { level: '', type: '', source: '', q: '', user: '', from: '', to: '', hideReq: true, errorsOnly: false, limit: 200, offset: 0 };
        openIds = {};
        writeForm();
        saveState();
        loadFacets();
        load();
    };
    $('refreshBtn').onclick = function () { load(); loadStats(); loadFacets(); };
    $('exportBtn').onclick = function () {
        readForm();
        state.offset = 0;
        saveState();
        window.location.href = API + '?action=export&' + params({ limit: 20000 });
    };
    $('pgNewer').onclick = function (e) {
        e.preventDefault();
        if (state.offset <= 0) return;
        state.offset = Math.max(0, state.offset - state.limit);
        openIds = {};
        load();
        $('tableWrap').scrollIntoView && $('tableWrap').scrollIntoView();
    };
    $('pgOlder').onclick = function (e) {
        e.preventDefault();
        if (!hasMore) return;
        state.offset += state.limit;
        openIds = {};
        load();
        $('tableWrap').scrollIntoView && $('tableWrap').scrollIntoView();
    };
    $('fAuto').onchange = function () {
        try { localStorage.setItem('logs_auto', $('fAuto').value); } catch (e) { }
        applyAuto();
    };
    $('filterForm').onsubmit = function () { $('applyBtn').click(); return false; };
    $('fQ').onkeydown = function (e) { if (e.keyCode === 13) { e.preventDefault(); $('applyBtn').click(); } };

    if (ADMIN) {
        $('compactBtn').onclick = function () {
            if (!window.confirm('Перестроить файл базы журнала (VACUUM)? На время операции запись событий приостанавливается.')) return;
            post('action=compact', function (status, data) {
                alert(data && data.ok ? 'Файл перестроен: ' + fmtSize(data.before) + ' → ' + fmtSize(data.after) : 'Ошибка: ' + (data && data.error ? data.error : 'HTTP ' + status));
                load(); loadStats();
            });
        };
        $('clearOldBtn').onclick = function () {
            var days = parseInt($('clearDays').value, 10) || 30;
            if (!confirmText('Удалить все записи журнала старше ' + days + ' суток?', 'УДАЛИТЬ')) return;
            post('action=clear&olderThanDays=' + days, function (status, data) {
                alert(data && data.ok ? 'Удалено записей: ' + data.deleted : 'Ошибка: ' + (data && data.error ? data.error : 'HTTP ' + status));
                openIds = {}; state.offset = 0;
                load(); loadStats(); loadFacets();
            });
        };
        $('clearAllBtn').onclick = function () {
            if (!confirmText('Удалить ВСЕ записи журнала? Это необратимо.', 'ОЧИСТИТЬ')) return;
            post('action=clear&all=1', function (status, data) {
                alert(data && data.ok ? 'Удалено записей: ' + data.deleted : 'Ошибка: ' + (data && data.error ? data.error : 'HTTP ' + status));
                openIds = {}; state.offset = 0;
                load(); loadStats(); loadFacets();
            });
        };
    }

    /* ---------- часы, тема, меню ---------- */
    var clock = $('clock');
    function pad(n) { return (n < 10 ? '0' : '') + n; }
    function tick() {
        var d = new Date();
        clock.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }
    tick();
    setInterval(tick, 1000);
    var themeBtn = $('themeToggle');
    if (themeBtn) {
        themeBtn.addEventListener('click', function () {
            var dark = document.documentElement.classList.toggle('dark');
            try { localStorage.setItem('npk2_theme', dark ? 'dark' : 'light'); } catch (e) { }
        });
    }
    var sidebar = $('sidebar'), backdrop = $('backdrop'), openBtn = $('openMenu'), closeBtn = $('closeMenu');
    function closeMenu() { sidebar.classList.remove('open'); backdrop.classList.remove('show'); }
    if (openBtn) openBtn.addEventListener('click', function () { sidebar.classList.add('open'); backdrop.classList.add('show'); });
    if (closeBtn) closeBtn.addEventListener('click', closeMenu);
    if (backdrop) backdrop.addEventListener('click', closeMenu);

    /* ---------- старт ---------- */
    loadState();
    writeForm();
    try { var a = localStorage.getItem('logs_auto'); if (a) $('fAuto').value = a; } catch (e) { }
    applyAuto();
    loadFacets();
    loadStats();
    load();
})();
</script>
</body>
</html>
